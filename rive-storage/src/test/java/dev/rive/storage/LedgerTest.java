package dev.rive.storage;

import dev.rive.common.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.logging.Logger;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;

class LedgerTest {
    Database db;
    Ledger ledger;
    UUID a=UUID.randomUUID(), b=UUID.randomUUID();
    @BeforeEach void setup() {
        db=new Database(new Settings("test","jdbc:sqlite::memory:","","",4),Logger.getAnonymousLogger());
        db.open().join();
        ledger=new Ledger(db,Map.of("coins",new Ledger.Currency(10000,10000)));
    }
    @AfterEach void stop() { db.close(); }
    @Test void exact() {
        assertEquals("0.10",Ledger.format(Ledger.parse("0.10")));
        for (String s:List.of("-1","NaN","2.001","1e6","-0.0"))
            assertThrows(IllegalArgumentException.class,()->Ledger.parse(s));
        assertThrows(IllegalArgumentException.class,()->ledger.pay(UUID.randomUUID(),a,b,0,"coins"));
    }
    @Test void concurrentAndRetry() {
        var requests=new ArrayList<CompletableFuture<?>>();
        for (int i=0;i<100;i++) {
            UUID id=UUID.randomUUID();
            for(int retry=0;retry<2;retry++) requests.add(ledger.pay(id,a,b,100,"coins"));
        }
        CompletableFuture.allOf(requests.toArray(CompletableFuture[]::new)).join();
        assertEquals(0L,ledger.balance(a,"coins").join());
        assertEquals(20000L,ledger.balance(b,"coins").join());
        assertThrows(CompletionException.class,()->ledger.pay(UUID.randomUUID(),a,b,1,"coins").join());
        assertEquals(100,db.read(tx->tx.first("SELECT COUNT(*) FROM transactions",r->r.getInt(1))).join().orElseThrow());
    }
    @Test void rollbackOverflow() {
        ledger.adjust(Actor.CONSOLE,b,"set",Long.MAX_VALUE,"coins").join();
        assertThrows(CompletionException.class,()->ledger.pay(UUID.randomUUID(),a,b,1,"coins").join());
        assertEquals(10000L,ledger.balance(a,"coins").join());
        assertEquals(Long.MAX_VALUE,ledger.balance(b,"coins").join());
    }
}
