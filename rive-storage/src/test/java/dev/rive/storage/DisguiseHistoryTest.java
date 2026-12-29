package dev.rive.storage;

import dev.rive.common.*;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CompletionException;
import java.util.logging.Logger;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class DisguiseHistoryTest {
    @Test void onlyRequestsForFreeNamesAreAuditedAndIdentityRemainsUnchanged(@TempDir Path dir) {
        try (var db=new Database(new Settings("hub","jdbc:sqlite:"+dir.resolve("names.db"),"","",2),Logger.getAnonymousLogger())) {
            db.open().join();
            var profiles=new Profiles(db);
            var actor=new Actor(UUID.randomUUID().toString(),"Riva");
            var player=UUID.fromString(actor.id());
            var first=profiles.join(player,actor.name(),UUID.randomUUID(),1).join();
            var history=new DisguiseHistory(db);
            UUID other=UUID.randomUUID();
            profiles.join(other,"Oak",UUID.randomUUID(),2).join();
            assertThrows(CompletionException.class,()->history.request(actor,"nick","oAK",null,null).join());
            history.request(actor,"disguise","Brook","vip",null).join();
            history.request(actor,"skin","",null,"frost").join();
            var requests=history.recent(player).join();
            assertEquals(2,requests.size());
            assertTrue(requests.stream().anyMatch(r->"vip".equals(r.rank()) && "Brook".equals(r.nickname())));
            assertTrue(requests.stream().anyMatch(r->"frost".equals(r.skin())));
            assertEquals(List.of(),history.recent(other).join());
            assertEquals(first,profiles.lookup("riva").join().orElseThrow());
            assertTrue(profiles.lookup("Brook").join().isEmpty());
            assertEquals(2,db.read(tx->tx.first("SELECT COUNT(*) FROM audit_logs",r->r.getInt(1)).orElseThrow()).join());
        }
    }
}
