package dev.rive.storage;

import dev.rive.common.*;
import dev.rive.storage.RemoteRequests.Action;
import java.nio.file.Path;
import java.time.*;
import java.util.*;
import java.util.concurrent.CompletionException;
import java.util.logging.Logger;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class RemoteRequestsTest {
    @TempDir Path dir;
    private final UUID user=UUID.randomUUID(), session=UUID.randomUUID();
    private final Actor actor=new Actor(user.toString(),"Staff");
    private final Clock now=Clock.fixed(Instant.ofEpochMilli(100000),ZoneOffset.UTC);
    private final Set<Action> enabled=Set.of(Action.TPS);
    private Database source,target;
    private Access access;
    private RemoteRequests issuer,receiver;
    private Database open(String id) {
        var db=new Database(new Settings(id,"jdbc:sqlite:"+dir.resolve("network.db"),"","",2),Logger.getAnonymousLogger());
        db.open().join();
        new NetworkPresence(db,now,30).heartbeat(50,20,Set.of()).join();
        return db;
    }
    private void allow(String server,String permission,boolean allowed) {
        access.set(Actor.CONSOLE,"user",actor.id(),permission,allowed,Map.of("server",server),Long.MAX_VALUE).join();
    }
    @BeforeEach void setup() {
        source=open("lobby");
        target=open("game");
        access=new Access(source,List.of());
        access.seed(Map.of("default",0),List.of()).join();
        new Profiles(source,true).join(user,actor.name(),session,now.millis()).join();
        for (var server:List.of("lobby","game")) {
            allow(server,"rivecore.command.remote",true);
            allow(server,"rivecore.network.remote.tps",true);
            allow(server,"test."+server,true);
        }
        issuer=new RemoteRequests(source,now,Map.of("tps","test.lobby"));
        receiver=new RemoteRequests(target,now,Map.of("tps","test.game"));
    }
    @AfterEach void close() {target.close();source.close();}
    private static void refused(String key,Runnable action) {
        assertEquals(key,assertThrows(CompletionException.class,action::run).getCause().getMessage());
    }
    @Test void oneUseBoundToBothPeersAndRecordedWithoutResultText() {
        var row=issuer.issue(actor,session,"game",Action.TPS).join();
        refused("limit",()->issuer.issue(actor,session,"game",Action.TPS).join());
        refused("conflict",()->receiver.claim("other",row.id(),enabled).join());
        refused("conflict",()->issuer.claim("lobby",row.id(),enabled).join());
        refused("denied",()->receiver.claim("lobby",row.id(),Set.of()).join());
        assertEquals(row,receiver.claim("lobby",row.id(),enabled).join());
        refused("conflict",()->receiver.claim("lobby",row.id(),enabled).join());
        assertTrue(issuer.result(row).join().isEmpty());
        refused("conflict",()->issuer.finish(row,"wrong",true).join());
        receiver.finish(row,"sample metrics",true).join();
        refused("conflict",()->receiver.finish(row,"duplicate",true).join());
        assertEquals("sample metrics",issuer.result(row).join().orElseThrow());
        var audit=source.read(tx->tx.rows("SELECT action_name,old_value,new_value,reason FROM audit_logs WHERE subject_id=?",
                r->r.getString(1)+r.getString(2)+r.getString(3)+r.getString(4),row.id())).join();
        assertEquals(3,audit.size());
        assertFalse(audit.stream().anyMatch(s->s.contains("sample metrics")));
    }
    @Test void authorityIsCheckedAgainAfterIssueAtBothEnds() {
        refused("denied",()->issuer.issue(actor,session,"game",Action.CLEARCHAT).join());
        refused("denied",()->issuer.issue(actor,UUID.randomUUID(),"game",Action.TPS).join());
        assertThrows(IllegalArgumentException.class,()->issuer.issue(Actor.CONSOLE,session,"game",Action.TPS));
        assertThrows(IllegalArgumentException.class,()->Action.parse("tps additional"));
        var row=issuer.issue(actor,session,"game",Action.TPS).join();
        for (var server:List.of("lobby","game")) for (var node:List.of("test."+server,"rivecore.command.remote",Action.TPS.permission())) {
            allow(server,node,false);
            refused("denied",()->receiver.claim("lobby",row.id(),enabled).join());
            allow(server,node,true);
        }
        new Profiles(source,true).join(user,actor.name(),UUID.randomUUID(),now.millis()+1).join();
        refused("denied",()->receiver.claim("lobby",row.id(),enabled).join());
    }
    @Test void expiredAndOfflineRequestsAreRefused() {
        refused("server-unavailable",()->issuer.issue(actor,session,"absent",Action.TPS).join());
        var row=issuer.issue(actor,session,"game",Action.TPS).join();
        var expired=new RemoteRequests(target,Clock.offset(now,Duration.ofMillis(RemoteRequests.LIFETIME)),Map.of());
        refused("conflict",()->expired.claim("lobby",row.id(),enabled).join());
    }
}
