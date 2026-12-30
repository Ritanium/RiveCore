package dev.rive.paper;

import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PreferenceQueueTest {
    private final PreferenceQueue queue=new PreferenceQueue();
    private final UUID player=UUID.randomUUID();

    @Test void loadingSavingAndRejoiningAreOrderedPerAccountOnly() {
        var load=new CompletableFuture<Void>();
        var save=new CompletableFuture<Void>();
        var events=new ArrayList<String>();
        queue.load(player,()->load);
        queue.save(player,()->{events.add("saved");return save;});
        var reconnect=queue.load(player,()->{
            events.add("rejoined");
            return CompletableFuture.completedFuture(null);
        });
        queue.save(UUID.randomUUID(),()->{
            events.add("other");
            return CompletableFuture.completedFuture(null);
        }).join();
        assertEquals(List.of("other"),events);
        load.complete(null);
        assertEquals(List.of("other","saved"),events);
        assertFalse(reconnect.isDone());
        save.complete(null);
        reconnect.join();
        assertEquals(List.of("other","saved","rejoined"),events);
    }

    @Test void failedWriteReachesItsCallerAndNextOperationStillRuns() {
        var transaction=new CompletableFuture<Void>();
        var first=queue.save(player,()->transaction);
        var next=queue.save(player,()->CompletableFuture.completedFuture(null));
        var error=new IllegalStateException("rollback");
        transaction.completeExceptionally(error);
        assertSame(error,assertThrows(CompletionException.class,first::join).getCause());
        assertTrue(next.isDone());
        assertDoesNotThrow(next::join);
        assertThrows(CompletionException.class,()->queue.save(player,()->{throw error;}).join());
        queue.load(player,()->CompletableFuture.completedFuture(null)).join();
    }

    @Test void fullQueueKeepsOneLoginSlotAndShutdownWaitsForAcceptedWork() {
        var busy=new CompletableFuture<Void>();
        queue.save(player,()->busy);
        var writes=new ArrayList<Integer>();
        for (int index=1;index<PreferenceQueue.LIMIT;index++) {
            int value=index;
            queue.save(player,()->{
                writes.add(value);
                return CompletableFuture.completedFuture(null);
            });
        }
        var overflow=queue.save(player,()->fail("over capacity"));
        assertEquals("limit",assertThrows(CompletionException.class,overflow::join).getCause().getMessage());
        var finalLoad=new CompletableFuture<Void>();
        var reconnect=queue.load(player,()->finalLoad);
        assertFalse(reconnect.isDone());
        var stopped=queue.stop();
        assertFalse(stopped.isDone());
        var late=queue.save(UUID.randomUUID(),()->fail("stopping"));
        assertEquals("unavailable",assertThrows(CompletionException.class,late::join).getCause().getMessage());
        busy.complete(null);
        assertEquals(java.util.stream.IntStream.range(1,PreferenceQueue.LIMIT).boxed().toList(),writes);
        assertFalse(stopped.isDone());
        finalLoad.complete(null);
        stopped.join();
    }
}
