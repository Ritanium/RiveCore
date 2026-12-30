package dev.rive.paper;

import dev.rive.common.Policy.Account;
import dev.rive.storage.Access;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.*;

/** Only the scheduler is invoked from SQL completion threads. Tickets and counters belong to the main thread. */
final class PermissionRefreshes {
    record RefreshStats(long batches,long accounts,int pending,long discarded) {}
    private final Map<UUID,Object> latest=new HashMap<>();
    private final Consumer<Runnable> schedule;
    private long batches,accounts,discarded;

    PermissionRefreshes(Consumer<Runnable> schedule) {this.schedule=schedule;}

    <P> void load(List<P> players,Function<P,UUID> playerId,
                  Function<List<UUID>,CompletableFuture<Map<UUID,Account>>> read,
                  BiConsumer<P,Account> apply) {
        for (int start=0;start<players.size();start+=Access.ACCOUNT_BATCH_SIZE) {
            var batch=List.copyOf(players.subList(start,Math.min(start+Access.ACCOUNT_BATCH_SIZE,players.size())));
            var ids=batch.stream().map(playerId).toList();
            var token=new Object();
            ids.forEach(id->latest.put(id,token));
            batches++;
            accounts+=ids.size();
            read.apply(ids).whenComplete((values,error)->{
                for (int i=0;i<batch.size();i++) {
                    var id=ids.get(i);
                    var player=batch.get(i);
                    schedule.accept(()->{
                        if (!latest.remove(id,token)) {discarded++;return;}
                        apply.accept(player,error==null?values.get(id):null);
                    });
                }
            });
        }
    }
    void cancel(UUID id) {latest.remove(id);}
    void clear() {latest.clear();}
    RefreshStats stats() {return new RefreshStats(batches,accounts,latest.size(),discarded);}
}
