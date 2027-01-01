package dev.rive.storage;

import dev.rive.api.RankService;
import dev.rive.api.RankService.Definition;
import dev.rive.common.Policy.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;

/**
 * One owner per backend. Only the read-only View is registered with Bukkit.
 * The monitor protects publication, pin transitions and access order. SQL, policy
 * evaluation and completion of externally observable futures run outside it.
 */
public final class RankCache implements AutoCloseable {
    public static final int DEFAULT_MINUTES=30, DEFAULT_OFFLINE=10000;
    public static final int MAX_MINUTES=10080, MAX_OFFLINE=100000;
    private static final int MAX_BATCH=10000, MAX_WAITING=32768;
    public record Stats(int online,int offline,int loading,long hits,long misses,long loads,
                        long graphLoads,long evictions,long invalidations,long failures,long rejected) {}
    interface Source {
        CompletableFuture<Graph> graph();
        CompletableFuture<Map<UUID,Account>> accounts(List<UUID> ids,Graph graph);
        default <T> CompletableFuture<T> dispatch(Supplier<T> work) {
            return CompletableFuture.completedFuture(work.get());
        }
    }
    private record Offline(Account account,long touched) {}
    private final Source source;
    private final int maximum;
    private final long idle;
    private final LongSupplier nanos,millis;
    private final RankService view=new View();
    // A null online value reserves a session while its fresh read is pending.
    private final Map<UUID,Account> online=new HashMap<>();
    private final LinkedHashMap<UUID,Offline> offline=new LinkedHashMap<>(16,0.75f,true);
    private final Map<UUID,CompletableFuture<Account>> loading=new HashMap<>();
    private final Set<CompletableFuture<?>> requests=new HashSet<>();
    private CompletableFuture<Graph> generation;
    private List<Definition> catalog;
    private boolean closed,suspended;
    private int waiting;
    private long hits,misses,loads,graphLoads,evictions,invalidations,failures,rejected;

    public RankCache(Database db,Graph initial,int minutes,int maximum) {
        this(new Source() {
            public CompletableFuture<Graph> graph() {return db.read(Access::graph);}
            public CompletableFuture<Map<UUID,Account>> accounts(List<UUID> ids,Graph graph) {
                return db.read(tx->Access.loadBatch(tx,ids,graph));
            }
            public <T> CompletableFuture<T> dispatch(Supplier<T> work) {return db.enqueue(work);}
        },initial,minutes,maximum,System::nanoTime,System::currentTimeMillis);
    }
    RankCache(Source source,Graph initial,int minutes,int maximum,LongSupplier nanos,LongSupplier millis) {
        if (minutes<1 || minutes>MAX_MINUTES || maximum<1 || maximum>MAX_OFFLINE)
            throw new IllegalArgumentException("rank-cache");
        this.source=source;
        this.maximum=maximum;
        this.idle=TimeUnit.MINUTES.toNanos(minutes);
        this.nanos=nanos;
        this.millis=millis;
        generation=CompletableFuture.completedFuture(Objects.requireNonNull(initial));
    }
    public RankService service() {return view;}
    public synchronized Stats stats() {
        return new Stats(online.size(),offline.size(),loading.size(),hits,misses,loads,graphLoads,evictions,
                invalidations,failures,rejected);
    }
    public synchronized void cleanUp() {
        long now=nanos.getAsLong();
        for (int i=0;i<Access.ACCOUNT_BATCH_SIZE && !offline.isEmpty();i++) {
            if (now-offline.firstEntry().getValue().touched()<idle) break;
            offline.pollFirstEntry();
            evictions++;
        }
    }
    private void retain(Account account) {
        offline.put(account.id(),new Offline(account,nanos.getAsLong()));
        if (offline.size()>maximum) {
            offline.pollFirstEntry();
            evictions++;
        }
    }
    private Account present(UUID id) {
        var account=online.get(id);
        if (account!=null) return account;
        var entry=offline.get(id);
        if (entry==null) return null;
        long now=nanos.getAsLong();
        if (now-entry.touched()>=idle) {
            offline.remove(id);
            evictions++;
            return null;
        }
        offline.put(id,new Offline(entry.account(),now));
        return entry.account();
    }
    /** Never authorize a new session from an offline hit or a pre-login read. */
    public synchronized void pin(UUID id) {
        if (closed) return;
        invalidate(Set.of(id));
        online.put(id,null);
    }
    public synchronized void unpin(UUID id) {
        var account=online.remove(id);
        if (account!=null) retain(account);
    }
    public synchronized boolean current(Account account) {
        return online.get(account.id())==account;
    }
    public synchronized void invalidate(Collection<UUID> ids) {
        for (var id:ids) {
            if (online.containsKey(id)) online.put(id,null);
            offline.remove(id);
            loading.remove(id);
            invalidations++;
        }
    }
    public synchronized void invalidateGraph() {
        generation=null;
        catalog=null;
        online.replaceAll((id,account)->null);
        offline.clear();
        loading.clear();
        invalidations++;
    }
    public synchronized void suspend() {suspended=true;invalidateGraph();}
    public synchronized void resume() {suspended=false;}
    @Override public void close() {
        List<CompletableFuture<?>> pending;
        synchronized (this) {
            closed=true;
            pending=new ArrayList<>(requests);
            pending.addAll(loading.values());
            if (generation!=null) pending.add(generation);
            invalidateGraph();
            online.clear();
            requests.clear();
        }
        pending.forEach(f->f.completeExceptionally(new IllegalStateException("Rank service stopped")));
    }

    private static IllegalStateException stale() {return new IllegalStateException("Rank snapshot superseded");}
    private CompletableFuture<Graph> snapshot() {
        CompletableFuture<Graph> ticket;
        synchronized (this) {
            if (closed || suspended) return CompletableFuture.failedFuture(new IllegalStateException("Rank service unavailable"));
            if (generation!=null) return generation;
            generation=ticket=new CompletableFuture<>();
            graphLoads++;
        }
        source.graph().whenComplete((graph,error)->{
            boolean current;
            synchronized (this) {
                current=generation==ticket;
                if (error!=null) {
                    failures++;
                    if (current) generation=null;
                }
            }
            if (!current) ticket.completeExceptionally(stale());
            else if (error!=null) ticket.completeExceptionally(error);
            else ticket.complete(graph);
        });
        return ticket;
    }
    /** Account for waiters as well as unique SQL loads, including many calls for one UUID.
     * A caller cancelling or completing its own future cannot release this budget early. */
    private <T> CompletableFuture<T> request(int cost,Supplier<CompletableFuture<T>> start) {
        var result=new CompletableFuture<T>();
        synchronized (this) {
            if (closed || suspended) return CompletableFuture.failedFuture(new IllegalStateException("Rank service unavailable"));
            if (cost>MAX_WAITING-waiting) {
                rejected++;
                return CompletableFuture.failedFuture(new RejectedExecutionException("Rank lookup capacity exceeded"));
            }
            requests.add(result);
            waiting+=cost;
        }
        CompletableFuture<T> work;
        try {work=start.get();}
        catch (RuntimeException error) {work=CompletableFuture.failedFuture(error);}
        work.whenComplete((value,error)->{
            synchronized (this) {
                requests.remove(result);
                waiting-=cost;
            }
            if (error!=null) result.completeExceptionally(error);
            else result.complete(value);
        });
        return result;
    }
    public CompletableFuture<Graph> graph() {return snapshot().copy();}

    private void load(Graph graph,Map<UUID,CompletableFuture<Account>> batch) {
        source.accounts(List.copyOf(batch.keySet()),graph).whenComplete((values,error)->{
            Throwable problem=error;
            if (problem==null) for (var id:batch.keySet()) {
                var account=values.get(id);
                if (account==null || !id.equals(account.id()) || account.graph()!=graph
                        || account.grants().stream().anyMatch(g->!graph.ranks().containsKey(g.rank()))) {
                    problem=new IllegalStateException("Inconsistent rank account read");
                    break;
                }
            }
            synchronized (this) {
                if (problem!=null) failures++;
                for (var entry:batch.entrySet()) {
                    var id=entry.getKey();
                    // The promise is the generation token for this UUID. A late response
                    // cannot remove a replacement read or install the previous generation.
                    if (!loading.remove(id,entry.getValue()) || problem!=null) continue;
                    if (online.containsKey(id)) online.put(id,values.get(id));
                    else retain(values.get(id));
                }
            }
            for (var entry:batch.entrySet()) {
                if (problem==null) entry.getValue().complete(values.get(entry.getKey()));
                else entry.getValue().completeExceptionally(problem);
            }
        });
    }

    private <T> CompletableFuture<T> accounts(List<UUID> ids,boolean session,Function<Map<UUID,Account>,T> resolve) {
        var ticket=snapshot();
        return ticket.thenCompose(graph->{
            long revision;
            long start=nanos.getAsLong();
            synchronized (this) {revision=invalidations;}
            var result=new ConcurrentHashMap<UUID,Account>();
            var pending=new ArrayList<CompletableFuture<Void>>();
            var batch=new LinkedHashMap<UUID,CompletableFuture<Account>>();
            for (var id:ids) {
                CompletableFuture<Account> flight;
                synchronized (this) {
                    if (generation!=ticket) break;
                    var found=present(id);
                    if (found!=null) {
                        hits++;
                        result.put(id,found);
                        continue;
                    }
                    misses++;
                    flight=loading.get(id);
                    if (flight==null) {
                        flight=new CompletableFuture<>();
                        loads++;
                        loading.put(id,flight);
                        batch.put(id,flight);
                    }
                }
                pending.add(flight.thenAccept(account->result.put(id,account)));
                // Pack misses across hit boundaries, keeping every SQL request bounded.
                if (batch.size()==Access.ACCOUNT_BATCH_SIZE) {
                    load(graph,batch);
                    batch=new LinkedHashMap<>();
                }
            }
            if (!batch.isEmpty()) load(graph,batch);
            return CompletableFuture.allOf(pending.toArray(CompletableFuture[]::new)).thenApply(done->{
                if (result.size()!=ids.size()) throw stale();
                var resolved=resolve.apply(result);
                // Paper checks each session again immediately before attachment.
                synchronized (this) {
                    if (generation!=ticket) throw stale();
                    if (!session && (revision!=invalidations || nanos.getAsLong()-start>=idle))
                        for (var entry:result.entrySet())
                            if (present(entry.getKey())!=entry.getValue()) throw stale();
                }
                return resolved;
            });
        });
    }
    /** Internal only. Pin/invalidate first and check current(account) on the main thread before applying. */
    public CompletableFuture<Map<UUID,Account>> onlineAccounts(List<UUID> ids) {
        return accounts(ids,true,Map::copyOf);
    }
    private <T> CompletableFuture<T> resolve(Collection<UUID> players,Function<Map<UUID,Account>,T> map) {
        if (players.size()>MAX_BATCH) return CompletableFuture.failedFuture(new IllegalArgumentException("Too many rank inputs"));
        var ids=List.copyOf(new LinkedHashSet<>(players));
        return request(Math.max(1,ids.size()),()->{
            if (ids.isEmpty()) return CompletableFuture.completedFuture(map.apply(Map.of()));
            if (ids.size()>Access.ACCOUNT_BATCH_SIZE)
                return source.dispatch(()->accounts(ids,false,map)).thenCompose(Function.identity());
            return accounts(ids,false,map);
        });
    }
    private static Definition definition(Account account,Map<String,String> context,long now,boolean visible) {
        var policy=account.ranksAt(context,now);
        if (!visible) return Access.definition(account.graph(),policy.primary());
        var rank=policy.presentation();
        var parents=account.graph().parents().get(rank.id());
        if (parents.isEmpty()) return Access.definition(account.graph(),rank);
        var publicParents=new HashSet<String>();
        for (var parent:parents) if (!account.graph().get(parent).hidden()) publicParents.add(parent);
        return new Definition(rank.id(),rank.weight(),rank.prefix(),rank.suffix(),rank.color(),publicParents,rank.metadata());
    }
    private Optional<Definition> cached(UUID player,Map<String,String> context,boolean visible) {
        Objects.requireNonNull(player);
        var copy=Map.copyOf(context);
        Account account;
        synchronized (this) {
            account=present(player);
            if (account==null) {misses++;return Optional.empty();}
            hits++;
        }
        return Optional.of(definition(account,copy,millis.getAsLong(),visible));
    }
    private final class View implements RankService {
        @Override public CompletionStage<List<Definition>> ranks() {
            return request(1,()->{
                var ticket=snapshot();
                return ticket.thenApply(graph->{
                    synchronized (RankCache.this) {
                        if (ticket!=generation) throw stale();
                        if (catalog!=null) return catalog;
                    }
                    var result=Access.definitions(graph);
                    synchronized (RankCache.this) {
                        if (ticket!=generation) throw stale();
                        catalog=result;
                    }
                    return result;
                });
            });
        }
        @Override public CompletionStage<Definition> primary(UUID player,Map<String,String> context) {
            var copy=Map.copyOf(context);
            return resolve(List.of(player),rows->definition(rows.get(player),copy,millis.getAsLong(),false));
        }
        @Override public CompletionStage<Definition> presentation(UUID player,Map<String,String> context) {
            var copy=Map.copyOf(context);
            return resolve(List.of(player),rows->definition(rows.get(player),copy,millis.getAsLong(),true));
        }
        @Override public Optional<Definition> cachedPrimary(UUID player,Map<String,String> context) {
            return cached(player,context,false);
        }
        @Override public Optional<Definition> cachedPresentation(UUID player,Map<String,String> context) {
            return cached(player,context,true);
        }
        @Override public CompletionStage<Map<UUID,Definition>> presentations(Collection<UUID> players,Map<String,String> context) {
            var copy=Map.copyOf(context);
            return resolve(players,rows->{
                long now=millis.getAsLong();
                var result=new HashMap<UUID,Definition>();
                rows.forEach((id,account)->result.put(id,definition(account,copy,now,true)));
                return Map.copyOf(result);
            });
        }
    }
}
