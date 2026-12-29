package dev.rive.storage.migration;

import dev.rive.common.*;
import dev.rive.storage.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CompletionException;
import java.util.logging.Logger;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static dev.rive.storage.migration.Migrations.Format.RIVECORE;
import static org.junit.jupiter.api.Assertions.*;

class InterchangeTest {
    @TempDir Path dir;
    private Database database() {
        var db = new Database(new Settings("hub","jdbc:sqlite::memory:","","",1),Logger.getAnonymousLogger());
        db.open().join();
        new Access(db,List.of()).seed(Map.of("default",0),List.of("example.read")).join();
        return db;
    }

    @Test void nativeExportRoundTripsAndProtectsSource() throws Exception {
        Path imports=Files.createDirectory(dir.resolve("imports"));
        UUID player=UUID.randomUUID();
        try (var db=database(); var tools=new Migrations(db,imports)) {
            var access=new Access(db,List.of());
            access.edit(Actor.CONSOLE,"create","guide","").join();
            access.edit(Actor.CONSOLE,"setdisplay","guide","Tour Guide").join();
            access.edit(Actor.CONSOLE,"setmeta","guide","team guides").join();
            access.set(Actor.CONSOLE,"user",player.toString(),"rivecore.policy.root",true,Map.of(),Long.MAX_VALUE).join();
            access.set(Actor.CONSOLE,"rank","guide","tour.*",true,Map.of("server","hub"),Long.MAX_VALUE).join();
            access.issue(Actor.CONSOLE,player,"guide",1,Long.MAX_VALUE,"*","test").join();
            new Profiles(db).join(player,"June",UUID.randomUUID(),1L).join();
            new Ledger(db,Map.of("coins",new Ledger.Currency(0,10000))).adjust(Actor.CONSOLE,player,"give",349,"coins").join();
            var moderation=new Moderation(db,access);
            var punishment=moderation.issue(Actor.CONSOLE,player,"mute",Long.MAX_VALUE,"hub",true,"test").join();
            moderation.evidence(Actor.CONSOLE,punishment.id(),"https://example.org/clip").join();
            db.write(tx->{
                tx.update("INSERT INTO locations VALUES (?,?,?,?,?,?,?,?,?)","hub",player,"base",UUID.randomUUID(),1,65,-2.5,0,0);
                tx.update("INSERT INTO kits VALUES (?,?,?)","test",Base64.getEncoder().encodeToString(new byte[]{1,0,0,0,1,0,0,0,1,42}),1000);
                return tx.update("INSERT INTO login_history VALUES (?,?,?)",player,"excluded-address",123);
            }).join();
            tools.export("backup.json").join();
            var source=dir.resolve("exports/backup.json");
            var json=Files.readString(source);
            assertFalse(json.contains("rivecore.policy.root"));
            assertFalse(json.contains("excluded-address"));
            assertFalse(json.contains("address_key"));
            assertThrows(CompletionException.class,()->tools.export("backup.json").join());
            assertEquals(json,Files.readString(source));
            Files.copy(source,imports.resolve("backup.json"));
        }
        try (var db=database();var tools=new Migrations(db,imports)) {
            var preview=tools.preview(RIVECORE,"backup.json").join();
            assertTrue(preview.valid(),preview.toString());
            assertTrue(new Profiles(db).find(player).join().isEmpty());
            tools.apply(RIVECORE,"backup.json",preview.digest()).join();
            assertTrue(new Access(db,List.of()).account(player).join().at(Map.of("server","hub"),2).check("tour.lead").allowed());
            var guide=new Access(db,List.of()).ranks().join().stream().filter(r->r.id().equals("guide")).findFirst().orElseThrow();
            assertEquals(Map.of("display_name","Tour Guide","team","guides"),guide.metadata());
            assertEquals(349L,new Ledger(db,Map.of("coins",new Ledger.Currency(0,10000))).balance(player,"coins").join());
            var moderation=new Moderation(db,new Access(db,List.of()));
            var item=moderation.active(player,"").join().getFirst();
            assertTrue(item.mute());
            assertEquals(List.of("https://example.org/clip"),moderation.evidence(item.id()).join());
            assertEquals(1,db.read(tx->tx.first("SELECT COUNT(*) FROM kits",r->r.getInt(1)).orElseThrow()).join());
            assertEquals(1,db.read(tx->tx.first("SELECT COUNT(*) FROM locations",r->r.getInt(1)).orElseThrow()).join());
        }
    }

    @Test void refusesUnknownTablesAndMalformedKits() throws Exception {
        try (var db=database();var tools=new Migrations(db,dir)) {
            Path file=dir.resolve("bad.json");
            for(var body:List.of("\"web_sessions\":[]","\"kits\":[{\"id\":\"bad\",\"contents\":\"AQF//w==\",\"cooldown\":\"0\"}]")) {
                Files.writeString(file,"{\"format\":\"rivecore-v1\","+body+"}");
                assertFalse(tools.preview(RIVECORE,"bad.json").join().valid());
            }
        }
    }
}
