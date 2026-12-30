package dev.rive.storage;

import dev.rive.api.RiveAPI.Change;
import dev.rive.common.Settings;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;
import org.junit.jupiter.api.*;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.jupiter.api.Assertions.*;

@Timeout(20)
class DatabaseQueueTest {
    private final Database db=new Database(new Settings("hub","jdbc:sqlite::memory:","","",4),Logger.getAnonymousLogger());
    private final CountDownLatch release=new CountDownLatch(1);
    private final AtomicInteger writes=new AtomicInteger();
    private CompletableFuture<Void> blocker;

    @BeforeEach void occupyOnlyWorker() throws Exception {
        db.open().get(5,SECONDS);
        var started=new CountDownLatch(1);
        blocker=db.read(tx->{
            started.countDown();
            try {
                if (!release.await(10,SECONDS)) throw new AssertionError("worker was never released");
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new CancellationException("worker interrupted");
            }
            return null;
        });
        assertTrue(started.await(5,SECONDS));
    }

    @AfterEach void close() {
        release.countDown();
        db.close();
    }

    private static void assertRejected(CompletableFuture<?> work) {
        assertTrue(work.isCompletedExceptionally());
        assertInstanceOf(RejectedExecutionException.class,assertThrows(CompletionException.class,work::join).getCause());
    }

    @Test void saturationRejectsImmediatelyAndDrainsWithoutRunningOnTheCaller() throws Exception {
        var initial=db.queueStats();
        assertEquals(1,initial.workers());
        assertEquals(1,initial.active());
        assertEquals(0,initial.queued());
        assertEquals(1024,initial.capacity());
        var tasks=new ArrayList<CompletableFuture<Integer>>();
        var order=new AtomicInteger();
        for (int i=0;i<initial.capacity();i++) tasks.add(db.read(tx->{
            assertTrue(Thread.currentThread().getName().startsWith("rive-sql-"));
            assertEquals(1,tx.first("SELECT 1",r->r.getInt(1)).orElseThrow());
            return order.getAndIncrement();
        }));
        assertEquals(initial.capacity(),db.queueStats().queued());
        assertRejected(db.write(tx->writes.incrementAndGet()));
        assertRejected(db.preview(tx->writes.incrementAndGet()));
        assertRejected(db.read(tx->writes.incrementAndGet()));
        assertEquals(3,db.queueStats().rejected());
        release.countDown();
        blocker.get(5,SECONDS);
        for (int i=0;i<tasks.size();i++) assertEquals(i,tasks.get(i).get(5,SECONDS));
        assertEquals(0,writes.get());
        assertEquals(1,db.write(tx->writes.incrementAndGet()).get(5,SECONDS));
        var drained=db.queueStats();
        assertEquals(0,drained.queued());
        assertTrue(drained.completed()>=tasks.size()+1);
        assertEquals(3,drained.rejected());
    }

    @Test void forcedShutdownCompletesDiscardedWritesAndObserverDeliveries() throws Exception {
        var waiting=db.write(tx->writes.incrementAndGet());
        var notification=db.dispatch(List.of(event->writes.incrementAndGet()),
                List.of(new Change(UUID.randomUUID(),"profile.load","subject",1,"hub")));
        assertEquals(2,db.queueStats().queued());
        // Interrupt the closer's graceful wait without sleeping through the production timeout.
        var stopped=new FutureTask<>(()->{
            Thread.currentThread().interrupt();
            db.close();
            return Thread.currentThread().isInterrupted();
        });
        Thread.ofPlatform().daemon().start(stopped);
        assertTrue(stopped.get(5,SECONDS));
        assertRejected(waiting);
        assertRejected(notification);
        assertRejected(db.read(tx->writes.incrementAndGet()));
        assertEquals(0,writes.get());
        assertEquals(0,db.queueStats().queued());
    }
}
