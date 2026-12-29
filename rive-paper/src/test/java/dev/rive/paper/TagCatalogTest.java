package dev.rive.paper;

import java.util.*;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TagCatalogTest {
    @Test void mixedFormatsRenderAndEmptyCategoriesAreHidden() {
        var cfg=new YamlConfiguration();
        cfg.set("older","<red>Legacy</red>");
        cfg.set("guest.category","Events");
        cfg.set("guest.display","<green>Guest</green>");
        cfg.set("founder.category","Supporters");
        cfg.set("founder.display","<blue>Founder</blue>");
        var catalog=new TagCatalog(cfg);
        var groups=catalog.groups(node->!node.equals("rivecore.tag.founder"));
        assertEquals(Set.of("","Events"),groups.keySet());
        var plain=PlainTextComponentSerializer.plainText();
        assertEquals("Guest",plain.serialize(groups.get("Events").getFirst().display()));
        assertEquals("Legacy",plain.serialize(groups.get("").getFirst().display()));
        assertNull(catalog.get("guest",ignored->false));
        assertNull(catalog.get("deleted",ignored->true));
        assertTrue(catalog.groups(ignored->false).isEmpty());
    }
    @Test void malformedOrReservedKeysAreRejected() {
        for (String key:List.of("off","preview","*","two words","x.y")) {
            var cfg=new YamlConfiguration();
            cfg.set(key,"title");
            assertThrows(IllegalArgumentException.class,()->new TagCatalog(cfg));
        }
    }
}
