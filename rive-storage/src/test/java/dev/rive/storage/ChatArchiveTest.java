package dev.rive.storage;

import dev.rive.common.*;
import java.nio.file.Path;
import java.time.*;
import java.util.*;
import java.util.concurrent.CompletionException;
import java.util.logging.Logger;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class ChatArchiveTest {
    @TempDir Path dir;
    private final Actor reporter=new Actor(UUID.randomUUID().toString(),"Viewer");
    private final UUID author=UUID.randomUUID();
    private final Clock now=Clock.fixed(Instant.now(),ZoneOffset.UTC);
    private Database db;
    private Tickets tickets;
    private ChatArchive archive;
    @BeforeEach void open() {
        db=new Database(new Settings("hub","jdbc:sqlite:"+dir.resolve("chat.db"),"","",2),Logger.getAnonymousLogger());
        db.open().join();
        archive=new ChatArchive(db,60000,now);
        tickets=new Tickets(db,0);
    }
    @AfterEach void close() {db.close();}
    @Test void evidenceExpiresEvenBeforeCleanupAndLeavesNoCopyInTicket() {
        var message=archive.record(author,"original words").join();
        var id=tickets.submitChat(reporter,message,"review this",2).join();
        var report=tickets.report(id).join().orElseThrow();
        assertEquals(author.toString(),report.target());
        assertEquals("chat",report.category());
        assertFalse(report.toString().contains(message.text()));
        assertEquals(message.text(),archive.evidence(report).join().orElseThrow());
        assertEquals(List.of(message.text()),archive.history(author).join());
        var later=new ChatArchive(db,60000,Clock.offset(now,Duration.ofSeconds(60)));
        assertTrue(later.evidence(report).join().isEmpty());
        assertTrue(later.history(author).join().isEmpty());
        assertEquals(1,later.purge().join());
        assertTrue(archive.evidence(report).join().isEmpty());
        assertEquals(report,tickets.history(reporter).join().getFirst());
    }
    @Test void rejectStaleForgedOrSelfAuthoredMessagesAndUntrustedLinks() {
        var message=archive.record(author,"original words").join();
        var older=new ChatArchive(db,600000,Clock.offset(now,Duration.ofMinutes(-6))).record(author,"old").join();
        for (var item:List.of(older,
                new ChatArchive.Snapshot(message.id(),author,"forged",message.recorded(),message.expires(),"hub"),
                new ChatArchive.Snapshot(message.id(),author,message.text(),message.recorded(),message.expires(),"other"),
                new ChatArchive.Snapshot(message.id(),UUID.randomUUID(),message.text(),message.recorded(),message.expires(),"hub"))) {
            assertThrows(CompletionException.class,()->tickets.submitChat(reporter,item,"review",2).join());
        }
        assertThrows(IllegalArgumentException.class,()->tickets.submitChat(new Actor(author.toString(),"Self"),message,"review",2));
        assertThrows(IllegalArgumentException.class,()->tickets.submit(reporter,author.toString(),"chat","review",2,message.reference()));
        assertTrue(tickets.open(0).join().isEmpty());
    }
}
