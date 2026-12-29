package dev.rive.storage;

import dev.rive.common.Actor;
import dev.rive.common.Settings;
import java.util.*;
import java.util.concurrent.CompletionException;
import java.util.logging.Logger;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;

class CaseManagementTest {
    private final UUID player = UUID.randomUUID(), staff = UUID.randomUUID(), protectedId = UUID.randomUUID();
    private final Actor reviewer = new Actor(staff.toString(),"Moderator");
    private Database db;
    private Access access;
    private Moderation service;

    @BeforeEach void open() {
        db = new Database(new Settings("hub","jdbc:sqlite::memory:","","",1),Logger.getAnonymousLogger());
        db.open().join();
        access = new Access(db,List.of(protectedId.toString()));
        access.seed(Map.of("default",0,"mod",5,"owner",10),List.of()).join();
        access.issue(Actor.CONSOLE,staff,"mod",0,Long.MAX_VALUE,"hub","staff").join();
        allow("*",true);
        service = new Moderation(db,access);
    }
    @AfterEach void close() { db.close(); }
    private void allow(String node,boolean enabled) {
        access.set(Actor.CONSOLE,"user",staff.toString(),"rivecore.punishment."+node,enabled,Map.of(),Long.MAX_VALUE).join();
    }

    @Test void editRevokeAndInvalidateOnlyOneCase() {
        var first = service.issue(reviewer,player,"mute",Long.MAX_VALUE,"hub",false,"first").join();
        var second = service.issue(reviewer,player,"mute",Long.MAX_VALUE,"hub",false,"second").join();
        var version = LiveChanges.after(db,0).join().revision();
        long now = System.currentTimeMillis();
        var edited = service.edit(reviewer,first,"10m","reviewed").join();
        assertEquals(first.id(),edited.id());
        assertEquals(first.created(),edited.created());
        assertEquals(first.issuer(),edited.issuer());
        assertTrue(edited.expires()>=now+600000 && edited.expires()<=System.currentTimeMillis()+600000);
        assertEquals("reviewed",edited.reason());
        var changes = LiveChanges.after(db,version).join();
        assertEquals(Set.of(player),changes.sanctions());
        assertThrows(CompletionException.class,() -> service.edit(reviewer,first,"keep","stale").join());
        assertThrows(CompletionException.class,() -> service.revokeCase(reviewer,first,"stale").join());
        var revoked = service.revokeCase(reviewer,edited,"appeal").join();
        assertEquals(reviewer.id(),revoked.revokedBy());
        assertEquals("appeal",revoked.revocation());
        assertEquals(Set.of(player),LiveChanges.after(db,changes.revision()).join().sanctions());
        assertThrows(CompletionException.class,() -> service.edit(reviewer,revoked,"1d","resurrect").join());
        assertThrows(CompletionException.class,() -> service.revokeCase(reviewer,revoked,"again").join());
        assertEquals(List.of(second),service.active(player,"").join());
        assertEquals(List.of(new Moderation.Statistics("mute",2,1,1)),service.statistics(staff).join());
    }

    @Test void deniedAfterAuthorityAndScopeChanges() {
        var item = service.issue(reviewer,player,"shadowmute",Long.MAX_VALUE,"hub",true,"silent").join();
        for (String node : List.of("edit","shadowmute","silent")) {
            allow(node,false);
            assertThrows(CompletionException.class,() -> service.edit(reviewer,item,"keep","attempt").join());
            allow(node,true);
        }
        for (String node : List.of("revoke","unmute","silent")) {
            allow(node,false);
            assertThrows(CompletionException.class,() -> service.revokeCase(reviewer,item,"attempt").join());
            allow(node,true);
        }
        for (String scope : List.of("*","other")) {
            var remote = service.issue(Actor.CONSOLE,player,"ban",Long.MAX_VALUE,scope,false,"remote").join();
            assertThrows(CompletionException.class,() -> service.edit(reviewer,remote,"keep","attempt").join());
            assertThrows(CompletionException.class,() -> service.revokeCase(reviewer,remote,"attempt").join());
        }
        for (UUID target : List.of(staff,protectedId)) {
            var denied = service.issue(Actor.CONSOLE,target,"warn",0,"hub",false,"warning").join();
            assertThrows(CompletionException.class,() -> service.revokeCase(reviewer,denied,"attempt").join());
        }
        access.issue(Actor.CONSOLE,player,"owner",0,Long.MAX_VALUE,"hub","promotion").join();
        assertThrows(CompletionException.class,() -> service.edit(reviewer,item,"keep","attempt").join());
        assertEquals(item,service.details(item.id()).join().orElseThrow());
    }

    @Test void historyCannotBeReactivatedAndStatsRespectScope() {
        for (String kind : List.of("warn","kick","restrict")) {
            var item = service.issue(Actor.CONSOLE,player,kind,1,"hub",false,"expired").join();
            assertThrows(CompletionException.class,() -> service.edit(reviewer,item,"permanent","reactivate").join());
            var edit = service.edit(reviewer,item,"keep","corrected").join();
            assertEquals(item.expires(),edit.expires());
        }
        service.issue(Actor.CONSOLE,player,"ban",Long.MAX_VALUE,"game",false,"remote").join();
        service.issue(Actor.CONSOLE,player,"ban",Long.MAX_VALUE,"*",false,"global").join();
        assertEquals(new Moderation.Statistics("ban",1,1,0),service.statistics(null).join().getFirst());
        assertEquals(1,service.statistics(null).join().stream().mapToLong(Moderation.Statistics::active).sum());
        assertTrue(service.statistics(staff).join().isEmpty());
    }

    @Test void evidenceIsValidatedAndAuditedWithoutTheLink() {
        var item = service.issue(reviewer,player,"warn",0,"hub",false,"spam").join();
        for (String link : List.of("http://example.com/","https://a:b@example.com/","https:/example.com/"))
            assertThrows(IllegalArgumentException.class,() -> service.evidence(reviewer,item.id(),link));
        String url = "https://example.org/logs?token=private";
        service.evidence(reviewer,item.id(),url).join();
        assertEquals(List.of(url),service.evidence(item.id()).join());
        String audit = db.read(tx->tx.first("SELECT new_value FROM audit_logs WHERE action_name='punish.evidence'",
                r->r.getString(1)).orElseThrow()).join();
        assertDoesNotThrow(() -> UUID.fromString(audit));
        assertThrows(CompletionException.class,() -> service.evidence(UUID.randomUUID()).join());
    }
}
