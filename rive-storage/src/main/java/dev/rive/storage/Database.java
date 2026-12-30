package dev.rive.storage;

import com.zaxxer.hikari.*;
import dev.rive.api.RiveAPI.Change;
import dev.rive.common.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.logging.*;

public final class Database implements AutoCloseable {
    @FunctionalInterface public interface Work<T> { T run(Sql tx) throws SQLException; }
    static final int SCHEMA_VERSION=21;
    private final Settings settings;
    private final Logger logger;
    private static final int QUEUE_CAPACITY=1024;
    private final ThreadPoolExecutor pool;
    private final AtomicLong rejected=new AtomicLong();
    private final List<Consumer<Change>> subscribers = new CopyOnWriteArrayList<>();
    private volatile HikariDataSource source;
    public Database(Settings settings, Logger logger) {
        this.settings = settings;
        this.logger = logger;
        int workers = settings.local() ? 1 : settings.workers();
        pool = new ThreadPoolExecutor(workers, workers, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(QUEUE_CAPACITY),
                Thread.ofPlatform().daemon(true).name("rive-sql-", 1).factory());
    }
    public String server() { return settings.server(); }

    /** Point-in-time diagnostics, including observer work. No JDBC connection required. */
    public record QueueStats(int workers,int active,int queued,int capacity,long completed,long rejected) {}
    public QueueStats queueStats() {
        return new QueueStats(pool.getMaximumPoolSize(),pool.getActiveCount(),pool.getQueue().size(),
                QUEUE_CAPACITY,pool.getCompletedTaskCount(),rejected.get());
    }

    // Keep the matching promise so shutdownNow can fail work that will never start.
    private record Pending(Runnable task,CompletableFuture<?> result) implements Runnable {
        @Override public void run() {task.run();}
    }
    private <T> CompletableFuture<T> enqueue(Supplier<T> supplier) {
        var result=new CompletableFuture<T>();
        try {
            return result.completeAsync(supplier,task->pool.execute(new Pending(task,result)));
        } catch (RejectedExecutionException e) {
            rejected.incrementAndGet();
            result.completeExceptionally(e);
            return result;
        }
    }
    private void abortQueued() {
        for (var task:pool.shutdownNow()) {
            if (task instanceof Pending pending)
                pending.result().completeExceptionally(new RejectedExecutionException("SQL worker stopped"));
        }
    }

    public AutoCloseable subscribe(Consumer<Change> sub) {
        subscribers.add(sub);
        return () -> subscribers.remove(sub);
    }
    private void notifyListener(Consumer<Change> sub,Change event) {
        try { sub.accept(event); }
        catch (RuntimeException ex) { logger.warning("Change listener failed: " + ex.getClass().getName()); }
    }
    CompletableFuture<Void> dispatch(List<Consumer<Change>> observers,List<Change> events) {
        if (events.isEmpty() || observers.isEmpty()) return CompletableFuture.completedFuture(null);
        var targets=List.copyOf(observers);
        return this.<Void>enqueue(()->{
            for (var event:events) for (var observer:targets) notifyListener(observer,event);
            return null;
        }).whenComplete((ignored,error)->{
            if (error!=null) logger.warning("Observation queue unavailable");
        });
    }
    public CompletableFuture<Void> open() {
        return enqueue(() -> {
            var cfg = new HikariConfig();
            cfg.setJdbcUrl(settings.jdbc());
            cfg.setDriverClassName(settings.driver());
            cfg.setMaximumPoolSize(settings.local() ? 1 : settings.workers());
            cfg.setConnectionTimeout(5000);
            cfg.setPoolName("RiveCore");
            if (settings.local()) cfg.setConnectionInitSql("PRAGMA foreign_keys=ON");
            else {
                cfg.setUsername(settings.user());
                cfg.setPassword(settings.password());
            }
            source = new HikariDataSource(cfg);
            try (var db = source.getConnection()) {
                migrate(db);
            } catch (IOException | SQLException e) { throw new CompletionException(e); }
            return null;
        });
    }
    private void migrate(Connection connection) throws SQLException, IOException {
        var tx = new Sql(connection);
        tx.update("CREATE TABLE IF NOT EXISTS schema_versions (version_no INTEGER PRIMARY KEY)");
        int version = tx.first("SELECT COALESCE(MAX(version_no),0) FROM schema_versions", r -> r.getInt(1)).orElseThrow();
        if (version > SCHEMA_VERSION) throw new SQLException("Newer database version");
        for (int n = version + 1; n <= SCHEMA_VERSION; n++) {
            connection.setAutoCommit(false);
            try (var stream = Objects.requireNonNull(getClass().getResourceAsStream("/sql/v" + n + ".sql"))) {
                for (String stmt : new String(stream.readAllBytes(), StandardCharsets.UTF_8).split(";"))
                    if (!stmt.isBlank()) tx.update(stmt.trim());
                tx.update("INSERT INTO schema_versions VALUES (?)", n);
                connection.commit();
            } catch (Exception e) { connection.rollback(); throw e; }
        }
    }

    private enum Mode { READ, WRITE, PREVIEW }

    public <T> CompletableFuture<T> read(Work<T> work) { return submit(Mode.READ, work); }
    public <T> CompletableFuture<T> write(Work<T> work) { return submit(Mode.WRITE, work); }

    /**
     * Runs transactional DML under the normal write guard and returns its result after rollback.
     * Keep all changes in the supplied transaction. DDL and external effects cannot be rolled back reliably.
     */
    public <T> CompletableFuture<T> preview(Work<T> work) { return submit(Mode.PREVIEW, work); }

    private <T> CompletableFuture<T> submit(Mode mode, Work<T> work) {
        return submit(mode,work,null);
    }
    private <T> CompletableFuture<T> submit(Mode mode, Work<T> work, Change event) {
        return enqueue(() -> {
            T result;
            try (var connection = source.getConnection()) {
                connection.setAutoCommit(false);
                var tx = new Sql(connection);
                try {
                    // Acquire before any reads. This also takes SQLite's reserved write lock.
                    if (mode != Mode.READ && tx.update("UPDATE rive_lock SET revision=revision+1 WHERE id=1") != 1)
                        throw new SQLException("Missing write guard");
                    result = work.run(tx);
                    if (mode == Mode.PREVIEW) connection.rollback();
                    else connection.commit();
                } catch (Exception e) { connection.rollback(); throw e; }
            } catch (SQLException e) {
                logger.severe("SQL operation failed, state " + e.getSQLState() + ", code " + e.getErrorCode());
                throw new CompletionException(e);
            }
            // Dispatch on this worker only after returning its connection to the pool.
            if (event!=null) for (var sub:subscribers) notifyListener(sub,event);
            return result;
        });
    }

    public record Delta<T>(T value, String before, String after,String outcome) {
        public Delta(T value,String before,String after) {this(value,before,after,"ok");}
        public static Delta<Boolean> request() {return new Delta<>(true,"","","requested");}
    }
    public <T> CompletableFuture<T> change(Actor actor, String target, String action, String reason, Work<Delta<T>> work) {
        return journal().change(actor,target,action,reason,work);
    }

    Journal journal() { return new Journal(server(),tx->null); }

    /** A server identity and authorization check bound to the transaction that records a mutation. */
    final class Journal {
        private final String origin;
        private final Work<Void> authorize;
        Journal(String origin,Work<Void> authorize) {
            this.origin=origin;
            this.authorize=authorize;
        }
        String server() { return origin; }
        <T> CompletableFuture<T> change(Actor actor,String target,String action,String reason,Work<Delta<T>> work) {
            return commit(origin,actor,target,action,reason,tx->{
                authorize.run(tx);
                return work.run(tx);
            });
        }
    }
    private <T> CompletableFuture<T> commit(String origin,Actor actor,String target,String action,String reason,Work<Delta<T>> work) {
        var event = new Change(UUID.randomUUID(), action, target, System.currentTimeMillis(), origin);
        return submit(Mode.WRITE,tx -> {
            var delta = work.run(tx);
            LiveChanges.record(tx,action,target);
            if (action.startsWith("permission.") || action.startsWith("rank."))
                tx.update("UPDATE policy_revision SET revision=revision+1 WHERE id=1");
            if (tx.update("INSERT INTO audit_logs VALUES (?,?,?,?,?,?,?,?,?,?,?)", event.correlation(), actor.id(),
                    actor.name(), target, action, delta.before(), delta.after(), reason, origin, event.timestamp(), delta.outcome())!=1)
                throw new SQLException("Missing audit entry");
            return delta.value();
        },event);
    }
    @Override public void close() {
        pool.shutdown();
        try {
            if (!pool.awaitTermination(15, TimeUnit.SECONDS)) {
                logger.severe("SQL shutdown timeout");
                abortQueued();
            }
        } catch (InterruptedException e) { abortQueued(); Thread.currentThread().interrupt(); }
        finally { if (source != null) source.close(); }
    }
}
