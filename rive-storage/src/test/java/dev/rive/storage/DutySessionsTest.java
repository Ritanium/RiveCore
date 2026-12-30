package dev.rive.storage;

import dev.rive.common.*;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CompletionException;
import java.util.logging.Logger;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class DutySessionsTest {
    @TempDir Path dir;
    private final UUID player=UUID.randomUUID();
    private final Actor actor=new Actor(player.toString(),"Helper");
    private final DutySessions.Origin origin=new DutySessions.Origin(UUID.randomUUID(),1.5,74,-9.2,180,0);
    private Database open(String server) {
        var db=new Database(new Settings(server,"jdbc:sqlite:"+dir.resolve("state.db"),"","",2),Logger.getAnonymousLogger());
        db.open().join();
        return db;
    }
    @Test void disconnectPreservesOriginAcrossRestartWithoutRegrantingStaff() {
        DutySessions.Session first;
        try (var db=open("hub")) {
            var duty=new DutySessions(db);
            first=duty.enter(actor,origin).join();
            assertThrows(CompletionException.class,()->duty.enter(actor,origin).join());
            assertTrue(duty.end(actor,first.id()).join());
            assertFalse(duty.end(actor,first.id()).join());
            assertThrows(CompletionException.class,()->duty.enter(actor,origin).join());
        }
        try (var db=open("game")) {
            var duty=new DutySessions(db);
            assertTrue(duty.pending(player).join().isEmpty());
            assertFalse(duty.returned(actor,first.id()).join());
        }
        try (var db=open("hub")) {
            var duty=new DutySessions(db);
            assertEquals(first,duty.pending(player).join().orElseThrow());
            assertFalse(duty.returned(new Actor(UUID.randomUUID().toString(),"Other"),first.id()).join());
            assertTrue(duty.returned(actor,first.id()).join());
            var next=duty.enter(actor,origin).join();
            assertFalse(duty.returned(actor,first.id()).join());
            assertFalse(duty.end(actor,first.id()).join());
            assertEquals(next,duty.pending(player).join().orElseThrow());
            assertTrue(duty.end(actor,next.id()).join());
        }
    }
    @Test void crashWithoutEndDoesNotBillOfflineTime() {
        try (var db=open("hub")) {new DutySessions(db).enter(actor,origin).join();}
        try (var db=open("hub")) {
            var duty=new DutySessions(db);
            var pending=duty.pending(player).join().orElseThrow();
            assertEquals(origin,pending.origin());
            assertTrue(duty.returned(actor,pending.id()).join());
            assertTrue(duty.pending(player).join().isEmpty());
            assertEquals(0L,db.read(tx->tx.first("SELECT ended-started FROM staff_sessions",r->r.getLong(1)).orElseThrow()).join());
        }
    }
    @Test void statisticsCountOnlyTheMatchingLiveIntervalAndClosedPositiveTime() {
        try (var db=open("hub")) {
            var duty=new DutySessions(db);
            var remote=UUID.randomUUID();
            var local=UUID.randomUUID();
            var stranger=UUID.randomUUID();
            assertEquals(new DutySessions.Statistics(0,0,0,0),duty.statistics(player,null).join());
            db.write(tx->{
                String session="INSERT INTO staff_sessions VALUES (?,?,?,?,?,?,?)";
                tx.update(session,UUID.randomUUID(),player,"hub",100,350,"",0);
                tx.update(session,UUID.randomUUID(),player,"other",400,600,"",1);
                tx.update(session,UUID.randomUUID(),player,"hub",850,750,"",0);
                tx.update(session,UUID.randomUUID(),player,"hub",875,0,"",1);
                tx.update(session,remote,player,"other",900,0,"",1);
                tx.update(session,local,player,"hub",1000,0,"",1);
                tx.update(session,UUID.randomUUID(),stranger,"hub",10,5000,"",0);
                for (var user:List.of(player,stranger)) {
                    tx.update("INSERT INTO reports(id,assignee,resolved) VALUES (?,?,?)",UUID.randomUUID(),user,100);
                    tx.update("INSERT INTO reports(id,assignee,resolved) VALUES (?,?,?)",UUID.randomUUID(),user,0);
                    tx.update("INSERT INTO punishments(id,issuer) VALUES (?,?)",UUID.randomUUID(),user);
                }
                return null;
            }).join();
            var closed=new DutySessions.Statistics(450,0,1,1);
            assertEquals(closed,duty.statistics(player,null).join());
            assertEquals(closed,duty.statistics(player,remote).join());
            assertEquals(closed,duty.statistics(player,UUID.randomUUID()).join());
            var active=duty.statistics(player,local).join();
            assertEquals(450,active.dutyMillis(950));
            assertEquals(700,active.dutyMillis(1250));
            assertEquals(0,duty.statistics(stranger,local).join().localStart());
            db.write(tx->tx.update("UPDATE staff_sessions SET ended=1250 WHERE id=?",local)).join();
            var ended=duty.statistics(player,local).join();
            assertEquals(0,ended.localStart());
            assertEquals(700,ended.dutyMillis(2500));
        }
    }

    @Test void rejectsBrokenCoordinates() {
        for (String key:List.of("1,2","1,2,3,4,5,6",origin.world()+",1,NaN,3,4,5",origin.world()+",99999999,1,2,0,0"))
            assertThrows(IllegalArgumentException.class,()->DutySessions.Origin.decode(key));
    }
}
