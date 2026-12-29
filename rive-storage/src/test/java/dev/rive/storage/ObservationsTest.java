package dev.rive.storage;

import dev.rive.api.RiveAPI.Change;
import dev.rive.common.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Logger;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;

class ObservationsTest {
    private final UUID id=UUID.randomUUID();
    private Database db;
    @BeforeEach void open() {
        db=new Database(new Settings("hub","jdbc:sqlite::memory:","","",1),Logger.getAnonymousLogger());
        db.open().join();
    }
    @AfterEach void close() {db.close();}

    @Test void localObservationsDoNotLeakIntoTheWriteJournal() throws Exception {
        var profiles=new Profiles(db);
        var changes=new LinkedBlockingQueue<Change>();
        var journal=new LinkedBlockingQueue<Change>();
        var feed=profiles.observations();
        var session=UUID.randomUUID();
        try(var internal=db.subscribe(journal::add);
            var consumer=profiles.subscribe(event->{if(Thread.currentThread().getName().startsWith("rive-sql-")) changes.add(event);})) {
            profiles.join(id,"Test",session,10).join();
            assertThrows(CompletionException.class,()->profiles.join(id,"Test",session,11).join());
            feed.visibility(id,true);
            feed.visibility(id,false);
            feed.servers(Set.of("hub"));
            feed.servers(Set.of("hub"));
            feed.servers(Set.of());
            for (var action:List.of("profile.load","vanish.enable","vanish.disable","network.online","network.offline")) {
                var change=Objects.requireNonNull(changes.poll(3,TimeUnit.SECONDS));
                assertEquals(action,change.action());
                assertEquals(action.startsWith("network.")?"hub":id.toString(),change.subject());
            }
            assertTrue(journal.isEmpty());
            db.change(Actor.CONSOLE,id.toString(),"example","",tx->new Database.Delta<>(1,"","")).join();
            assertEquals(journal.remove(),changes.remove());
        }
        feed.visibility(id,true);
        db.read(tx->true).join();
        assertTrue(changes.isEmpty());
    }

    @Test void cursorDrainsTiedExpirationsAndExcludesUnrelatedOrRevokedRows() throws Exception {
        var time=new AtomicLong(100);
        var feed=new Observations(db,time::get);
        var expected=new HashSet<UUID>();
        var changes=new CopyOnWriteArrayList<Change>();
        db.write(tx->{
            for (int i=0;i<260;i++) {
                var key=UUID.randomUUID();
                String scope=i==257?"elsewhere":i%2==0?"hub":"*";
                long end=i==259?99:200;
                tx.update("INSERT INTO rank_grants VALUES (?,?,?,?,?,?,?,?,?,?,?)",
                        key,id,"vip","console","test",1,1,end,scope,"",i==258?22:0);
                if(i<257) expected.add(key);
            }
            for (var kind:List.of("ban","warn","kick","mute","restrict")) {
                var key=UUID.randomUUID();
                tx.update("INSERT INTO punishments VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)",
                        key,id,kind,"console","test",100,200,kind.equals("mute")?"remote":"*",0,"","",kind.equals("restrict")?101:0,"");
                if (kind.equals("ban")) expected.add(key);
            }
            return true;
        }).join();
        try (var observer=feed.subscribe(changes::add)) {
            time.set(200);
            feed.poll(true,true).join();
            assertTrue(changes.isEmpty());
            time.set(201);
            feed.poll(true,true).join();
            assertEquals(129,changes.size());
            feed.poll(true,true).join();
            feed.poll(true,true).join();
            time.set(300);
            feed.poll(true,true).join();
            assertEquals(expected.size(),changes.size());
            assertEquals(1,changes.stream().filter(c->c.action().equals("punish.expire")).count());
            for(var event:changes) {
                assertTrue(expected.remove(event.correlation()));
                assertEquals(200,event.timestamp());
                assertEquals(id.toString(),event.subject());
            }
            assertTrue(expected.isEmpty());
        }
    }
}
