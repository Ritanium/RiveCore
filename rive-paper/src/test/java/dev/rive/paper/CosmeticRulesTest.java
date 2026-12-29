package dev.rive.paper;

import java.util.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CosmeticRulesTest {
    @Test void noEffectsMeansNoSelectorEvenWithAnOldList() {
        var cfg=new YamlConfiguration();
        cfg.set("effects",List.of("HEART","END_ROD"));
        assertEquals(Set.of("HEART","END_ROD"),CosmeticRules.read(cfg).effects().keySet());
        cfg.set("particles",false);
        cfg.set("announcements.frames",List.of("<green>Welcome","<gray>Enjoy"));
        var rules=CosmeticRules.read(cfg);
        assertTrue(rules.effects().isEmpty());
        assertEquals(2,rules.frames().size());
        cfg.set("kills",true);
        assertEquals(2,CosmeticRules.read(cfg).effects().size());
    }
    @Test void invalidOptionsAreRejectedBeforeScheduling() {
        for (var entry:Map.of("range",100,"cooldown-ticks",-1,"announcements.frame-ticks",1,
                "join-sound","bad key","projectile-cooldown-ticks","1","effects",List.of("BLOCK")).entrySet()) {
            var cfg=new YamlConfiguration();
            cfg.set(entry.getKey(),entry.getValue());
            assertThrows(IllegalArgumentException.class,()->CosmeticRules.read(cfg));
        }
    }
    @Test void cooldownIsPerOwnerAndHandlesTheTickCounterWrapping() {
        var cooldown=new CosmeticRules.Cooldown();
        var a=UUID.randomUUID();
        assertTrue(cooldown.claim(a,Integer.MAX_VALUE,20));
        assertFalse(cooldown.claim(a,Integer.MIN_VALUE,20));
        assertTrue(cooldown.claim(UUID.randomUUID(),Integer.MIN_VALUE,20));
        assertTrue(cooldown.claim(a,Integer.MIN_VALUE+19,20));
        cooldown.clear(a);
        assertTrue(cooldown.claim(a,Integer.MIN_VALUE+20,20));
    }
}
