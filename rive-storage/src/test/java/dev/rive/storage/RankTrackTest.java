package dev.rive.storage;

import dev.rive.common.*;
import dev.rive.common.Policy.Grant;
import java.util.*;
import java.util.concurrent.*;
import java.util.logging.Logger;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;

class RankTrackTest {
    private final UUID player=UUID.randomUUID(),staff=UUID.randomUUID(),protectedId=UUID.randomUUID();
    private final Actor actor=new Actor(staff.toString(),"Staff");
    private final RankTrack track=new RankTrack("member",List.of("vip","gold"));
    private Database db;
    private Access access;
    @BeforeEach void open() {
        db=new Database(new Settings("hub","jdbc:sqlite::memory:","","",1),Logger.getAnonymousLogger());
        db.open().join();
        access=new Access(db,Set.of(protectedId.toString()));
        access.seed(Map.of("default",0,"vip",1,"gold",2,"helper",3,"admin",4),List.of()).join();
        access.issue(Actor.CONSOLE,staff,"helper",0,Long.MAX_VALUE,"hub","staff").join();
    }
    @AfterEach void close() { db.close(); }
    private void allow(String node,boolean value) {
        access.set(Actor.CONSOLE,"user",staff.toString(),node,value,Map.of(),Long.MAX_VALUE).join();
    }
    private Optional<Grant> move(Actor by,boolean promote) {
        return access.move(by,player,track,promote,"review").join();
    }
    private void refused(String reason,Runnable change) {
        var error=assertThrows(CompletionException.class,change::run);
        assertEquals(reason,error.getCause().getMessage());
    }
    @Test void newMembershipStepsAndRemovalAreAuditedAndRefreshTheTarget() {
        assertThrows(IllegalArgumentException.class,()->new RankTrack("bad",List.of("vip","VIP")));
        assertThrows(IllegalArgumentException.class,()->new RankTrack("bad",List.of("default","vip")));
        assertThrows(IllegalArgumentException.class,()->new RankTrack("bad",List.of()));
        refused("track-end",()->move(Actor.CONSOLE,false));
        long last=LiveChanges.after(db,0).join().revision();
        var first=move(Actor.CONSOLE,true).orElseThrow();
        assertEquals("hub",first.scope());
        assertEquals(Long.MAX_VALUE,first.ends());
        assertEquals("vip",first.rank());
        assertEquals(Set.of(player),LiveChanges.after(db,last).join().accounts());
        assertEquals("gold",move(Actor.CONSOLE,true).orElseThrow().rank());
        refused("track-end",()->move(Actor.CONSOLE,true));
        assertEquals("vip",move(Actor.CONSOLE,false).orElseThrow().rank());
        assertTrue(move(Actor.CONSOLE,false).isEmpty());
        assertTrue(access.account(player).join().grants().isEmpty());
        assertEquals(3,access.grants(player,false).join().size());
        assertEquals(4,db.read(tx->tx.first("SELECT COUNT(*) FROM audit_logs WHERE subject_id=? AND action_name IN ('grant.promote','grant.demote')",
                r->r.getInt(1),player).orElseThrow()).join());
    }
    @Test void preservesEndAndChecksBothDelegationsBeforeTheWrite() {
        long end=System.currentTimeMillis()+600000;
        var old=access.issue(Actor.CONSOLE,player,"vip",0,end,"hub","trial").join();
        allow("rivecore.grant.manage",true);
        allow("rivecore.grant.assign.gold",true);
        refused("denied",()->move(actor,true));
        allow(track.permission(),true);
        refused("denied",()->move(actor,true));
        allow("rivecore.grant.assign.vip",true);
        allow("rivecore.grant.assign.gold",false);
        refused("denied",()->move(actor,true));
        allow("rivecore.grant.assign.gold",true);
        refused("denied",()->access.move(actor,staff,track,true,"self").join());
        refused("denied",()->access.move(actor,protectedId,track,true,"protected").join());
        access.edit(Actor.CONSOLE,"inherit","gold","admin").join();
        refused("denied",()->move(actor,true));
        access.edit(Actor.CONSOLE,"uninherit","gold","admin").join();
        assertEquals(0,access.grant(old).join().orElseThrow().revokedAt());
        var promoted=move(actor,true).orElseThrow();
        assertEquals(end,promoted.ends());
        assertEquals("hub",promoted.scope());
        assertEquals(actor.id(),access.grant(old).join().orElseThrow().revokedBy());
    }
    @Test void globalScopeAndAmbiguousMembershipAreNotSilentlyChanged() {
        access.issue(Actor.CONSOLE,player,"vip",0,Long.MAX_VALUE,"*","global").join();
        allow("rivecore.grant.*",true);
        refused("denied",()->move(actor,true));
        assertEquals("*",move(Actor.CONSOLE,true).orElseThrow().scope());
        access.issue(Actor.CONSOLE,player,"vip",0,Long.MAX_VALUE,"hub","second").join();
        refused("track-conflict",()->move(Actor.CONSOLE,false));
        assertEquals(2,access.account(player).join().grants().size());
    }
    @Test void leavesOtherServersAndScheduledGrantsAlone() {
        long future=System.currentTimeMillis()+600000;
        var scheduled=access.issue(Actor.CONSOLE,player,"vip",future,Long.MAX_VALUE,"hub","later").join();
        refused("track-conflict",()->move(Actor.CONSOLE,true));
        access.revoke(Actor.CONSOLE,player,scheduled,"cancel").join();
        var other=access.issue(Actor.CONSOLE,player,"gold",0,Long.MAX_VALUE,"remote","remote").join();
        assertEquals("hub",move(Actor.CONSOLE,true).orElseThrow().scope());
        assertEquals(0,access.grant(other).join().orElseThrow().revokedAt());
    }
    @Test void failedReplacementRollsBackRevocation() {
        var first=move(Actor.CONSOLE,true).orElseThrow();
        db.write(tx->tx.update("CREATE TRIGGER reject_grant BEFORE INSERT ON rank_grants BEGIN SELECT RAISE(IGNORE); END")).join();
        assertThrows(CompletionException.class,()->move(Actor.CONSOLE,true));
        assertEquals(List.of(first),access.account(player).join().grants());
    }
}
