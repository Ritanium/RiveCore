package dev.rive.storage;

import dev.rive.common.Actor;
import dev.rive.common.Escalation;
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

    @Test void appealSubmissionIsBoundToOwnerAndOneDecision() {
        var owner = new Actor(player.toString(),"Owner");
        var appeals = new Appeals(db,access);
        var item = service.issue(Actor.CONSOLE,player,"mute",Long.MAX_VALUE,"hub",false,"spam").join();
        var id = item.id();
        assertThrows(CompletionException.class,() -> appeals.submit(reviewer,id,"other account").join());
        assertEquals(id,appeals.submit(owner,id,"context").join());
        assertThrows(CompletionException.class,() -> appeals.submit(owner,id,"duplicate").join());
        assertThrows(CompletionException.class,() -> appeals.status(reviewer,id).join());
        assertEquals(Appeals.State.PENDING,appeals.status(owner,id).join().state());
        var pending = appeals.pending(reviewer,1).join().getFirst();
        assertEquals("context",pending.message());
        assertThrows(CompletionException.class,() -> appeals.decide(owner,pending,true,"self").join());
        allow("unmute",false);
        assertThrows(CompletionException.class,() -> appeals.decide(reviewer,pending,true,"no access").join());
        assertEquals(pending,appeals.find(reviewer,id).join());
        assertEquals(item,service.details(id).join().orElseThrow());
        allow("unmute",true);
        var version = LiveChanges.after(db,0).join().revision();
        assertEquals(Appeals.State.APPROVED,appeals.decide(reviewer,pending,true,"accepted").join());
        assertEquals(Set.of(player),LiveChanges.after(db,version).join().sanctions());
        assertEquals(new Appeals.Status(Appeals.State.APPROVED,"accepted"),appeals.status(owner,id).join());
        assertTrue(service.active(player,"").join().isEmpty());
        assertTrue(appeals.pending(reviewer,1).join().isEmpty());
        assertThrows(CompletionException.class,() -> appeals.decide(Actor.CONSOLE,pending,false,"late").join());
    }

    @Test void appealScopeStaleSnapshotsAndIndependentReview() {
        var appeals = new Appeals(db,access);
        var local = service.issue(reviewer,player,"ban",Long.MAX_VALUE,"hub",false,"reason").join();
        var global = service.issue(Actor.CONSOLE,player,"ban",Long.MAX_VALUE,"*",false,"global").join();
        for (var item : List.of(local,global)) appeals.submit(Actor.CONSOLE,item.id(),"relayed").join();
        assertEquals(1,appeals.pending(reviewer,1).join().size());
        assertEquals(2,appeals.pending(Actor.CONSOLE,1).join().size());
        var other = appeals.find(Actor.CONSOLE,global.id()).join();
        assertThrows(CompletionException.class,() -> appeals.decide(reviewer,other,false,"other scope").join());
        var original = appeals.find(reviewer,local.id()).join();
        assertThrows(CompletionException.class,() -> appeals.decide(reviewer,original,false,"issuer").join());
        service.edit(Actor.CONSOLE,local,"keep","changed").join();
        assertThrows(CompletionException.class,() -> appeals.decide(Actor.CONSOLE,original,true,"stale").join());
        var updated = appeals.find(Actor.CONSOLE,local.id()).join();
        assertEquals(Appeals.State.DENIED,appeals.decide(Actor.CONSOLE,updated,false,"confirmed").join());
        assertEquals(2,service.active(player,"").join().size());
        service.revoke(Actor.CONSOLE,player,"ban","internal notes").join();
        assertTrue(appeals.pending(Actor.CONSOLE,1).join().isEmpty());
        assertEquals(new Appeals.Status(Appeals.State.REVOKED,""),appeals.status(Actor.CONSOLE,global.id()).join());
        assertEquals(new Appeals.Status(Appeals.State.DENIED,"confirmed"),appeals.status(Actor.CONSOLE,local.id()).join());
    }

    @Test void decisionFailureRollsBackRevocation() {
        var appeals = new Appeals(db,access);
        var item = service.issue(Actor.CONSOLE,player,"mute",Long.MAX_VALUE,"hub",false,"review").join();
        appeals.submit(Actor.CONSOLE,item.id(),"relay").join();
        var pending = appeals.find(reviewer,item.id()).join();
        db.write(tx -> tx.update("CREATE TRIGGER refuse_decision BEFORE UPDATE ON punishment_appeals "
                +"BEGIN SELECT RAISE(ABORT,'rejected'); END")).join();
        assertThrows(CompletionException.class,() -> appeals.decide(reviewer,pending,true,"test").join());
        assertEquals(item,service.details(item.id()).join().orElseThrow());
        assertEquals(pending,appeals.find(reviewer,item.id()).join());
    }

    private final Escalation spam = new Escalation("spam","spam",86400000,
            List.of(Escalation.Step.parse("warn"),Escalation.Step.parse("mute 10m"),Escalation.Step.parse("ban 1d")));

    @Test void templateCountsAreScopedWindowedAndRevocable() {
        service.issue(reviewer,player,"warn",0,"hub",false,"spam").join();
        service.escalate(Actor.CONSOLE,player,spam,false,null).join();
        var preview=service.preview(reviewer,player,spam,false).join();
        assertEquals("warn",preview.kind());
        var first=service.escalate(reviewer,player,spam,false,preview).join();
        assertThrows(CompletionException.class,()->service.escalate(reviewer,player,spam,false,preview).join());
        var second=service.escalate(reviewer,player,spam,true,null).join();
        assertEquals("mute",second.kind());
        assertEquals(600000,second.expires()-second.created());
        assertTrue(second.silent());
        assertEquals("ban",service.preview(reviewer,player,spam,false).join().kind());
        service.revokeCase(reviewer,second,"resolved").join();
        assertEquals("mute",service.preview(reviewer,player,spam,false).join().kind());
        db.write(tx->tx.update("UPDATE punishments SET created=1 WHERE id=?",first.id())).join();
        assertEquals(preview,service.preview(reviewer,player,spam,false).join());
    }

    @Test void templateEscalationRequiresAllPermissionsAndNeverFallsBack() {
        service.escalate(reviewer,player,spam,false,null).join();
        for (String node : List.of("punish","escalate.spam","mute","silent")) {
            allow(node,false);
            assertThrows(CompletionException.class,()->service.escalate(reviewer,player,spam,true,null).join());
            allow(node,true);
        }
        assertEquals(1,service.history(player).join().size());
        assertThrows(CompletionException.class,()->service.escalate(reviewer,protectedId,spam,false,null).join());
        assertEquals("mute",service.escalate(reviewer,player,spam,true,null).join().kind());
        assertEquals("ban",service.escalate(reviewer,player,spam,false,null).join().kind());
        assertEquals("ban",service.escalate(reviewer,player,spam,false,null).join().kind());
    }

    @Test void evidenceConfirmationsBindCaseLinksAndCurrentAuthority() {
        var item=service.issue(reviewer,player,"warn",0,"hub",false,"initial").join();
        var draft=service.reviewEvidence(item.id()).join();
        String url="https://example.invalid/fixture";
        assertThrows(UnsupportedOperationException.class,()->draft.links().add(url));
        var edited=service.edit(reviewer,item,"keep","new reason").join();
        assertConflict(draft,url);
        var ready=service.reviewEvidence(item.id()).join();
        allow("evidence",false);
        var denied=assertThrows(CompletionException.class,()->service.confirmEvidence(reviewer,ready,url).join());
        assertEquals("denied",denied.getCause().getMessage());
        allow("evidence",true);
        assertEquals(url,service.confirmEvidence(reviewer,ready,url).join());
        assertConflict(ready,url);
        assertConflict(ready,url+"/other");
        var prior=service.reviewEvidence(item.id()).join();
        service.revokeCase(reviewer,edited,"resolved").join();
        assertConflict(prior,url+"/stale");
        assertEquals(List.of(url),service.evidence(item.id()).join());
        assertEquals(1,db.read(tx->tx.first("SELECT COUNT(*) FROM audit_logs WHERE action_name='punish.evidence'",
                r->r.getInt(1)).orElseThrow()).join());
    }

    @Test void unseenAppendsAlsoInvalidateReviewedEvidence() {
        var item=service.issue(reviewer,player,"warn",0,"hub",false,"initial").join();
        String url="https://example.invalid/fixture";
        db.write(tx->{
            for (int i=0;i<50;i++) tx.update("INSERT INTO punishment_evidence VALUES (?,?,?,?,?)",
                    UUID.randomUUID(),item.id(),staff,url,100L+i);
            return null;
        }).join();
        var prior=service.reviewEvidence(item.id()).join();
        db.write(tx->tx.update("INSERT INTO punishment_evidence VALUES (?,?,?,?,?)",
                UUID.randomUUID(),item.id(),staff,url+"/older",1L)).join();
        var current=service.reviewEvidence(item.id()).join();
        assertEquals(50,prior.links().size());
        assertEquals(prior.links(),current.links());
        assertEquals(51,current.total());
        assertConflict(prior,url+"/stale");
    }

    private void assertConflict(Moderation.EvidenceReview review,String url) {
        var error=assertThrows(CompletionException.class,()->service.confirmEvidence(reviewer,review,url).join());
        assertEquals("conflict",error.getCause().getMessage());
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
