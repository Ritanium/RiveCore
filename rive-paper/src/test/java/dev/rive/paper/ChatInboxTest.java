package dev.rive.paper;

import dev.rive.storage.ChatArchive;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ChatInboxTest {
    private final UUID owner=UUID.randomUUID();
    private ChatInbox.Entry message(UUID author,long time) {
        return new ChatInbox.Entry("example",new ChatArchive.Snapshot(UUID.randomUUID(),author,"sample",time,time+500000,"hub"));
    }
    @Test void onlyReceivedMessagesInThisConnectionAreEligible() {
        var inbox=new ChatInbox(owner);
        var received=message(UUID.randomUUID(),10);
        inbox.receive(message(owner,12));
        inbox.receive(received);
        assertEquals(List.of(received),inbox.recent(30));
        assertTrue(new ChatInbox(owner).recent(30).isEmpty());
        assertTrue(inbox.recent(10+ChatArchive.REPORT_WINDOW).isEmpty());
    }
    @Test void lateSqlCompletionsDoNotReplaceNewerChat() {
        var inbox=new ChatInbox(owner);
        for (int i=40;i>0;i--) inbox.receive(message(UUID.randomUUID(),i));
        var recent=inbox.recent(45);
        assertEquals(30,recent.size());
        assertEquals(40,recent.getFirst().message().recorded());
        assertEquals(11,recent.getLast().message().recorded());
        assertThrows(UnsupportedOperationException.class,recent::clear);
    }
}
