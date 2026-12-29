package dev.rive.paper;

import dev.rive.storage.ChatArchive.Snapshot;
import java.util.*;

/** One short-lived selection per receiving connection. Delivery can finish out of order on SQL workers. */
final class ChatInbox {
    record Entry(String displayedName,Snapshot message) {}
    private final UUID owner;
    private final List<Entry> messages=new ArrayList<>();
    ChatInbox(UUID owner) {this.owner=owner;}
    synchronized void receive(Entry entry) {
        if (owner.equals(entry.message().author())) return;
        int index=0;
        while (index<messages.size() && messages.get(index).message().recorded()>entry.message().recorded()) index++;
        if (index>=30) return;
        messages.add(index,entry);
        if (messages.size()>30) messages.removeLast();
    }
    synchronized List<Entry> recent(long now) {
        messages.removeIf(entry->!entry.message().recent(now));
        return List.copyOf(messages);
    }
}
