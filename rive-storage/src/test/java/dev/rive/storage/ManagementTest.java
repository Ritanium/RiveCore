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
        access=new Access(paper,List.of(protectedPlayer.toString()));
        access.seed(Map.of("default",0,"vip",1,"mod",10,"owner",20),List.of()).join();
        access.issue(Actor.CONSOLE,staff,"mod",0,Long.MAX_VALUE,"hub","bootstrap").join();
        allow("rivecore.admin.editor",true);
        allow("rivecore.policy.root",true);
        web=start("panel");
        panel=new Editor(web);
        var code=new Editor(paper).issue(actor,List.of(protectedPlayer.toString())).join();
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
