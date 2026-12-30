package dev.rive.paper;

import java.util.*;
import net.kyori.adventure.text.minimessage.tag.resolver.*;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DisplayLayoutTest {
    @Test void sharedAndPerServerWorldsLayerOverDefaults() {
        var cfg=new YamlConfiguration();
        cfg.set("title","All");
        cfg.set("lines",List.of("First"));
        cfg.set("worlds.world",List.of("Legacy"));
        cfg.set("worlds.sky.header","Shared sky");
        cfg.set("servers.hub.title","Hub");
        cfg.set("servers.hub.lines",List.of("Hub line"));
        cfg.set("servers.hub.worlds.sky.footer","Sky footer");
        cfg.set("servers.hub.worlds.world.lines",List.of("Hub world"));
        var hub=DisplayLayout.load(cfg,"hub");
        var other=DisplayLayout.load(cfg,"other");
        assertEquals("Hub",hub.forWorld("sky").title().variants().getFirst());
        assertEquals("Shared sky",hub.forWorld("sky").header().variants().getFirst());
        assertEquals("Sky footer",hub.forWorld("sky").footer().variants().getFirst());
        assertEquals("Hub line",hub.forWorld("sky").lines().getFirst().variants().getFirst());
        assertEquals("Hub world",hub.forWorld("world").lines().getFirst().variants().getFirst());
        assertEquals("Legacy",other.forWorld("world").lines().getFirst().variants().getFirst());
        assertEquals("First",other.forWorld("sky").lines().getFirst().variants().getFirst());
    }
    @Test void framesRotateAndValuesStayLiteral() {
        var tag=Placeholder.unparsed("rank","<blue>Guest");
        var text=new DisplayLayout.Frame("One|Two <rank>|");
        var plain=PlainTextComponentSerializer.plainText();
        assertEquals("One",plain.serialize(text.render(0,tag)));
        assertEquals("Two <blue>Guest",plain.serialize(text.render(1,tag)));
        assertEquals("",plain.serialize(text.render(2,tag)));
        assertEquals("One",plain.serialize(text.render(3,tag)));
    }
    @Test void boundsAndKeysRejectTyposBeforeSaving() {
        var cfg=new YamlConfiguration();
        cfg.set("lines",Collections.nCopies(16,"line"));
        assertThrows(IllegalArgumentException.class,()->DisplayLayout.load(cfg,"hub"));
        cfg.set("lines",List.of(17));
        assertThrows(IllegalArgumentException.class,()->DisplayLayout.load(cfg,"hub"));
        assertThrows(IllegalArgumentException.class,()->DisplayLayout.Options.change("tag","off"));
        assertThrows(IllegalArgumentException.class,()->DisplayLayout.Options.change("sidebar","yes"));
    }
    @Test void legacySidebarPreferencePreservesOtherControls() {
        var saved=Map.of("sidebar","false");
        var options=DisplayLayout.Options.read(saved);
        assertFalse(options.sidebar());
        assertTrue(options.tablist() && options.nametags() && options.below());
        var toggle=DisplayLayout.Options.change("sidebar","toggle");
        assertEquals("true",toggle.apply(saved.get("sidebar")));
        assertEquals("false",toggle.apply("true"));
        assertEquals("false",DisplayLayout.Options.change("tablist","off").apply("false"));
        assertEquals("true",DisplayLayout.Options.change("nametags","on").apply("true"));
    }
}
