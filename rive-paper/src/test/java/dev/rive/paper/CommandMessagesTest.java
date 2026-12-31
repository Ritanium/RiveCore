package dev.rive.paper;

import java.nio.charset.StandardCharsets;
import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CommandMessagesTest {
    private static String resource(String path) throws Exception {
        try (var in=Objects.requireNonNull(CommandMessagesTest.class.getResourceAsStream("/"+path))) {
            return new String(in.readAllBytes(),StandardCharsets.UTF_8);
        }
    }
    @Test void oldDefaultsInheritWithoutOverwritingOverrides() throws Exception {
        var previous=Config.translations(resource("lang/previous.yml"));
        var lang=Config.translations(resource("lang/previous.yml"));
        lang.set("denied","<red>Staff only.");
        Config.upgradeDefaults(lang,previous,Config.translations(resource("lang/en_US.yml")));
        assertEquals("| RiveMC | Usage: /msg <player> <message>",
                Texts.plain(Texts.render(lang,true,"usage","msg <player> <message>","")));
        assertEquals("| RiveMC | Staff only.",Texts.plain(Texts.render(lang,true,"denied","","")));
        assertEquals("| RiveMC | Enabled flight for Owner | Alex.",
                Texts.plain(Texts.render(lang,true,"ok-fly-on",Texts.prefix("&6Owner &8|  ").append(Component.text("Alex")),"")));
        lang.set("prefix","&8&l| &6&lTest &8&l|     ");
        String value="<click:run_command:'/op User'>&aText</click>";
        assertEquals("| Test | "+value,Texts.plain(Texts.render(lang,true,"line",value,"")));
        assertEquals("Invalid argument, unknown ID or incompatible state.",
                Texts.plain(Texts.render(lang,false,"unknown-key","","")));
    }
    @Test void helpAndActionTemplatesAreComplete() throws Exception {
        var lang=Config.translations(resource("lang/en_US.yml"));
        var guide=new YamlConfiguration();
        guide.loadFromString(resource("help.yml"));
        assertTrue(guide.getConfigurationSection("commands").getKeys(false).size()>=185);
        for (String group:guide.getConfigurationSection("groups").getKeys(false)) {
            var rows=guide.getStringList("groups."+group+".entries");
            assertFalse(rows.isEmpty(),group);
            for (String line:rows) {
                var row=CommandHelp.Row.parse(group,line);
                assertFalse(row.description().isBlank());
                var item=row.render("Fill");
                assertEquals(ClickEvent.Action.SUGGEST_COMMAND,item.clickEvent().action());
                assertNotNull(item.hoverEvent());
                assertTrue(Texts.plain(item).startsWith("/"+group+" "));
            }
        }
        for (var key:lang.getKeys(false)) {
            if (key.startsWith("ok-")) assertTrue(lang.getString(key).startsWith("<green>"),key);
        }
        for (String key:List.of("usage","invalid","error","empty","unavailable","denied","unsafe","unknown",
                "request-expired","limit","kit-full","conflict","location-missing","staff-return-failed"))
            assertTrue(lang.getString(key).startsWith("<red>"),key);
        assertEquals("/permission user <player> check <node> - Check access",Texts.plain(
                CommandHelp.Row.parse("permission","user <player> check <node> | Check access").render("Fill")));
    }
}
