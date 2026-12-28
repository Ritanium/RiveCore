package dev.rive.paper;

import dev.rive.common.Settings;
import dev.rive.storage.*;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.*;
import java.util.logging.Logger;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;

@Timeout(12)
class KitDeliveriesTest {
    private final UUID player=UUID.randomUUID();
    private final BlockingQueue<Runnable> main=new LinkedBlockingQueue<>();
    private final String encoded=Base64.getEncoder().encodeToString(new byte[]{1,0,0,0,1,0,0,0,1,42});
    private Database db;
    private KitClaims claims;
    private KitDeliveries deliveries;
    private String[] inventory={"existing",null};
    private boolean allowed=true;
    @BeforeEach void open() {
        db=new Database(new Settings("local","jdbc:sqlite::memory:","","",1),Logger.getAnonymousLogger());
        db.open().join();
        db.write(tx->tx.update("INSERT INTO kits VALUES (?,?,?)","daily",encoded,60000)).join();
        claims=new KitClaims(db,Clock.systemUTC());
        deliveries=new KitDeliveries(claims,main::add);
    }
    @AfterEach void close() {
        if (deliveries!=null) deliveries.stop().join();
        db.close();
    }
    private void tick() throws Exception {
        var task=main.poll(3,TimeUnit.SECONDS);
        assertNotNull(task);
        task.run();
    }
    private String[] check() {
        if (!allowed) throw new IllegalArgumentException("denied");
        return KitDeliveries.plan(inventory,new String[]{"stone"},Objects::isNull);
    }
    private CompletableFuture<Void> request() {
        return deliveries.claim(player,"daily",bytes->{
            assertEquals(42,bytes[9]);
            check();
            return ()->inventory=check();
        });
    }
    private int count() {
        return db.read(tx->tx.first("SELECT COUNT(*) FROM kit_cooldowns",rs->rs.getInt(1)).orElseThrow()).join();
    }
    @Test void fullBeforeOrAfterReservationDoesNotChargeAndCanRetry() throws Exception {
        inventory[1]="occupied";
        var full=request();
        tick();
        assertThrows(CompletionException.class,full::join);
        assertEquals(0,count());
        inventory[1]=null;
        var changed=request();
        tick();
        inventory[1]="later";
        tick();
        assertThrows(CompletionException.class,changed::join);
        assertEquals(0,count());
        assertArrayEquals(new String[]{"existing","later"},inventory);
        inventory[1]=null;
        var retry=request();
        tick();
        tick();
        retry.join();
        assertArrayEquals(new String[]{"existing","stone"},inventory);
        assertEquals(1,count());
        assertThrows(CompletionException.class,()->request().join());
    }
    @Test void rejectedPayloadsNeverReserve() throws Exception {
        var malformed=deliveries.claim(player,"daily",bytes->{throw new IllegalArgumentException("invalid");});
        tick();
        assertThrows(CompletionException.class,malformed::join);
        db.write(tx->tx.update("UPDATE kits SET contents='AX////8='")).join();
        assertThrows(CompletionException.class,()->request().join());
        assertEquals(0,count());
        assertTrue(main.isEmpty());
    }
    @Test void disconnectAndShutdownCancelQueuedWorkWithoutItemOrCooldown() throws Exception {
        var pending=request();
        assertThrows(IllegalArgumentException.class,this::request);
        tick();
        var stale=main.poll(3,TimeUnit.SECONDS);
        assertNotNull(stale);
        assertEquals(1,count());
        deliveries.quit(player);
        assertThrows(CompletionException.class,pending::join);
        stale.run();
        assertEquals(0,count());
        var retry=request();
        tick();
        deliveries.stop().join();
        assertTrue(retry.isCompletedExceptionally());
        main.forEach(Runnable::run);
        assertEquals(0,count());
        assertNull(inventory[1]);
    }
    @Test void revocationAndReplacedKitAreRejected() throws Exception {
        var pending=request();
        tick();
        allowed=false;
        tick();
        assertThrows(CompletionException.class,pending::join);
        assertEquals(0,count());
        allowed=true;
        var replaced=request();
        db.write(tx->tx.update("UPDATE kits SET cooldown=1")).join();
        tick();
        assertThrows(CompletionException.class,replaced::join);
        assertEquals(0,count());
    }
    @Test void competingClaimsAndOldCallbacksCannotUndoSuccess() {
        var kit=claims.load(player,"daily").join();
        var a=claims.reserve(player,kit);
        var b=claims.reserve(player,kit);
        var first=a.join();
        assertThrows(CompletionException.class,b::join);
        assertThrows(CompletionException.class,()->db.write(tx->{KitClaims.delete(tx,"daily");return true;}).join());
        assertTrue(claims.settle(first,false).join());
        var second=claims.reserve(player,kit).join();
        assertFalse(claims.settle(first,false).join());
        assertTrue(claims.settle(second,true).join());
        assertFalse(claims.settle(second,false).join());
        assertEquals(1,count());
    }
}
