package dev.rive.paper;

import dev.rive.storage.KitClaims;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;

/** SQL owns claim ordering. The two inventory checks and the sole inventory mutation run on the game thread. */
final class KitDeliveries {
    private final KitClaims claims;
    private final Executor main;
    private final Map<UUID,Job> pending=new ConcurrentHashMap<>();
    private boolean stopping;
    KitDeliveries(KitClaims claims,Executor main) {this.claims=claims;this.main=main;}

    static final class UncertainInventory extends IllegalStateException {
        UncertainInventory(Throwable error) {super(error);}
    }
    static <T> T[] plan(T[] slots,T[] items,Predicate<T> vacant) {
        T[] result=slots.clone();
        int index=0;
        for (T item:items) {
            if (vacant.test(item)) throw new IllegalArgumentException("invalid");
            while (index<result.length && !vacant.test(result[index])) index++;
            if (index==result.length) throw new IllegalArgumentException("kit-full");
            result[index++]=item;
        }
        return result;
    }

    private final class Job {
        private final CompletableFuture<Void> cancelled=new CompletableFuture<>();
        private CompletableFuture<Void> finished;

        <T> CompletableFuture<T> game(Supplier<T> callback) {
            var result=new CompletableFuture<T>();
            cancelled.thenRun(()->result.cancel(false));
            if (!result.isDone()) main.execute(()->{
                if (result.isDone()) return;
                try {result.complete(callback.get());}
                catch (RuntimeException ex) {result.completeExceptionally(ex);}
            });
            return result;
        }
        CompletableFuture<Void> deliver(KitClaims.Claim claim,Runnable delivery) {
            CompletableFuture<Void> step;
            try {
                step=game(()->{
                    if (!claims.valid(claim)) throw new IllegalArgumentException("conflict");
                    delivery.run();
                    return null;
                });
            } catch (RuntimeException ex) {step=CompletableFuture.failedFuture(ex);}
            return step.handle((unused,error)->{
                boolean keep=error==null || error instanceof UncertainInventory;
                return claims.settle(claim,keep).<Void>thenApply(settled->{
                    if (error!=null) throw new CompletionException(error);
                    if (!settled) throw new IllegalStateException("Kit claim no longer owned");
                    return null;
                });
            }).thenCompose(Function.identity());
        }
    }
    CompletableFuture<Void> claim(UUID player,String key,Function<byte[],Runnable> prepare) {
        var job=new Job();
        if (stopping || pending.putIfAbsent(player,job)!=null) throw new IllegalArgumentException("limit");
        job.finished=claims.load(player,key).thenCompose(kit->{
            byte[] bytes=KitClaims.bytes(kit.contents());
            return job.game(()->prepare.apply(bytes)).thenCompose(delivery->
                    claims.reserve(player,kit).thenCompose(claim->job.deliver(claim,delivery)));
        }).whenComplete((unused,error)->pending.remove(player,job));
        return job.finished;
    }
    void quit(UUID id) {
        var job=pending.get(id);
        if (job!=null) job.cancelled.complete(null);
    }
    CompletableFuture<Void> stop() {
        stopping=true;
        var jobs=List.copyOf(pending.values());
        jobs.forEach(job->job.cancelled.complete(null));
        return CompletableFuture.allOf(jobs.stream().map(job->job.finished.handle((result,error)->null))
                .toArray(CompletableFuture[]::new));
    }
}
