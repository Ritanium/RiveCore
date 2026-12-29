package dev.rive.storage;

import dev.rive.common.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.logging.Logger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class RestoreTest {
    @TempDir Path folder;
    private final UUID id=UUID.randomUUID();
    private Database open(Path directory) {
        var db=new Database(new Settings("local","jdbc:sqlite:"+directory.resolve("core.db"),"","",2),Logger.getAnonymousLogger());
        db.open().join();
        return db;
    }
    private static void copyClosed(Path source,Path target) throws IOException {
        Files.createDirectory(target);
        for (var name:List.of("core.db","core.db-journal","core.db-wal","core.db-shm")) {
            var file=source.resolve(name);
            if (name.equals("core.db") || Files.exists(file))
                assertEquals(-1L,Files.mismatch(file,Files.copy(file,target.resolve(name))));
        }
    }
    private Ledger ledger(Database db) {
        return new Ledger(db,Map.of("coins",new Ledger.Currency(0,10000)));
    }
    private void verify(Database db,UUID grant,UUID sanction) {
        assertEquals(List.of("ok"),db.read(tx->tx.rows("PRAGMA integrity_check",r->r.getString(1))).join());
        assertTrue(db.read(tx->tx.rows("PRAGMA foreign_key_check",r->r.getString(1))).join().isEmpty());
        assertEquals(Database.SCHEMA_VERSION,db.read(tx->tx.first("SELECT MAX(version_no) FROM schema_versions",r->r.getInt(1)).orElseThrow()).join());
        assertEquals(3,db.read(tx->tx.first("SELECT COUNT(*) FROM audit_logs",r->r.getInt(1)).orElseThrow()).join());
        assertEquals(200,new Profiles(db).lookup("test").join().orElseThrow().playedMillis());
        var access=new Access(db,List.of());
        assertEquals("vip",access.grant(grant).join().orElseThrow().rank());
        assertTrue(access.check(id,"test.use",Map.of("server","local")).toCompletableFuture().join().allowed());
        assertEquals(sanction,new Moderation(db,access).history(id).join().getFirst().id());
        assertEquals(2300,ledger(db).balance(id,"coins").join());
    }
    @Test void restoresAnOfflineBackupIntoAnEmptyDirectoryAndChecksIsolation() throws IOException {
        var source=Files.createDirectory(folder.resolve("source"));
        var backup=folder.resolve("backup");
        var restored=folder.resolve("restored");
        UUID grant,sanction;
        try (var db=open(source)) {
            var profiles=new Profiles(db);
            var session=UUID.randomUUID();
            profiles.join(id,"Test",session,10).join();
            profiles.leave(id,session,210).join();
            var access=new Access(db,List.of());
            access.seed(Map.of("default",0,"vip",100),List.of("test.use")).join();
            grant=access.issue(Actor.CONSOLE,id,"vip",0,Long.MAX_VALUE,"local","membership").join();
            sanction=new Moderation(db,access).issue(Actor.CONSOLE,id,"warn",0,"*",false,"first warning").join().id();
            ledger(db).adjust(Actor.CONSOLE,id,"give",2300,"coins").join();
            verify(db,grant,sanction);
        }
        copyClosed(source,backup);
        copyClosed(backup,restored);
        try (var db=open(restored)) {
            verify(db,grant,sanction);
            assertEquals(2200,ledger(db).adjust(Actor.CONSOLE,id,"take",100,"coins").join());
        }
        assertEquals(-1L,Files.mismatch(source.resolve("core.db"),backup.resolve("core.db")));
        try (var db=open(source)) { verify(db,grant,sanction); }
    }
}
