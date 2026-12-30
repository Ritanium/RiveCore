package dev.rive.storage;

import dev.rive.common.*;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Logger;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class ProfileRetentionTest {
    private static final long DAY=86_400_000L;
    private final AtomicLong clock=new AtomicLong(5*DAY);
    private Database db;
    @BeforeEach void setup(@TempDir Path dir) {
        db=new Database(new Settings("hub","jdbc:sqlite:"+dir.resolve("history.db"),"","",1),Logger.getAnonymousLogger());
        db.open().join();
    }
    @AfterEach void close() {db.close();}
    private Profiles profiles(int names,int sessions) {
        return new Profiles(db,true,new ProfileRetention(names,sessions),clock::get);
    }
    private int count(String table) {
        return db.read(tx->tx.first("SELECT COUNT(*) FROM "+table,r->r.getInt(1)).orElseThrow()).join();
    }

    @Test void defaultsDoNotQueueMaintenanceAndEachWindowIsIndependent() {
        var keep=new Profiles(db);
        var player=UUID.randomUUID();
        var session=UUID.randomUUID();
        keep.join(player,"First",session,1).join();
        keep.leave(player,session,2).join();
        keep.join(player,"Second",UUID.randomUUID(),3).join();
        var profile=keep.find(player).join();
        assertFalse(ProfileRetention.KEEP_ALL.enabled());
        assertEquals(0,keep.purgeExpiredHistory().join());
        assertEquals(2,keep.names(player).join().size());
        assertEquals(1,keep.completedSessions(player).join().size());
        var sessionsOnly=profiles(0,1);
        assertEquals(2,sessionsOnly.names(player).join().size());
        assertTrue(sessionsOnly.completedSessions(player).join().isEmpty());
        assertEquals(1,sessionsOnly.purgeExpiredHistory().join());
        assertEquals(2,profiles(1,0).purgeExpiredHistory().join());
        assertEquals(0,count("username_history"));
        assertEquals(1,count("player_sessions"));
        assertEquals(profile,keep.lookup("second").join());
        assertThrows(IllegalArgumentException.class,()->new ProfileRetention(-1,0));
        assertThrows(IllegalArgumentException.class,()->new ProfileRetention(0,36_501));
    }

    @Test void strictCutoffsApplyBeforePurgeAndOnCachedRowsWithoutBreakingLogout() {
        var profiles=profiles(2,1);
        var old=UUID.randomUUID();
        var fresh=UUID.randomUUID();
        var active=UUID.randomUUID();
        var first=UUID.randomUUID();
        var second=UUID.randomUUID();
        var open=UUID.randomUUID();
        profiles.join(old,"Old",first,3*DAY-1).join();
        profiles.leave(old,first,4*DAY-1).join();
        profiles.join(fresh,"Kept",second,3*DAY).join();
        profiles.leave(fresh,second,4*DAY).join();
        profiles.join(active,"Current",open,1).join();
        new AuditTrail(db).denied(Actor.CONSOLE,old,"profile").join();
        var previous=profiles.find(old).join().orElseThrow();
        assertTrue(profiles.names(old).join().isEmpty());
        assertTrue(profiles.completedSessions(old).join().isEmpty());
        var name=profiles.names(fresh).join().getFirst();
        var session=profiles.completedSessions(fresh).join().getFirst();
        assertTrue(profiles.retained(name));
        assertTrue(profiles.retained(session));
        assertEquals(3,profiles.purgeExpiredHistory().join());
        assertEquals(0,profiles.purgeExpiredHistory().join());
        assertEquals(1,count("username_history"));
        assertEquals(2,count("player_sessions"));
        assertEquals(1,count("presence"));
        assertEquals(1,count("audit_logs"));
        assertEquals(previous,profiles.find(old).join().orElseThrow());
        assertEquals(DAY,previous.playedMillis());
        clock.incrementAndGet();
        assertFalse(profiles.retained(name));
        assertFalse(profiles.retained(session));
        assertEquals(2,profiles.purgeExpiredHistory().join());
        assertEquals(1,profiles.leave(active,open,clock.get()).join());
        assertEquals(0,profiles.leave(active,open,clock.get()).join());
        assertEquals(0,count("presence"));
        assertEquals(5*DAY,profiles.lookup("current").join().orElseThrow().playedMillis());
        assertEquals(1,profiles.completedSessions(active).join().size());
    }

    @Test void tiedTimestampsCannotExpandABatchOrStrandRecords() {
        var profiles=profiles(1,1);
        db.write(tx->{
            for (int i=0;i<103;i++) {
                var player=UUID.randomUUID();
                tx.update("INSERT INTO players VALUES (?,?,?,?,?,?)",player,"Test","test",1,2,1);
                tx.update("INSERT INTO username_history VALUES (?,?,?)",player,"Test",1);
                tx.update("INSERT INTO player_sessions VALUES (?,?,?,?,?)",UUID.randomUUID(),player,"test",1,2);
            }
            return null;
        }).join();
        assertEquals(200,profiles.purgeExpiredHistory().join());
        assertEquals(3,count("username_history"));
        assertEquals(3,count("player_sessions"));
        assertEquals(6,profiles.purgeExpiredHistory().join());
        assertEquals(0,profiles.purgeExpiredHistory().join());
        assertEquals(103,count("players"));
    }
}
