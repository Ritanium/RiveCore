package dev.rive.storage;

import dev.rive.common.*;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CompletionException;
import java.util.logging.Logger;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class ManagementTest {
    @TempDir Path dir;
    private Database paper,web;
    private Access access;
    private Editor panel;
    private Editor.Session session;
    private String token;
    private final UUID staff=UUID.randomUUID(),player=UUID.randomUUID(),protectedPlayer=UUID.randomUUID();
    private final Actor actor=new Actor(staff.toString(),"Moderator");
    private Database start(String server) {
        var db=new Database(new Settings(server,"jdbc:sqlite:"+dir.resolve("shared.db"),"","",2),Logger.getAnonymousLogger());
        db.open().join();
        return db;
    }
    private void allow(String node,boolean state) {
        access.set(Actor.CONSOLE,"user",staff.toString(),node,state,Map.of(),Long.MAX_VALUE).join();
    }
    @BeforeEach void open() {
        paper=start("hub");
        access=new Access(paper,List.of(protectedPlayer.toString().toUpperCase(Locale.ROOT)));
        access.seed(Map.of("default",0,"vip",1,"mod",10,"owner",20),List.of()).join();
        access.issue(Actor.CONSOLE,staff,"mod",0,Long.MAX_VALUE,"hub","bootstrap").join();
        allow("rivecore.admin.editor",true);
        allow("rivecore.policy.root",true);
        web=start("panel");
        panel=new Editor(web);
        var code=new Editor(paper).issue(actor,List.of(protectedPlayer.toString().toUpperCase(Locale.ROOT))).join();
        token=panel.redeem(code).join();
        session=panel.authorize(token).join();
    }
    @AfterEach void close() {if(web!=null)web.close();if(paper!=null)paper.close();}
    private String apply(String action,Object target,String value) {
        return panel.manage(token,session,new Editor.Management(action,target.toString(),value,"1h","test")).join();
    }
    @Test void rankAndGrantRecheckAuthorityInOriginServer() {
        assertThrows(CompletionException.class,()->apply("rank.create","member",""));
        allow("rivecore.rank.manage",true);
        allow("rivecore.grant.manage",true);
        allow("rivecore.grant.assign.*",true);
        apply("rank.create","member","");
        apply("rank.setweight","member","2");
        long cursor=LiveChanges.after(paper,0).join().revision();
        var grant=apply("grant.create",player,"member");
        var delta=LiveChanges.after(paper,cursor).join();
        assertFalse(delta.graph());
        assertEquals(Set.of(player),delta.accounts());
        assertEquals("hub",access.grants(player,false).join().getFirst().scope());
        apply("grant.revoke",player,grant);
        assertTrue(access.grants(player,false).join().getFirst().revokedAt()>0);
        assertThrows(CompletionException.class,()->apply("grant.create",protectedPlayer,"member"));
        assertThrows(CompletionException.class,()->apply("grant.create",staff,"member"));
        access.edit(Actor.CONSOLE,"inherit","vip","owner").join();
        assertThrows(CompletionException.class,()->apply("grant.create",player,"vip"));
        allow("rivecore.policy.root",false);
        assertThrows(CompletionException.class,()->apply("rank.delete","member",""));
        assertThrows(IllegalArgumentException.class,()->apply("console","op",""));
    }
    @Test void rootAndProtectedAccountsCannotBeTargetedByPlayerOrPanel() {
        allow("rivecore.punishment.ban",true);
        access.set(Actor.CONSOLE,"user",player.toString(),"rivecore.policy.root",true,Map.of(),Long.MAX_VALUE).join();
        for (var target:List.of(player,protectedPlayer,staff)) {
            assertThrows(CompletionException.class,()->apply("punish.ban",target,""));
            assertThrows(CompletionException.class,()->access.set(actor,"user",target.toString(),"test.use",true,Map.of(),Long.MAX_VALUE).join());
            var preview=panel.preview("user",target.toString()).join();
            var edit=new Editor.Edit("user",target.toString(),"test.use","allow","","permanent");
            assertThrows(CompletionException.class,()->panel.apply(token,session,preview.revision(),List.of(edit)).join());
            assertEquals(preview,panel.preview("user",target.toString()).join());
        }
        assertEquals(0,panel.invalidateServerSessions().join());
        assertEquals(session,panel.authorize(token).join());
        assertEquals(1,new Editor(paper).invalidateServerSessions().join());
        assertThrows(CompletionException.class,()->panel.authorize(token).join());
    }
    @Test void ledgerRechecksAuthorityInsideAdjustment() {
        var ledger=new Ledger(paper,Map.of("coins",new Ledger.Currency(50,1000)),access);
        assertThrows(CompletionException.class,()->ledger.adjust(actor,player,"set",100,"coins").join());
        allow("rivecore.economy.admin",true);
        assertEquals(100,ledger.adjust(actor,player,"set",100,"coins").join());
        access.issue(Actor.CONSOLE,player,"owner",0,Long.MAX_VALUE,"*","promotion").join();
        for (var target:List.of(player,protectedPlayer,staff))
            assertThrows(CompletionException.class,()->ledger.adjust(actor,target,"reset",0,"coins").join());
        assertEquals(100,ledger.balance(player,"coins").join());
        assertEquals(1,ledger.history(player,0).join().size());
        assertEquals(50,ledger.adjust(Actor.CONSOLE,player,"reset",0,"coins").join());
    }
    @Test void hiddenMembershipRetainsAuthorityWithoutDisclosingItsPresentation() {
        allow("rivecore.rank.manage",true);
        apply("rank.setdisplay","vip","Founding member");
        apply("rank.setdonor","vip","true");
        apply("rank.sethidden","mod","true");
        apply("rank.setstaff","mod","true");
        apply("rank.setmeta","mod","team appeals");
        access.set(Actor.CONSOLE,"rank","mod","internal.test",true,Map.of(),Long.MAX_VALUE).join();
        access.issue(Actor.CONSOLE,player,"mod",0,Long.MAX_VALUE,"hub","staff").join();
        var initial=access.account(player).join().at(Map.of("server","hub"),1);
        assertEquals("default",initial.presentation().id());
        assertTrue(initial.check("internal.test").allowed());
        assertEquals(10,initial.authority());
        var privateRank=access.primary(player,Map.of("server","hub")).join();
        assertEquals("mod",privateRank.id());
        assertTrue(privateRank.hidden());
        assertTrue(privateRank.staff());
        assertEquals("appeals",privateRank.metadata().get("team"));
        assertThrows(UnsupportedOperationException.class,()->privateRank.metadata().clear());
        access.issue(Actor.CONSOLE,player,"vip",0,Long.MAX_VALUE,"hub","member").join();
        var actual=access.account(player).join().at(Map.of("server","hub"),1);
        assertEquals("Founding member",actual.presentation().displayName());
        assertEquals("mod",actual.primary().id());
        assertTrue(access.ranks().join().stream().anyMatch(r->r.id().equals("vip") && r.donor()));
        assertThrows(CompletionException.class,()->apply("rank.setmeta","default","hidden true"));
        assertThrows(CompletionException.class,()->apply("rank.sethidden","vip","invalid"));
        apply("rank.rename","vip","member");
        assertEquals("Founding member",access.account(player).join().at(Map.of("server","hub"),1).presentation().displayName());
        apply("rank.unsetmeta","member","display_name");
        assertEquals("member",access.account(player).join().at(Map.of("server","hub"),1).presentation().displayName());
    }

    @Test void panelAssignmentsUseTheOriginServerAndRespectTheCurrentOwner() {
        var tickets=new Tickets(paper,0);
        var id=tickets.submit(new Actor(player.toString(),"Member"),"","help","question",1,"").join();
        var agent=UUID.randomUUID().toString();
        access.set(Actor.CONSOLE,"user",agent,"rivecore.command.claimreport",true,Map.of("server","hub"),Long.MAX_VALUE).join();
        assertThrows(CompletionException.class,()->apply("report.assign",id,agent));
        allow("rivecore.command.assignreport",true);
        apply("report.assign",id,agent);
        assertEquals(agent,tickets.report(id).join().orElseThrow().assignee());
        allow("rivecore.command.closereport",true);
        assertThrows(CompletionException.class,()->apply("report.resolve",id,""));
        assertThrows(CompletionException.class,()->apply("report.assign",id,staff.toString()));
        assertEquals(0,tickets.report(id).join().orElseThrow().resolved());
    }

    @Test void moderationAndReportsShareGameRulesAndAudit() {
        allow("rivecore.punishment.*",true);
        allow("rivecore.command.claimreport",true);
        allow("rivecore.command.closereport",true);
        var service=new Moderation(paper,access);
        long cursor=LiveChanges.after(paper,0).join().revision();
        apply("punish.mute",player,"");
        assertEquals(1,service.active(player,"").join().size());
        apply("punish.unmute",player,"");
        assertTrue(service.active(player,"").join().isEmpty());
        assertThrows(CompletionException.class,()->apply("punish.ban",protectedPlayer,""));
        var delta=LiveChanges.after(paper,cursor).join();
        assertEquals(Set.of(player),delta.sanctions());
        assertTrue(LiveChanges.after(paper,delta.revision()).join().sanctions().isEmpty());
        var tickets=new Tickets(paper,0);
        var report=tickets.submit(new Actor(player.toString(),"Member"),"","help","message",0,"").join();
        apply("report.claim",report,"");
        apply("report.resolve",report,"");
        assertTrue(tickets.open(0).join().isEmpty());
        assertEquals(4,paper.read(tx->tx.first("SELECT COUNT(*) FROM audit_logs WHERE actor=? AND server_name=? AND (action_name LIKE 'report.%' OR action_name LIKE 'punish.%')",
                r->r.getInt(1),actor.id(),"hub").orElseThrow()).join());
        panel.logout(token).join();
        assertThrows(CompletionException.class,()->apply("punish.ban",player,""));
        assertEquals(delta.revision(),LiveChanges.after(paper,delta.revision()).join().revision());
    }
}
