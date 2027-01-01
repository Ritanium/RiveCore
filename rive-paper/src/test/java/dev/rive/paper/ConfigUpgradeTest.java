package dev.rive.paper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class ConfigUpgradeTest {
    @TempDir Path folder;
    private static byte[] bytes(String value) {return value.getBytes(StandardCharsets.UTF_8);}
    @Test void historyDisplayControlsRejectTyposAndNonBooleans() throws Exception {
        String root="version: 2\nserver: hub\ngenerate-reference: true\nprofile-history: ";
        var config=ConfigUpgrade.parse(bytes(root+"{names: true, sessions: false}"));
        assertFalse(config.getBoolean("profile-history.sessions",true));
        for (String section:List.of("false","{sessions: 'false'}","{name: false}","{names: 0}"))
            assertThrows(IllegalArgumentException.class,()->ConfigUpgrade.parse(bytes(root+section)));
    }
    @Test void historyRetentionRequiresExplicitWholeDaysAndDefaultsToKeepingRecords() throws Exception {
        String root="version: 2\nserver: hub\ngenerate-reference: true\n";
        var old=ConfigUpgrade.parse(bytes(root));
        assertEquals(0,old.getInt("profile-history.name-retention-days"));
        assertEquals(0,old.getInt("profile-history.session-retention-days"));
        String policy=root+"profile-history: ";
        var config=ConfigUpgrade.parse(bytes(policy+"{name-retention-days: 36500, session-retention-days: 0}"));
        assertEquals(36500,config.getInt("profile-history.name-retention-days"));
        for (String value:List.of("-1","36501","3.5","true","'30'","[1]"))
            for (String key:List.of("name-retention-days","session-retention-days"))
                assertThrows(IllegalArgumentException.class,()->ConfigUpgrade.parse(bytes(policy+"{"+key+": "+value+"}")));
    }
    @Test void translationsAreValidatedBeforeUse() throws Exception {
        var english=Config.translations("version: 1\nline: 'default'\n");
        var local=Config.translations("version: 1\nprefix: 'Hallo'\n");
        local.setDefaults(english);
        assertEquals("default",local.getString("line"));
        assertEquals("Hallo",local.getString("prefix"));
        assertThrows(IllegalArgumentException.class,()->Config.translations("version: 1\nline: [broken]"));
        assertThrows(IllegalArgumentException.class,()->Config.translations("version: 2"));
        assertThrows(IllegalArgumentException.class,()->ConfigUpgrade.parse(new byte[]{(byte)0xff}));
    }
    @Test void upgradesOnceAndRetainsOperatorValuesAndOriginalBytes() throws Exception {
        var source=bytes("# operator\r\nversion: 1\r\nserver: hub\r\nlocale: de_DE\r\naliases:\r\n  msg: [pm]\r\n"+
                "disabled-commands: [gc]\r\npermissions: {heal: site.heal}\r\ncustom: '√'\r\n");
        var file=Files.write(folder.resolve("config.yml"),source);
        var root=ConfigUpgrade.parse(source);
        var backup=ConfigUpgrade.finish(file,source,root).orElseThrow();
        assertArrayEquals(source,Files.readAllBytes(backup));
        var upgraded=Files.readAllBytes(file);
        var next=ConfigUpgrade.parse(upgraded);
        assertEquals(3,next.getInt("version"));
        assertEquals(30,next.getInt("rank-cache.offline-expiration-minutes"));
        assertEquals(10000,next.getInt("rank-cache.maximum-offline-accounts"));
        assertEquals("√",next.getString("custom"));
        assertEquals("de_DE",next.getString("locale"));
        assertEquals("hub",next.getString("server"));
        assertEquals("site.heal",next.getString("permissions.heal"));
        assertTrue(next.getBoolean("generate-reference"));
        assertEquals(List.of("pm"),next.getStringList("aliases.msg"));
        assertEquals(List.of("gc"),next.getStringList("disabled-commands"));
        assertTrue(ConfigUpgrade.finish(file,upgraded,next).isEmpty());
        assertArrayEquals(upgraded,Files.readAllBytes(file));
        try(var files=Files.list(folder)) {assertEquals(2,files.count());}
    }
    @Test void v2CacheMigrationRetainsTuningAndValidatesBounds() throws Exception {
        String header="version: 2\nserver: hub\ngenerate-reference: false\nrank-cache: ";
        byte[] source=bytes(header+"{maximum-offline-accounts: 12}");
        var file=Files.write(folder.resolve("config.yml"),source);
        var backup=ConfigUpgrade.finish(file,source,ConfigUpgrade.parse(source)).orElseThrow();
        assertTrue(backup.getFileName().toString().startsWith("config-v2-"));
        assertArrayEquals(source,Files.readAllBytes(backup));
        var config=ConfigUpgrade.parse(Files.readAllBytes(file));
        assertEquals(3,config.getInt("version"));
        assertEquals(12,config.getInt("rank-cache.maximum-offline-accounts"));
        assertEquals(30,config.getInt("rank-cache.offline-expiration-minutes"));
        assertFalse(config.getBoolean("generate-reference"));
        for (String value:List.of("false","{maximum-offline-accounts: 0}","{offline-expiration-minutes: -1}",
                "{maximum-offline-accounts: 100001}","{offline-expiration-minutes: 10081}",
                "{maximum-offline-accounts: '5'}","{expiry: 2}"))
            assertThrows(IllegalArgumentException.class,()->ConfigUpgrade.parse(bytes(header+value)));
    }
    @Test void refusesToOverwriteConcurrentEdits() throws Exception {
        byte[] source=bytes("version: 1\nserver: hub\n");
        var root=ConfigUpgrade.parse(source);
        var path=Files.writeString(folder.resolve("config.yml"),"version: 1\nserver: lobby\n");
        assertThrows(IOException.class,()->ConfigUpgrade.finish(path,source,root));
        assertEquals("version: 1\nserver: lobby\n",Files.readString(path));
        try(var files=Files.list(folder)) {assertEquals(1,files.count());}
    }
    @Test void rejectsUnsupportedOrAmbiguousSettingsAndHonorsOptOut() throws Exception {
        for(String raw:List.of("version: 3","version: '1'","version: 2","version: 1\ngenerate-reference: 'false'",
                "version: 1\nlocale: ../en_US","version: 1\naliases: {msg: [false]}","version: 1\ndisabled-commands: gc"))
            assertThrows(IllegalArgumentException.class,()->ConfigUpgrade.parse(bytes("server: hub\n"+raw)));
        var source=bytes("version: 1\nserver: hub\ngenerate-reference: false\n");
        var file=Files.write(folder.resolve("config.yml"),source);
        ConfigUpgrade.finish(file,source,ConfigUpgrade.parse(source));
        assertFalse(ConfigUpgrade.parse(Files.readAllBytes(file)).getBoolean("generate-reference"));
    }
}
