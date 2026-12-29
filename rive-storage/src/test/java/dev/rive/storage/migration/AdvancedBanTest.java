package dev.rive.storage.migration;

import dev.rive.common.*;
import dev.rive.storage.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CompletionException;
import java.util.logging.Logger;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static dev.rive.storage.migration.Migrations.Format.ADVANCEDBAN;
import static org.junit.jupiter.api.Assertions.*;

class AdvancedBanTest {
    @TempDir Path dir;
    final UUID player=UUID.randomUUID(),staff=UUID.randomUUID();
    final String file="active.json";
    Database db;
    Migrations tool;
    Moderation moderation;
    @BeforeEach void open() {
        db=new Database(new Settings("hub","jdbc:sqlite::memory:","","",1),Logger.getAnonymousLogger());
        db.open().join();
        var access=new Access(db,List.of());
        access.seed(Map.of("default",0),List.of()).join();
        moderation=new Moderation(db,access);
        tool=new Migrations(db,dir);
    }
    @AfterEach void close() {tool.close();db.close();}
    String data() {
        return """
                {"format":"advancedban-active-v1","source":"old","scope":"hub","timeDiffHours":1,
                 "operators":{"Moderator":"%s","Console":"console"},"Punishments":[
                 {"id":1,"uuid":"%s","reason":"test case","operator":"Moderator","punishmentType":"BAN","start":1700003600000,"end":-1},
                 {"id":"2","uuid":"%s","reason":"test mute","operator":"Console","punishmentType":"TEMP_MUTE","start":"1700003600000","end":"4102448400000"},
                 {"id":3,"uuid":"%s","reason":"expired","operator":"Console","punishmentType":"TEMP_BAN","start":1700003600000,"end":1700003700000}]}
                """.formatted(staff,player.toString().replace("-",""),player,player);
    }
    Migrations.Report preview(String body) throws Exception {
        Files.writeString(dir.resolve(file),body);
        return tool.preview(ADVANCEDBAN,file).join();
    }
    @Test void reviewedImportPreservesInputAndCorrectsTime() throws Exception {
        String body=data();
        var report=preview(body);
        assertTrue(report.valid(),report.errors().toString());
        assertEquals(Map.of("ban",1,"mute",1,"expired",1,"punishments",2),report.counts());
        assertTrue(moderation.active(player,"").join().isEmpty());
        tool.apply(ADVANCEDBAN,file,report.digest()).join();
        assertEquals(2,moderation.active(player,"").join().size());
        assertEquals(staff.toString(),db.read(tx->tx.first("SELECT issuer FROM punishments WHERE kind='ban' AND created=1700000000000",
                r->r.getString(1)).orElseThrow()).join());
        assertEquals(4102444800000L,db.read(tx->tx.first("SELECT expires FROM punishments WHERE kind='mute'",r->r.getLong(1)).orElseThrow()).join());
        assertEquals(body,Files.readString(dir.resolve(file)));
        assertFalse(tool.preview(ADVANCEDBAN,file).join().valid());
        assertFalse(preview(body.replace("old","another").replace("hub","*")).valid());
    }
    @Test void malformedInputsNeverStagePartialSanctions() throws Exception {
        for (String invalid:List.of(data().replace("BAN","IP_BAN"),data().replace("Punishments","PunishmentHistory"),
                data().replace("Moderator\":","Unknown\":"),data().replace("hub","elsewhere"),
                data().replace("TEMP_MUTE","TEMP_BAN"),data().replace("1700003600000","123"),
                data().replace("\"id\":3","\"id\":1"),data().replace("4102448400000","-1"))) {
            assertFalse(preview(invalid).valid());
            assertTrue(moderation.active(player,"").join().isEmpty());
        }
    }
    @Test void changesAfterReviewAbortTheTransaction() throws Exception {
        var review=preview(data());
        Files.writeString(dir.resolve(file),data().replace("test case","changed"));
        assertThrows(CompletionException.class,()->tool.apply(ADVANCEDBAN,file,review.digest()).join());
        var next=preview(data());
        moderation.issue(Actor.CONSOLE,player,"mute",Long.MAX_VALUE,"*",true,"existing").join();
        assertThrows(CompletionException.class,()->tool.apply(ADVANCEDBAN,file,next.digest()).join());
        assertEquals(1,moderation.active(player,"").join().size());
    }
}
