package dev.rive.paper;

import java.util.*;
import java.util.concurrent.*;
import java.util.function.Supplier;

/** Preserve command order across SQL workers. A reconnect must load after prior writes for that UUID. */
final class PreferenceQueue {
    static final int LIMIT=16;
    private static final class Account {
        CompletableFuture<Void> tail=CompletableFuture.completedFuture(null);
        int pending;
    }
    private final Map<UUID,Account> accounts=new HashMap<>();
    private boolean stopping;

    CompletableFuture<Void> save(UUID id,Supplier<CompletableFuture<Void>> operation) {
        return submit(id,operation,LIMIT);
    }

    CompletableFuture<Void> load(UUID id,Supplier<CompletableFuture<Void>> operation) {
        // A full burst of accepted saves must not prevent the next login from reading them.
        return submit(id,operation,LIMIT+1);
    }

    private synchronized CompletableFuture<Void> submit(UUID id,Supplier<CompletableFuture<Void>> operation,int capacity) {
        if (stopping) return CompletableFuture.failedFuture(new IllegalArgumentException("unavailable"));
        var account=accounts.computeIfAbsent(id,key->new Account());
        if (account.pending>=capacity) return CompletableFuture.failedFuture(new IllegalArgumentException("limit"));
        account.pending++;
        // Report failures to the original caller but let the next operation read the committed state.
        var next=account.tail.exceptionally(error->null).thenCompose(ignored->operation.get());
        account.tail=next;
        next.whenComplete((ok,error)->finished(id,account));
        return next;
    }

    private synchronized void finished(UUID id,Account account) {
        if (--account.pending==0) accounts.remove(id,account);
    }

    synchronized CompletableFuture<Void> stop() {
        stopping=true;
        return CompletableFuture.allOf(accounts.values().stream().map(account->account.tail)
                .toArray(CompletableFuture[]::new));
    }
}
