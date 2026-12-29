package dev.rive.paper;

import dev.rive.common.Policy.Rank;
import java.util.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AliasesTest {
    final UUID a=UUID.randomUUID(),b=UUID.randomUUID();
    final Aliases names=new Aliases("Guest",List.of("Owner","ADMIN"));
    final Aliases.Alias alias=new Aliases.Alias("River",null,"nick");
    @Test void rejectsSpoofedAndReservedNames() {
        for (var raw:List.of("AdMiN","owner","  Test","is","name.with.dot","Test\nName","ｔest","12345678901234567"))
            assertThrows(IllegalArgumentException.class,()->names.begin(a,new Aliases.Alias(raw,null,"nick")));
        assertThrows(IllegalArgumentException.class,()->new Aliases("TooLongForDigits",List.of()));
        assertTrue(names.random().matches("Guest[0-9]{5}"));
    }
    @Test void onlyOneOwnerWhileSqlIsPendingAndChangesKeepTheOldNameOnFailure() {
        var start=names.begin(a,alias);
        var other=new Aliases.Alias("rIVER",null,"nick");
        assertNull(names.find("River"));
        assertThrows(IllegalArgumentException.class,()->names.begin(b,other));
        assertThrows(IllegalArgumentException.class,()->names.begin(a,null));
        assertTrue(names.finish(start,true));
        var second=names.begin(a,new Aliases.Alias("Brook",null,"nick"));
        assertTrue(names.finish(second,false));
        assertEquals(a,names.find("rIvEr"));
        assertTrue(names.finish(names.begin(b,new Aliases.Alias("brook",null,"nick")),true));
        assertThrows(IllegalArgumentException.class,()->names.begin(b,other));
        assertTrue(names.finish(names.begin(a,null),true));
        assertTrue(names.finish(names.begin(b,other),true));
        assertNull(names.find("Brook"));
    }
    @Test void staleCallbacksAndRealAccountJoinsCannotReclaimTheName() {
        var stale=names.begin(a,alias);
        names.leave(a);
        var fresh=names.begin(a,alias);
        assertFalse(names.finish(stale,true));
        assertNull(names.joined("RIVER"));
        assertFalse(names.finish(fresh,true));
        assertNull(names.find("River"));
        assertTrue(names.finish(names.begin(b,alias),true));
        assertEquals(b,names.joined("river"));
        assertNull(names.get(b));
    }
    @Test void staffAndHiddenRanksAreNeverVisualChoices() {
        for (String key:List.of("hidden","staff"))
            assertFalse(Disguises.publicRank(new Rank("vip",1,"","","",Map.of(key,"true"))));
        assertFalse(Disguises.publicRank(null));
        assertTrue(Disguises.publicRank(new Rank("vip",1,"","","")));
    }
    @Test void onlyConfiguredHashAndModelsAreAccepted() {
        var cfg=new YamlConfiguration();
        cfg.set("winter.hash","https://example.org/a");
        assertThrows(IllegalArgumentException.class,()->new SkinCatalog(cfg));
        cfg.set("winter.hash","f".repeat(64));
        cfg.set("winter.model","fake");
        assertThrows(IllegalArgumentException.class,()->new SkinCatalog(cfg));
        cfg.set("winter.model","slim");
        assertEquals(Set.of("winter"),new SkinCatalog(cfg).keys());
        cfg.set("off.hash","0".repeat(64));
        assertThrows(IllegalArgumentException.class,()->new SkinCatalog(cfg));
    }
}
