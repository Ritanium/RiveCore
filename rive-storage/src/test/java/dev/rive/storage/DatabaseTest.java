package dev.rive.storage;

import dev.rive.common.*;
import java.util.*;
import java.nio.file.Path;
import java.util.concurrent.CompletionException;
import java.util.logging.Logger;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class DatabaseTest {
    @TempDir Path dir;
    Database db;
    @BeforeEach void setup() {
        db = new Database(new Settings("test","jdbc:sqlite:" + dir.resolve("test.db"),"","",2),Logger.getAnonymousLogger());
        db.open().join();
    }
    @AfterEach void close() { db.close(); }
    @Test void sessionsAreIdempotentAndSurviveRestart() {
        var p = new Profiles(db);
        var id = UUID.randomUUID();
        var session = UUID.randomUUID();
        p.join(id,"Ada",session,20).join();
        p.leave(id,session,30).join();
        assertEquals(0,p.leave(id,session,40).join());
        p.join(id,"NewAda",UUID.randomUUID(),50).join();
        close();
        setup();
        var after = new Profiles(db).lookup("newADA").join().orElseThrow();
        assertEquals(20,after.firstJoin());
        assertEquals(10,after.playedMillis());
        assertEquals(2,db.read(tx -> tx.first("SELECT COUNT(*) FROM username_history",r -> r.getInt(1))).join().orElseThrow());
    }
    @Test void rollbackDoesNotEmitEvent() {
        var events = new ArrayList<Object>();
        db.subscribe(events::add);
        assertThrows(CompletionException.class, () -> db.change(Actor.CONSOLE,"test","change","",tx -> {
            tx.update("UPDATE rive_lock SET revision=5");
            throw new IllegalArgumentException("bad");
        }).join());
        assertEquals(0,db.read(tx -> tx.first("SELECT revision FROM rive_lock",r -> r.getInt(1))).join().orElseThrow());
        assertTrue(events.isEmpty());
    }
    @Test void rejectBadConfiguration() {
        assertThrows(IllegalArgumentException.class, () -> new Settings("X","jdbc:sqlite:x","","",2));
        assertThrows(IllegalArgumentException.class, () -> new Settings("x","jdbc:wrong:x","","",2));
        assertThrows(IllegalArgumentException.class, () -> new Settings("x","jdbc:sqlite:x","","",0));
    }
}
