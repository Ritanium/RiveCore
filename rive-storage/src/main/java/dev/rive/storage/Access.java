package dev.rive.storage;

import dev.rive.api.*;
import dev.rive.api.RankService.Definition;
import dev.rive.common.*;
import dev.rive.common.Policy.*;
import dev.rive.storage.Database.Delta;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;
import static dev.rive.common.Inputs.*;

public final class Access implements PermissionService, GrantService {
    private final Database db;
    private final Database.Journal journal;
    private final Set<String> protectedIds;
    public Access(Database db, Collection<String> protectedIds) {this(db,protectedIds,db.journal());}
    Access(Database db, Collection<String> protectedIds,Database.Journal journal) {
        this.journal=journal;
        this.db = db;
        this.protectedIds = Inputs.protectedIds(protectedIds);
    }
    public CompletableFuture<Graph> seed(Map<String,Integer> weights, List<String> defaults) {
        return db.write(tx -> {
            if (tx.first("SELECT id FROM ranks",r -> r.getString(1)).isEmpty()) {
                for (var entry : weights.entrySet()) {
                    String id = name(entry.getKey());
                    tx.update("INSERT INTO ranks VALUES (?,?,?,?,?)",id,entry.getValue(),
                            id.equals("default") ? "" : "[" + id + "] ","","white");
                }
                for (String key : defaults) tx.update("INSERT INTO permission_rules VALUES (?,?,?,?,?,?)",
                        "default","rank",node(key),1,"",Long.MAX_VALUE);
            }
            return graph(tx);
        });
    }
    private static Rule rule(ResultSet r) throws SQLException {
        return new Rule(r.getString(1),r.getString(3),r.getInt(4)==1,
                contexts(r.getString(5).split(",")),r.getLong(6));
    }
    public static Graph graph(Sql tx) throws SQLException {
        var metadata=new HashMap<String,Map<String,String>>();
        for (var row:tx.rows("SELECT rank_id,meta_key,meta_value FROM rank_metadata",
                r->List.of(r.getString(1),r.getString(2),r.getString(3))))
            metadata.computeIfAbsent(row.getFirst(),id->new TreeMap<>()).put(row.get(1),row.get(2));
        var ranks = new TreeMap<String,Rank>();
        for (var rank : tx.rows("SELECT * FROM ranks",r -> new Rank(r.getString(1),r.getInt(2),
                r.getString(3),r.getString(4),r.getString(5),metadata.getOrDefault(r.getString(1),Map.of()))))
            ranks.put(rank.id(),rank);
        var edges = new TreeMap<String,Set<String>>();
        for (var edge : tx.rows("SELECT * FROM rank_inheritance",r -> Map.entry(r.getString(1),r.getString(2))))
            edges.computeIfAbsent(edge.getKey(),k -> new TreeSet<>()).add(edge.getValue());
        return new Graph(ranks,edges,tx.rows("SELECT * FROM permission_rules WHERE kind='rank'",Access::rule));
    }
    private static Grant grant(ResultSet r) throws SQLException {
        return new Grant(UUID.fromString(r.getString(1)),UUID.fromString(r.getString(2)),r.getString(3),
                r.getString(4),r.getString(5),r.getLong(6),r.getLong(7),r.getLong(8),
                r.getString(9),r.getString(10),r.getLong(11));
    }
    public static Account load(Sql tx, UUID id, Graph graph) throws SQLException {
        return new Account(id, graph,tx.rows("SELECT * FROM permission_rules WHERE kind='user' AND owner_id=?",
                Access::rule,id),tx.rows("SELECT * FROM rank_grants WHERE player=? AND revoked_at=0 AND ends>?",
                Access::grant,id,System.currentTimeMillis()));
    }
    public static final int ACCOUNT_BATCH_SIZE=128;

    /** Load a bounded set against the same rank graph, including accounts with no rules or grants. */
    public static Map<UUID,Account> loadBatch(Sql tx,List<UUID> ids,Graph graph) throws SQLException {
        if (ids.isEmpty()) return Map.of();
        if (ids.size()>ACCOUNT_BATCH_SIZE) throw new IllegalArgumentException("account batch too large");
        if (ids.size()==1) return Map.of(ids.getFirst(),load(tx,ids.getFirst(),graph));
        String parameters=String.join(",",Collections.nCopies(ids.size(),"?"));
        Map<UUID,List<Rule>> rules=new HashMap<>();
        for (var rule:tx.rows("SELECT * FROM permission_rules WHERE kind='user' AND owner_id IN ("+parameters+")",
                Access::rule,ids.toArray()))
            rules.computeIfAbsent(UUID.fromString(rule.owner()),k->new ArrayList<>()).add(rule);
        Map<UUID,List<Grant>> grants=new HashMap<>();
        var args=new ArrayList<Object>(ids);
        args.add(System.currentTimeMillis());
        for (var grant:tx.rows("SELECT * FROM rank_grants WHERE player IN ("+parameters+") AND revoked_at=0 AND ends>?",
                Access::grant,args.toArray()))
            grants.computeIfAbsent(grant.player(),k->new ArrayList<>()).add(grant);
        var result=new HashMap<UUID,Account>();
        for (var id:ids) result.put(id,new Account(id,graph,rules.getOrDefault(id,List.of()),grants.getOrDefault(id,List.of())));
        return Map.copyOf(result);
    }
    public CompletableFuture<Account> account(UUID id) { return db.read(tx -> load(tx,id,graph(tx))); }
    @Override public CompletionStage<Result> check(UUID id,String key,Map<String,String> context) {
        var copy = Map.copyOf(context);
        return account(id).thenApply(a -> a.at(copy,System.currentTimeMillis()).check(key));
    }
    static Definition definition(Graph graph,Rank rank) {
        return new Definition(rank.id(),rank.weight(),rank.prefix(),rank.suffix(),rank.color(),graph.parents().get(rank.id()),rank.metadata());
    }
    static List<Definition> definitions(Graph graph) {
        return graph.ranks().values().stream().sorted(Comparator.comparingInt(Rank::weight).reversed().thenComparing(Rank::id))
                .map(rank->definition(graph,rank)).toList();
    }
    public CompletableFuture<List<Definition>> ranks() {return db.read(tx->definitions(graph(tx)));}
    public CompletableFuture<Definition> primary(UUID player,Map<String,String> context) {
        var copy=Map.copyOf(context);
        return account(player).thenApply(a->definition(a.graph(),a.at(copy,System.currentTimeMillis()).primary()));
    }
    private static Assignment assignment(Grant grant) {
        return new Assignment(grant.id(),grant.player(),grant.rank(),grant.issuer(),grant.reason(),grant.created(),
                grant.starts(),grant.ends(),grant.scope(),grant.revokedBy(),grant.revokedAt());
    }
    @Override public CompletableFuture<List<Assignment>> historyOfGrants(UUID player) {
        return grants(player,false).thenApply(items->items.stream().map(Access::assignment).toList());
    }
    @Override public CompletableFuture<Optional<Assignment>> grant(UUID id) {
        return grants(id,true).thenApply(items->items.stream().findFirst().map(Access::assignment));
    }
    public Policy guard(Sql tx, Actor actor, UUID target, String permission) throws SQLException {
        if (actor.console()) return null;
        return guard(tx,actor,target,permission,graph(tx),System.currentTimeMillis());
    }
    private Policy guard(Sql tx,Actor actor,UUID target,String permission,Graph g,long now) throws SQLException {
        if (actor.console()) return null;
        checkSubject(tx,actor,target.toString(),protectedIds);
        var ctx = Map.of("server",journal.server());
        var staff = load(tx,UUID.fromString(actor.id()),g).at(ctx,now);
        var other = load(tx,target,g);
        int max = other.grants().stream().mapToInt(x -> g.ceiling(x.rank())).max().orElse(0);
        var authority = other.at(ctx,now);
        if (!staff.check(permission).allowed() || staff.authority() <= Math.max(max,authority.authority())
                || authority.check("rivecore.immunity").allowed())
            throw new IllegalArgumentException("denied");
        return staff;
    }
    // Policy editors are root administrators. Only an explicit permanent direct console assignment qualifies.
    private static boolean isRoot(Sql tx,String id) throws SQLException {
        return tx.first("SELECT allowed FROM permission_rules WHERE owner_id=? AND kind='user' AND node=? AND context_key='' AND expires=?",
                rs -> rs.getInt(1),id,"rivecore.policy.root",Long.MAX_VALUE).orElse(0)==1;
    }
    static void checkSubject(Sql tx,Actor actor,String target,Set<String> protectedIds) throws SQLException {
        if (!actor.console() && (protectedIds.contains(target) || actor.id().equals(target) || isRoot(tx,target)))
            throw new IllegalArgumentException("denied");
    }
    private void root(Sql tx,Actor actor) throws SQLException {
        if (!actor.console() && !isRoot(tx,actor.id())) throw new IllegalArgumentException("denied");
    }
    public CompletableFuture<String> set(Actor actor,String kind,String owner,String key,Boolean value,
                                         Map<String,String> context,long expires) {
        String id = kind.equals("rank") ? name(owner) : accountId(owner);
        String n = node(key), ctx = encode(context);
        if (!Set.of("rank","user").contains(kind) || n.equals("rivecore.policy.root") && !actor.console())
            throw new IllegalArgumentException("denied");
        return journal.change(actor,id,"permission." + kind,n,tx -> {
            root(tx,actor);
            if (kind.equals("user")) checkSubject(tx,actor,id,protectedIds);
            if (kind.equals("rank")) graph(tx).get(id);
            var old = tx.first("SELECT * FROM permission_rules WHERE owner_id=? AND kind=? AND node=? AND context_key=?",
                    Access::rule,id,kind,n,ctx);
            tx.update("DELETE FROM permission_rules WHERE owner_id=? AND kind=? AND node=? AND context_key=?",id,kind,n,ctx);
            if (value!=null) tx.update("INSERT INTO permission_rules VALUES (?,?,?,?,?,?)",
                    id,kind,n,value ? 1 : 0,ctx,expires);
            Editor.invalidateDirectAccess(tx,kind,id,n);
            return new Delta<>(n,old.toString(),value+" "+ctx+" "+expires);
        });
    }
    public CompletableFuture<Graph> edit(Actor actor,String operation,String key,String input) {
        String id = name(key);
        return journal.change(actor,id,"rank."+operation,"",tx -> {
            root(tx,actor);
            var before = graph(tx);
            if (!operation.equals("create")) before.get(id);
            switch (operation) {
                case "create" -> {
                    if (before.ranks().containsKey(id)) throw new IllegalArgumentException("conflict");
                    tx.update("INSERT INTO ranks VALUES (?,0,'','','white')",id);
                }
                case "delete" -> {
                    if (id.equals("default") || tx.first("SELECT id FROM rank_grants WHERE rank_id=? AND revoked_at=0 AND ends>?",
                            r -> r.getString(1),id,System.currentTimeMillis()).isPresent())
                        throw new IllegalArgumentException("conflict");
                    tx.update("DELETE FROM rank_metadata WHERE rank_id=?",id);
                    tx.update("DELETE FROM rank_inheritance WHERE child=? OR parent=?",id,id);
                    tx.update("DELETE FROM permission_rules WHERE kind='rank' AND owner_id=?",id);
                    tx.update("DELETE FROM ranks WHERE id=?",id);
                }
                case "rename" -> {
                    String next = name(input);
                    if (id.equals("default") || before.ranks().containsKey(next)) throw new IllegalArgumentException("conflict");
                    var rank = before.get(id);
                    tx.update("INSERT INTO ranks VALUES (?,?,?,?,?)",next,rank.weight(),rank.prefix(),rank.suffix(),rank.color());
                    tx.update("UPDATE rank_metadata SET rank_id=? WHERE rank_id=?",next,id);
                    tx.update("UPDATE rank_inheritance SET child=? WHERE child=?",next,id);
                    tx.update("UPDATE rank_inheritance SET parent=? WHERE parent=?",next,id);
                    tx.update("UPDATE permission_rules SET owner_id=? WHERE kind='rank' AND owner_id=?",next,id);
                    tx.update("UPDATE rank_grants SET rank_id=? WHERE rank_id=? AND revoked_at=0 AND ends>?",next,id,System.currentTimeMillis());
                    tx.update("DELETE FROM ranks WHERE id=?",id);
                }
                case "inherit","uninherit" -> {
                    String parent = before.get(name(input)).id();
                    tx.update("DELETE FROM rank_inheritance WHERE child=? AND parent=?",id,parent);
                    if (operation.equals("inherit")) tx.update("INSERT INTO rank_inheritance VALUES (?,?)",id,parent);
                }
                case "setdisplay","sethidden","setstaff","setdonor","setmeta","unsetmeta" -> {
                    String[] fields=input.split(" ",2);
                    String meta=switch(operation) {
                        case "setdisplay" -> "display_name";
                        case "setmeta","unsetmeta" -> name(fields[0]);
                        default -> operation.substring(3);
                    };
                    boolean unset=operation.equals("unsetmeta");
                    if ((unset && fields.length!=1) || (operation.equals("setmeta") && fields.length!=2))
                        throw new IllegalArgumentException("usage");
                    String value=operation.equals("setmeta")?fields[1]:input;
                    if (!unset) Rank.validateMetadata(id,meta,value);
                    tx.update("DELETE FROM rank_metadata WHERE rank_id=? AND meta_key=?",id,meta);
                    if (!unset) tx.update("INSERT INTO rank_metadata VALUES (?,?,?)",id,meta,value);
                }
                case "setweight" -> tx.update("UPDATE ranks SET weight=? WHERE id=?",Integer.parseInt(input),id);
                case "setprefix" -> tx.update("UPDATE ranks SET prefix=? WHERE id=?",text(input),id);
                case "setsuffix" -> tx.update("UPDATE ranks SET suffix=? WHERE id=?",text(input),id);
                case "setcolor" -> {
                    if (!input.matches("#[0-9a-fA-F]{6}|[a-z_]{3,30}")) throw new IllegalArgumentException("invalid");
                    tx.update("UPDATE ranks SET color=? WHERE id=?",input,id);
                }
                default -> throw new IllegalArgumentException("usage");
            }
            var after = graph(tx);
            return new Delta<>(after,before.ranks().get(id)+" "+before.parents().get(id),input+" "+after.ranks().get(id));
        });
    }
    private void delegate(Sql tx, Actor actor, UUID target, String rank, String scope) throws SQLException {
        if (actor.console()) return;
        var graph=graph(tx);
        var staff=guard(tx,actor,target,"rivecore.grant.manage",graph,System.currentTimeMillis());
        requireDelegation(staff,graph,rank,scope);
    }
    private void requireDelegation(Policy staff,Graph graph,String rank,String scope) {
        if (staff!=null && (!scope.equals(journal.server()) || !staff.check("rivecore.grant.assign."+rank).allowed()
                || graph.ceiling(rank)>=staff.authority())) throw new IllegalArgumentException("denied");
    }
    private static Grant insertGrant(Sql tx,Actor actor,UUID target,String rank,String reason,long now,
                                     long start,long end,String scope) throws SQLException {
        var item=new Grant(UUID.randomUUID(),target,rank,actor.id(),reason,now,start,end,scope,"",0);
        if (tx.update("INSERT INTO rank_grants VALUES (?,?,?,?,?,?,?,?,?,?,?)",
                item.id(),target,rank,actor.id(),reason,now,start,end,scope,"",0)!=1) throw new SQLException("Missing grant");
        return item;
    }
    private static void revokeGrant(Sql tx,Actor actor,UUID id,long now) throws SQLException {
        if (tx.update("UPDATE rank_grants SET revoked_by=?,revoked_at=? WHERE id=? AND revoked_at=0",
                actor.id(),now,id)!=1) throw new IllegalArgumentException("conflict");
    }
    public CompletableFuture<UUID> issue(Actor actor,UUID target,String rank,long start,long end,String scope,String reason) {
        String key = name(rank);
        if (!scope.equals("*") && !scope.equals(name(scope)) || end<=start) throw new IllegalArgumentException("invalid");
        return journal.change(actor,target.toString(),"grant.create",text(reason),tx -> {
            graph(tx).get(key);
            delegate(tx,actor,target,key,scope);
            var item=insertGrant(tx,actor,target,key,reason,System.currentTimeMillis(),start,end,scope);
            return new Delta<>(item.id(),"",item.toString());
        });
    }
    public CompletableFuture<UUID> revoke(Actor actor,UUID target,UUID id,String reason) {
        return journal.change(actor,target.toString(),"grant.revoke",text(reason),tx -> {
            var g = tx.first("SELECT * FROM rank_grants WHERE id=? AND player=? AND revoked_at=0",
                    Access::grant,id,target).orElseThrow();
            delegate(tx,actor,target,g.rank(),g.scope());
            revokeGrant(tx,actor,id,System.currentTimeMillis());
            return new Delta<>(id,g.toString(),"revoked");
        });
    }
    /** A single serialized change replaces exactly one membership and never extends its lifetime. */
    public CompletableFuture<Optional<Grant>> move(Actor actor,UUID target,RankTrack track,boolean promote,String reason) {
        String action=promote?"grant.promote":"grant.demote";
        String detail=text(reason);
        return journal.change(actor,target.toString(),action,track.id()+" "+detail,tx->{
            var graph=graph(tx);
            long now=System.currentTimeMillis();
            var staff=guard(tx,actor,target,"rivecore.grant.manage",graph,now);
            if (staff!=null && !staff.check(track.permission()).allowed()) throw new IllegalArgumentException("denied");
            track.ranks().forEach(graph::get);
            var ranks=Set.copyOf(track.ranks());
            var candidates=tx.rows("SELECT * FROM rank_grants WHERE player=? AND revoked_at=0 AND ends>?",
                    Access::grant,target,now).stream().filter(grant->ranks.contains(grant.rank())).toList();
            var matching=candidates.stream().filter(g->g.scope().equals("*") || g.scope().equals(journal.server())).toList();
            if (matching.size()>1) throw new IllegalArgumentException("track-conflict");
            var current=matching.stream().findFirst();
            String scope=current.map(Grant::scope).orElse(journal.server());
            if (scope.equals("*") && candidates.size()>1 || current.isPresent() && current.get().starts()>now)
                throw new IllegalArgumentException("track-conflict");
            var next=track.step(current.map(Grant::rank),promote);
            current.ifPresent(grant->requireDelegation(staff,graph,grant.rank(),scope));
            next.ifPresent(rank->requireDelegation(staff,graph,rank,scope));
            if (current.isPresent()) revokeGrant(tx,actor,current.get().id(),now);
            Optional<Grant> result=next.isEmpty()?Optional.empty():Optional.of(insertGrant(tx,actor,target,
                    next.get(),detail,now,now,current.map(Grant::ends).orElse(Long.MAX_VALUE),scope));
            return new Delta<>(result,current.map(Grant::toString).orElse(""),result.map(Grant::toString).orElse(""));
        });
    }
    public CompletableFuture<List<Grant>> grants(UUID key,boolean byId) {
        return db.read(tx -> tx.rows("SELECT * FROM rank_grants WHERE "+(byId?"id":"player")+"=? ORDER BY created DESC,id DESC LIMIT 50",
                Access::grant,key));
    }
    /** A single owner's stored rules, including expired entries, without loading unrelated accounts or grants. */
    public CompletableFuture<List<Rule>> directRules(String kind,String owner) {
        String id=switch (kind) {
            case "user" -> accountId(owner);
            case "rank" -> name(owner);
            default -> throw new IllegalArgumentException("invalid");
        };
        return db.read(tx->{
            if (kind.equals("rank") && tx.first("SELECT id FROM ranks WHERE id=?",r->r.getString(1),id).isEmpty())
                throw new IllegalArgumentException("rank");
            return List.copyOf(tx.rows("SELECT * FROM permission_rules WHERE kind=? AND owner_id=? ORDER BY node,context_key",
                    Access::rule,kind,id));
        });
    }
    public CompletableFuture<List<Rule>> search(String node) {
        return db.read(tx -> tx.rows("SELECT * FROM permission_rules WHERE node=? LIMIT 100",Access::rule,node));
    }
}
