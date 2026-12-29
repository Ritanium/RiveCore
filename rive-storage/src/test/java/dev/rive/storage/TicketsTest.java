package dev.rive.storage;

import dev.rive.common.*;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.logging.Logger;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class TicketsTest {
    @TempDir Path dir;
    private Database db;
    private Tickets queue;
    private Access access;
    private final Actor agent=actor("Agent"), member=actor("Member"), subject=actor("Subject"), other=actor("Other");

    private static Actor actor(String name) {return new Actor(UUID.randomUUID().toString(),name);}
    @BeforeEach void open() {
        db=new Database(new Settings("hub","jdbc:sqlite:"+dir.resolve("tickets.db"),"","",2),Logger.getAnonymousLogger());
        db.open().join();
        queue=new Tickets(db,0,Map.of("claimreport","test.claim"));
        access=new Access(db,List.of());
        access.seed(Map.of("default",0),List.of()).join();
    }
    @AfterEach void close() {db.close();}
    private void allow(Actor actor,String node,boolean value) {
        access.set(Actor.CONSOLE,"user",actor.id(),node,value,Map.of("server","hub"),Long.MAX_VALUE).join();
    }
    private static void fails(String key,Runnable task) {
        assertEquals(key,assertThrows(CompletionException.class,task::run).getCause().getMessage());
    }
    @Test void participantsAndUnqualifiedAssigneesCannotHandleTheirOwnReport() {
        var id=queue.submit(member,subject.id(),"chat","reason",2,"").join();
        for (var participant:List.of(member,subject)) {
            allow(participant,"test.claim",true);
            allow(participant,"rivecore.command.closereport",true);
            fails("denied",()->queue.process(participant,id,false,"").join());
            fails("denied",()->queue.process(participant,id,true,"closed").join());
            fails("denied",()->queue.assign(Actor.CONSOLE,id,UUID.fromString(participant.id())).join());
        }
        allow(agent,"rivecore.command.assignreport",true);
        allow(other,"rivecore.command.claimreport",true);
        fails("denied",()->queue.assign(agent,id,UUID.fromString(other.id())).join());
        allow(other,"test.claim",true);
        queue.assign(agent,id,UUID.fromString(other.id())).join();
        assertEquals(other.id(),queue.open(0).join().getFirst().assignee());
        fails("conflict",()->queue.process(agent,id,true,"changed").join());
        assertThrows(IllegalArgumentException.class,()->queue.submit(member,member.id().toUpperCase(Locale.ROOT),"chat","hi",0,""));
    }
    @Test void staleMenuAndRevokedAuthorityCannotResolveTheTicket() {
        var id=queue.submit(member,"","help","question",1,"").join();
        var first=queue.report(id).join().orElseThrow();
        allow(agent,"test.claim",true);
        allow(agent,"rivecore.command.closereport",true);
        queue.confirm(agent,first,"claimreport",null,"").join();
        fails("conflict",()->queue.confirm(agent,first,"closereport",null,"answered").join());
        var second=queue.report(id).join().orElseThrow();
        allow(agent,"rivecore.command.closereport",false);
        fails("denied",()->queue.confirm(agent,second,"closereport",null,"answered").join());
        allow(agent,"rivecore.command.closereport",true);
        fails("invalid",()->queue.process(agent,id,true,"  ").join());
        assertEquals(second,queue.report(id).join().orElseThrow());
        queue.confirm(agent,second,"closereport",null,"answered").join();
        assertEquals("answered",queue.history(member).join().getFirst().resolution());
        assertEquals(id,queue.closed(0).join().getFirst().id());
        assertTrue(queue.open(0).join().isEmpty());
    }
    @Test void eventUsesTicketIdAndPrivateTextStaysOutOfTheAuditTrail() throws Exception {
        var events=new LinkedBlockingQueue<dev.rive.api.RiveAPI.Change>();
        String url="https://example.invalid/evidence?key=private";
        try (var subscription=db.subscribe(events::add)) {
            var id=queue.submit(member,"","help","private body",1,url).join();
            assertEquals(id.toString(),Objects.requireNonNull(events.poll(3,TimeUnit.SECONDS)).subject());
            assertEquals(url,queue.report(id).join().orElseThrow().evidence());
            fails("limit",()->queue.submit(member,"","HELP","duplicate",1,"").join());
            queue.process(Actor.CONSOLE,id,true,"private response").join();
            var audit=db.read(tx->tx.rows("SELECT old_value,new_value,reason FROM audit_logs WHERE subject_id=?",
                    row->row.getString(1)+row.getString(2)+row.getString(3),id)).join();
            assertEquals(2,audit.size());
            assertFalse(audit.stream().anyMatch(line->line.contains("private")));
        }
    }
}
