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
    @Test void previewRollsBackDataAndWriteGuardOnSuccessAndFailure() {
        String insert = "INSERT INTO imports VALUES (?, ?, ?)";
        var count = (Database.Work<Integer>) tx ->
                tx.first("SELECT COUNT(*) FROM imports", r -> r.getInt(1)).orElseThrow();
        int staged = db.preview(tx -> {
            tx.update(insert, "batch", 1L, "console");
            return count.run(tx);
        }).join();
        assertEquals(1, staged);
        assertEquals(0, db.read(count).join());
        assertThrows(CompletionException.class, () -> db.preview(tx -> {
            tx.update(insert, "batch", 1L, "console");
            throw new IllegalArgumentException("invalid");
        }).join());
        assertEquals(0, db.read(count).join());
        assertEquals(0L, db.read(tx -> tx.first("SELECT revision FROM rive_lock WHERE id=1",
                r -> r.getLong(1)).orElseThrow()).join());
        assertEquals(1, db.write(tx -> tx.update(insert, "batch", 1L, "console")).join());
        assertEquals(1, db.read(count).join());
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
    @Test void permissionsAndGrants() {
        var a = new Access(db,List.of());
        var id = UUID.randomUUID();
        var actor = new Actor(id.toString(),"Sam");
        a.seed(Map.of("default",0,"mod",5,"owner",10),List.of()).join();
        a.edit(Actor.CONSOLE,"inherit","mod","default").join();
        assertThrows(CompletionException.class, () -> a.edit(Actor.CONSOLE,"inherit","default","mod").join());
        a.set(Actor.CONSOLE,"rank","mod","test.*",true,Map.of(),Long.MAX_VALUE).join();
        var grant = a.issue(Actor.CONSOLE,id,"mod",1,Long.MAX_VALUE,"*","test").join();
        assertTrue(a.check(id,"test.node",Map.of()).toCompletableFuture().join().allowed());
        assertThrows(CompletionException.class,() -> a.issue(actor,UUID.randomUUID(),"owner",1,Long.MAX_VALUE,"*","test").join());
        assertThrows(CompletionException.class,() -> a.set(actor,"user",id.toString(),"*",true,Map.of(),Long.MAX_VALUE).join());
        a.revoke(Actor.CONSOLE,id,grant,"test").join();
        assertFalse(a.check(id,"test.node",Map.of()).toCompletableFuture().join().allowed());
    }
    @Test void moderation() {
        var a = new Access(db,List.of());
        var id = UUID.randomUUID();
        var staff = UUID.randomUUID();
        var issuer = new Actor(staff.toString(),"Sam");
        a.seed(Map.of("default",0,"mod",5,"owner",10),List.of()).join();
        a.set(Actor.CONSOLE,"rank","mod","rivecore.punishment.*",true,Map.of(),Long.MAX_VALUE).join();
        a.issue(Actor.CONSOLE,staff,"mod",1,Long.MAX_VALUE,"*","test").join();
        var service = new Moderation(db,a);
        long end=System.currentTimeMillis()+60000;
        var result=service.issue(issuer,id,"ban",end,"test",false,"spam").join();
        assertTrue(result.active(end-1,"test"));
        assertFalse(result.active(end,"test"));
        assertFalse(result.active(end-1,"other"));
        assertEquals(1,service.active(id,"").join().size());
        service.revoke(issuer,id,"ban","appeal").join();
        assertTrue(service.active(id,"").join().isEmpty());
        a.issue(Actor.CONSOLE,id,"owner",1,Long.MAX_VALUE,"*","test").join();
        assertThrows(CompletionException.class,()->service.issue(issuer,id,"ban",end,"test",false,"bad").join());
        assertEquals(1,service.history(id).join().size());
    }
    @Test void ticketsAreExclusive() {
        var tickets=new Tickets(db,5000);
        var reporter=new Actor(UUID.randomUUID().toString(),"Alex");
        var staff=new Actor(UUID.randomUUID().toString(),"Sam");
        var id=tickets.submit(reporter,"","help","hi",1,"").join();
        assertThrows(CompletionException.class,()->tickets.submit(reporter,"","help","hi",1,"").join());
        tickets.process(staff,id,false,"").join();
        assertThrows(CompletionException.class,()->tickets.process(reporter,id,true,"").join());
        tickets.process(staff,id,true,"fixed").join();
        assertEquals(0,tickets.open(0).join().size());
        assertEquals(1,tickets.history(reporter).join().size());
    }
    @Test void rejectBadConfiguration() {
        assertThrows(IllegalArgumentException.class, () -> new Settings("X","jdbc:sqlite:x","","",2));
        assertThrows(IllegalArgumentException.class, () -> new Settings("x","jdbc:wrong:x","","",2));
        assertThrows(IllegalArgumentException.class, () -> new Settings("x","jdbc:sqlite:x","","",0));
    }
}
