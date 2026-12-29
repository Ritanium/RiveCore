package dev.rive.storage.migration;

import dev.rive.storage.*;
import dev.rive.common.Actor;
import java.util.concurrent.atomic.AtomicReference;
import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.*;

/** All filesystem and parser work runs outside both the tick thread and the SQL pool. */
public final class Migrations implements AutoCloseable {
    public record Report(String digest, Map<String,Integer> counts, List<String> warnings, List<String> errors) {
        public Report {
            warnings = List.copyOf(warnings);
            errors = List.copyOf(errors);
        }
        public boolean valid() { return errors.isEmpty(); }
    }
    private record Source(String digest,Plan plan) {
        Report report() { return new Report(digest,plan.counts(),plan.warnings,plan.errors); }
    }
    public enum Format { LUCKPERMS, ESSENTIALS, WARP, RIVECORE, ADVANCEDBAN }
    private record Approval(Format format,String file, String digest, long revision, long deadline, Map<String,Integer> counts) {}
    private final AtomicReference<Approval> reviewed = new AtomicReference<>();
    private final Database db;
    private final Path directory;
    private final String currency;
    private final ExecutorService worker = new ThreadPoolExecutor(1,1,0,TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(2),Thread.ofPlatform().daemon(true).name("rive-import").factory());

    public Migrations(Database db,Path directory) {
        this(db,directory,"coins");
    }
    public Migrations(Database db,Path directory,String currency) {
        this.db = db;
        this.currency = dev.rive.common.Inputs.name(currency);
        this.directory = directory.toAbsolutePath().normalize();
    }

    private static String digest(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (NoSuchAlgorithmException ex) { throw new IllegalStateException(ex); }
    }
    private Source read(Format format,String file) {
        var plan = new Plan();
        String hash = "";
        try {
            String pattern = switch (format) {
                case RIVECORE, LUCKPERMS, ADVANCEDBAN -> "[a-zA-Z0-9_-]{1,80}\\.json(\\.gz)?";
                case ESSENTIALS, WARP -> "[a-zA-Z0-9_-]{1,48}\\.yml";
            };
            if (!file.matches(pattern))
                throw new IllegalArgumentException("invalid import filename");
            Path path = directory.resolve(file);
            if (Files.isSymbolicLink(directory) || !Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)
                    || Files.size(path)>SourceJson.LIMIT) throw new IllegalArgumentException("invalid file or size");
            byte[] bytes;
            try (var input = Files.newInputStream(path,LinkOption.NOFOLLOW_LINKS)) { bytes = SourceJson.bytes(input); }
            hash = digest(bytes);
            switch (format) {
                case ADVANCEDBAN -> new AdvancedBanReader(plan,System.currentTimeMillis()).read(SourceJson.parse(bytes),db.server());
                case RIVECORE -> Interchange.read(plan,SourceJson.parse(bytes));
                case LUCKPERMS -> new LuckPermsReader(plan,System.currentTimeMillis()).read(SourceJson.parse(bytes));
                case ESSENTIALS, WARP -> {
                    // The filename carries the source identity in an EssentialsX export.
                    hash = digest((format+"|"+file+"|"+hash).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    EssentialsReader.read(plan,bytes,file,format,db.server(),currency);
                }
            }
        } catch (IOException | NumberFormatException ex) {
            plan.problem("input","unreadable file, corrupt gzip or invalid JSON");
        } catch (IllegalArgumentException ex) { plan.problem("input",ex.getMessage()); }
        return new Source(hash,plan);
    }

    public CompletableFuture<String> export(String file) {
        if (!file.matches("[a-zA-Z0-9_-]{1,80}\\.json")) throw new IllegalArgumentException("invalid");
        var output = directory.resolveSibling("exports");
        return db.change(Actor.CONSOLE,file,"migration.snapshot","",tx -> {
            var bytes = Interchange.snapshot(tx);
            return new Database.Delta<>(bytes,"",digest(bytes));
        }).thenApplyAsync(bytes -> {
            try {
                var check = new Plan();
                Interchange.read(check,SourceJson.parse(bytes));
                if (!check.errors.isEmpty()) throw new IllegalArgumentException("invalid");
                Files.createDirectories(output);
                if (Files.isSymbolicLink(output)) throw new IllegalArgumentException("invalid");
                var destination = output.resolve(file);
                try (var stream = Files.newOutputStream(destination,StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE)) {
                    stream.write(bytes);
                }
                return file+" "+digest(bytes);
            } catch (FileAlreadyExistsException ex) { throw new IllegalArgumentException("conflict"); }
            catch (IOException ex) { throw new CompletionException(ex); }
        },worker);
    }

    private static long revision(Sql tx) throws SQLException {
        return tx.first("SELECT revision FROM policy_revision WHERE id=1",r -> r.getLong(1)).orElseThrow();
    }
    public CompletableFuture<Report> preview(String file) { return preview(Format.LUCKPERMS,file); }
    public CompletableFuture<Report> preview(Format format,String file) {
        reviewed.set(null);
        return CompletableFuture.supplyAsync(() -> read(format,file),worker).thenCompose(source -> {
            if (!source.plan.errors.isEmpty()) return CompletableFuture.completedFuture(source.report());
            return db.preview(tx -> {
                try { stage(tx,source); }
                catch (IllegalArgumentException ex) { source.plan.problem("database",ex.getMessage()); }
                return new Approval(format,file,source.digest,revision(tx),System.nanoTime()+TimeUnit.MINUTES.toNanos(10),source.plan.counts());
            }).thenApply(ticket -> {
                var report = source.report();
                if (report.valid()) reviewed.set(ticket);
                return report;
            });
        });
    }

    /** Reparse the source and recheck the reviewed state inside the audited transaction. */
    public CompletableFuture<Report> apply(String file,String digest) { return apply(Format.LUCKPERMS,file,digest); }
    public CompletableFuture<Report> apply(Format format,String file,String digest) {
        var approval = reviewed.getAndSet(null);
        if (approval == null || approval.format!=format || !approval.file.equals(file) || !approval.digest.equals(digest)
                || System.nanoTime()-approval.deadline >= 0)
            return CompletableFuture.failedFuture(new IllegalArgumentException("conflict"));
        return CompletableFuture.supplyAsync(() -> read(format,file),worker).thenCompose(source -> {
            if (!source.digest.equals(digest) || !source.plan.errors.isEmpty() || !approval.counts.equals(source.plan.counts()))
                throw new IllegalArgumentException("conflict");
            return db.change(Actor.CONSOLE,digest,"permission.import",file,tx -> {
                if (revision(tx)!=approval.revision || System.nanoTime()-approval.deadline >= 0)
                    throw new IllegalArgumentException("conflict");
                stage(tx,source);
                return new Database.Delta<>(source.report(),"",source.plan.counts().toString());
            });
        });
    }

    private static boolean exists(Sql tx,String query,Object... args) throws SQLException {
        return tx.first(query,row -> true,args).isPresent();
    }
    private static void reject(boolean condition,String reason) {
        if (condition) throw new IllegalArgumentException(reason);
    }

    private static void stage(Sql tx,Source source) throws SQLException {
        long now = System.currentTimeMillis();
        Plan plan = source.plan;
        reject(exists(tx,"SELECT 1 FROM imports WHERE id=?",source.digest),"source already imported");
        for (var sanction:plan.activeSanctions) {
            reject(exists(tx,"SELECT 1 FROM punishments WHERE player=? AND kind=? AND revoked_at=0 AND expires>? "
                    +"AND (scope='*' OR scope=? OR ?='*')",sanction.player(),sanction.kind(),now,sanction.scope(),sanction.scope()),
                    "existing active sanction in overlapping scope");
        }
        Interchange.stage(tx,plan,now);
        for (var rank : plan.ranks.values()) {
            if (exists(tx,"SELECT 1 FROM ranks WHERE id=?",rank.id())) {
                reject(!rank.id().equals("default") || rank.weight()!=0 || !rank.prefix().isEmpty() || !rank.suffix().isEmpty(),
                        "existing rank " + rank.id());
                plan.warn("Existing default rank retained");
            } else tx.update("INSERT INTO ranks VALUES (?,?,?,?,?)",rank.id(),rank.weight(),rank.prefix(),rank.suffix(),rank.color());
        }
        for (var entry : plan.players.entrySet()) {
            var id = entry.getKey();
            String name = entry.getValue();
            String lower = name.toLowerCase(Locale.ROOT);
            reject(exists(tx,"SELECT 1 FROM players WHERE lookup_name=? AND id<>?",lower,id),"username belongs to a different UUID");
            var known = tx.first("SELECT lookup_name FROM players WHERE id=?",row -> row.getString(1),id);
            if (known.isPresent()) {
                reject(!known.get().equals(lower),"existing UUID has another username");
                plan.warn("Matching existing profiles retained");
            } else {
                tx.update("INSERT INTO players VALUES (?,?,?,?,?,0)",id,name,lower,now,now);
                tx.update("INSERT INTO username_history VALUES (?,?,?)",id,name,now);
            }
        }
        for (var edge : plan.parents) {
            reject(!exists(tx,"SELECT 1 FROM ranks WHERE id=?",edge.parent()),"missing parent " + edge.parent());
            reject(exists(tx,"SELECT 1 FROM rank_inheritance WHERE child=? AND parent=?",edge.child(),edge.parent()),
                    "existing inheritance edge");
            tx.update("INSERT INTO rank_inheritance VALUES (?,?)",edge.child(),edge.parent());
        }
        for (var pair : plan.rules.entrySet()) {
            var rule = pair.getKey();
            var entry = pair.getValue();
            reject(exists(tx,"SELECT 1 FROM permission_rules WHERE owner_id=? AND kind=? AND node=? AND context_key=?",
                    rule.owner(),rule.kind(),rule.node(),rule.context()),"existing permission " + rule.node());
            tx.update("INSERT INTO permission_rules VALUES (?,?,?,?,?,?)",rule.owner(),rule.kind(),rule.node(),
                    entry.allowed()?1:0,rule.context(),entry.expiry());
        }
        var graph = plan.ranks.isEmpty() && plan.grants.isEmpty() && plan.parents.isEmpty() ? null : Access.graph(tx);
        for (var pair : plan.grants.entrySet()) {
            var grant = pair.getKey();
            reject(!graph.ranks().containsKey(grant.rank()),"missing grant rank " + grant.rank());
            reject(exists(tx,"SELECT 1 FROM rank_grants WHERE player=? AND rank_id=? AND scope=? AND ends>? AND revoked_at=0",
                    grant.player(),grant.rank(),grant.scope(),now),"existing active or scheduled grant");
            tx.update("INSERT INTO rank_grants VALUES (?,?,?,?,?,?,?,?,?,?,?)",UUID.randomUUID(),grant.player(),grant.rank(),
                    "console","Migration "+source.digest,now,now,pair.getValue(),grant.scope(),"",0);
        }
        for (var pair : plan.balances.entrySet()) {
            var key = pair.getKey();
            reject(exists(tx,"SELECT 1 FROM balances WHERE player=? AND currency=?",key.player(),key.currency()),"existing balance");
            tx.update("INSERT INTO balances VALUES (?,?,?)",key.player(),key.currency(),pair.getValue());
            tx.update("INSERT INTO transactions VALUES (?,?,?,?,?,?,?)",UUID.randomUUID(),new UUID(0,0),key.player(),
                    pair.getValue(),key.currency(),"import",now);
        }
        for (var pair : plan.locations.entrySet()) {
            var key = pair.getKey();
            var value = pair.getValue();
            reject(exists(tx,"SELECT 1 FROM locations WHERE server_name=? AND owner_id=? AND label=?",
                    key.server(),key.owner(),key.name()),"existing location "+key.name());
            tx.update("INSERT INTO locations VALUES (?,?,?,?,?,?,?,?,?)",key.server(),key.owner(),key.name(),value.world(),
                    value.x(),value.y(),value.z(),value.yaw(),value.pitch());
        }
        tx.update("INSERT INTO imports VALUES (?,?,?)",source.digest,now,"console");
    }
    @Override public void close() { worker.shutdown(); }
}
