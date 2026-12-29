package dev.rive.storage;

import dev.rive.api.RiveAPI.Change;
import java.sql.SQLException;
import java.util.function.LongSupplier;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

/** Local state transitions are separate from the journal and never rebroadcast as remote writes. */
public final class Observations {
    private static final int PAGE=128;
    private record Cursor(long time,String id) {}
    private record Page(Cursor cursor,List<Change> events) {}
    private record Batch(Page grants,Page punishments) {}
    private final Database db;
    private final LongSupplier clock;
    private final List<Consumer<Change>> observers=new CopyOnWriteArrayList<>();
    private Set<String> online=Set.of();
    private Cursor grants,punishments;
    private boolean polling;

    Observations(Database db,LongSupplier clock) {
        this.db=db;
        this.clock=clock;
        grants=punishments=new Cursor(clock.getAsLong(),"");
    }
    synchronized AutoCloseable subscribe(Consumer<Change> listener) {
        Objects.requireNonNull(listener);
        if (observers.isEmpty()) grants=punishments=new Cursor(clock.getAsLong(),"");
        observers.add(listener);
        var writes=db.subscribe(listener);
        return ()->{observers.remove(listener);writes.close();};
    }
    private Change current(String action,String subject) {
        return new Change(UUID.randomUUID(),action,subject,clock.getAsLong(),db.server());
    }
    void loaded(UUID player) {
        if (!observers.isEmpty()) db.dispatch(observers,List.of(current("profile.load",player.toString())));
    }
    public void visibility(UUID player,boolean hidden) {
        if (!observers.isEmpty()) db.dispatch(observers,List.of(current(hidden?"vanish.enable":"vanish.disable",player.toString())));
    }
    public synchronized void servers(Set<String> servers) {
        if (!observers.isEmpty()) {
            var changes=new ArrayList<Change>();
            for (String id:servers) if (!online.contains(id)) changes.add(current("network.online",id));
            for (String id:online) if (!servers.contains(id)) changes.add(current("network.offline",id));
            db.dispatch(observers,changes);
        }
        online=Set.copyOf(servers);
    }

    /** Keyset pagination also handles multiple expirations at the same millisecond. */
    private Page page(Sql tx,Cursor last,long until,boolean grant) throws SQLException {
        if (until<=last.time) return new Page(last,List.of());
        String end=grant?"ends":"expires";
        String table=grant?"rank_grants":"punishments";
        String condition=grant?"starts<ends":"created<expires AND kind NOT IN ('warn','kick')";
        String action=grant?"grant.expire":"punish.expire";
        var changes=tx.rows("SELECT id,player,"+end+" FROM "+table+
                " WHERE revoked_at=0 AND scope IN ('*',?) AND "+condition+
                " AND "+end+">=? AND "+end+"<? AND ("+end+">? OR id>?) ORDER BY "+end+",id LIMIT "+PAGE,
                r->new Change(UUID.fromString(r.getString(1)),action,r.getString(2),r.getLong(3),db.server()),
                db.server(),last.time,until,last.time,last.id);
        if (changes.size()<PAGE) return new Page(new Cursor(until,""),changes);
        var tail=changes.getLast();
        return new Page(new Cursor(tail.timestamp(),tail.correlation().toString()),changes);
    }

    /** Poll at most one bounded page per category. Retry the same cursors after SQL or queue failure. */
    public synchronized CompletableFuture<Void> poll(boolean permissions,boolean moderation) {
        if (polling || observers.isEmpty() || !permissions && !moderation) return CompletableFuture.completedFuture(null);
        polling=true;
        var left=grants;
        var right=punishments;
        long until=clock.getAsLong();
        var targets=List.copyOf(observers);
        return db.read(tx->new Batch(permissions?page(tx,left,until,true):new Page(left,List.of()),
                moderation?page(tx,right,until,false):new Page(right,List.of()))).thenCompose(batch->{
            var events=new ArrayList<>(batch.grants.events);
            events.addAll(batch.punishments.events);
            return db.dispatch(targets,events).thenRun(()->{
                synchronized (this) {
                    if (grants==left) grants=batch.grants.cursor;
                    if (punishments==right) punishments=batch.punishments.cursor;
                }
            });
        }).whenComplete((ok,failure)->{synchronized (this) {polling=false;}});
    }
}
