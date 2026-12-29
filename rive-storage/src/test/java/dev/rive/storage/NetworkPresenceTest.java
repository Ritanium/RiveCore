package dev.rive.storage;

import dev.rive.common.Settings;
import java.nio.file.Path;
import java.time.*;
import java.util.*;
import java.util.concurrent.CompletionException;
import java.util.logging.Logger;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class NetworkPresenceTest {
    @TempDir Path dir;
    private Database hub,game;
    private final UUID player=UUID.randomUUID(), first=UUID.randomUUID(), second=UUID.randomUUID();
    private Database open(String id) {
        var db=new Database(new Settings(id,"jdbc:sqlite:"+dir.resolve("network.db"),"","",2),Logger.getAnonymousLogger());
        db.open().join();
        return db;
    }
    private static NetworkPresence at(Database db,long now,int interval) {
        return new NetworkPresence(db,Clock.fixed(Instant.ofEpochMilli(now),ZoneOffset.UTC),interval);
    }
    @BeforeEach void start() {hub=open("hub");game=open("game");}
    @AfterEach void close() {game.close();hub.close();}

    @Test void newSessionSurvivesLateVisibilityLogoutAndOldServerShutdown() {
        var lobby=at(hub,500,5);
        var survival=at(game,500,15);
        lobby.heartbeat(100,20,Set.of()).join();
        survival.heartbeat(100,20,Set.of()).join();
        var a=new Profiles(hub,true);
        var b=new Profiles(game,true);
        a.join(player,"Player",first,1000).join();
        b.join(player,"Player",second,1200).join();
        assertFalse(lobby.visibility(player,first,"Player",true).join());
        assertEquals(1,a.leave(player,first,1100).join());
        assertEquals(1200,b.find(player).join().orElseThrow().lastSeen());
        assertEquals(List.of(new NetworkPresence.Online(player,"Player","game")),lobby.online("pLaYeR",0).join());
        assertEquals(1,lobby.servers().join().stream().mapToInt(s->s.online()).sum());
        lobby.reset().join();
        assertTrue(survival.visibility(player,second,"Player",true).join());
        assertTrue(lobby.online("",0).join().isEmpty());
        assertEquals(0,lobby.servers().join().getFirst().online());
        assertTrue(survival.visibility(player,second,"Player",false).join());
        assertEquals(1,lobby.online("",0).join().size());
        assertThrows(CompletionException.class,()->a.join(player,"Earlier",UUID.randomUUID(),1199).join());
        assertEquals("Player",b.find(player).join().orElseThrow().name());
        b.leave(player,second,1300).join();
        assertTrue(lobby.online("",0).join().isEmpty());
    }

    @Test void hostExpiresAtItsOwnDeadlineAndFailedLogoutIsPruned() {
        var lobby=at(hub,1000,5);
        var survival=at(game,1000,30);
        lobby.heartbeat(100,20,Set.of()).join();
        survival.heartbeat(50,19,Set.of()).join();
        new Profiles(hub,true).join(player,"Player",first,1001).join();
        assertEquals(2,at(game,15999,30).servers().join().size());
        var after=at(game,16000,30);
        assertEquals("game",after.servers().join().getFirst().id());
        assertEquals(1,after.servers().join().size());
        assertTrue(after.online("",0).join().isEmpty());
        at(hub,16001,5).heartbeat(100,20,Set.of(player)).join();
        assertEquals(1,after.online("",0).join().size());
        at(hub,16002,5).heartbeat(100,20,Set.of()).join();
        assertTrue(after.online("",0).join().isEmpty());
    }
}
