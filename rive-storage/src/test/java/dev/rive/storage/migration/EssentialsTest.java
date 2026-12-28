package dev.rive.storage.migration;

import dev.rive.common.Settings;
import dev.rive.storage.Database;
import java.nio.file.*;
import java.util.logging.Logger;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static dev.rive.storage.migration.Migrations.Format.*;
import static org.junit.jupiter.api.Assertions.*;

class EssentialsTest {
    @TempDir Path dir;
    Database db;
    Migrations tools;
    static final String USER = "229272dd-3f29-487a-9ea2-90a9865e4acd.yml";
    static final String LOCATION = """
            world: 760e88d9-1867-4ca1-a41f-99e982745940
            world-name: world
            x: -45.75
            y: 64
            z: 100.5
            yaw: 90
            pitch: -15
            """;
    @BeforeEach void open() {
        db = new Database(new Settings("test","jdbc:sqlite::memory:","","",1),Logger.getAnonymousLogger());
        db.open().join();
        tools = new Migrations(db,dir,"gems");
    }
    @AfterEach void close() { tools.close();db.close(); }
    private int size(String table) {
        return db.read(tx -> tx.first("SELECT COUNT(*) FROM "+table,r->r.getInt(1)).orElseThrow()).join();
    }
    @Test void homesBalanceAndWarp() throws Exception {
        String data = "last-account-name: Ada\nmoney: '12345678912345.67'\nhomes:\n  base:\n"+LOCATION.indent(4);
        Files.writeString(dir.resolve(USER),data);
        var preview=tools.preview(ESSENTIALS,USER).join();
        assertTrue(preview.valid(),preview.toString());
        for (var table : new String[]{"players","locations","balances","transactions","audit_logs","imports"}) assertEquals(0,size(table));
        tools.apply(ESSENTIALS,USER,preview.digest()).join();
        assertEquals(1234567891234567L,db.read(tx->tx.first("SELECT amount FROM balances WHERE currency='gems'",r->r.getLong(1)).orElseThrow()).join());
        assertEquals(1,size("transactions"));
        assertEquals(data,Files.readString(dir.resolve(USER)));
        Files.writeString(dir.resolve("warp.yml"),"name: market\n"+LOCATION);
        var warp=tools.preview(WARP,"warp.yml").join();
        assertTrue(warp.valid(),warp.toString());
        tools.apply(WARP,"warp.yml",warp.digest()).join();
        assertEquals(2,size("locations"));
        assertEquals(-45.75,db.read(tx->tx.first("SELECT pos_x FROM locations WHERE owner_id='warp' AND label='market'",
                r->r.getDouble(1)).orElseThrow()).join());
        Files.writeString(dir.resolve(USER),"money: 1.00");
        assertFalse(tools.preview(ESSENTIALS,USER).join().valid());
    }
    @Test void malformedAndUnsafeDataCannotBeImported() throws Exception {
        for (var invalid : new String[]{"money: -0.01","money: 1.999","money: 10\nmoney: 11","money: !foreign 12",
                "homes:\n  one:\n"+LOCATION.replace("64","NaN").indent(4),"money: 1\n---\nmoney: 2"}) {
            Files.writeString(dir.resolve(USER),invalid);
            assertFalse(tools.preview(ESSENTIALS,USER).join().valid(),invalid);
        }
        assertEquals(0,size("balances"));
    }
}
