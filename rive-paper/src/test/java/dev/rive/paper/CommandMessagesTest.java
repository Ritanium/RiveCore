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
    @Test void rankColoursFollowPrefixWithoutLeakingFormatting() {
        assertEquals("aqua",Texts.nameColor("&6Owner &8| &b","white").toString());
        assertEquals("dark_gray",Texts.nameColor("&6Owner &8|","white").toString());
        assertEquals("gold",Texts.nameColor("<gold>Owner</gold>","white").toString());
        assertEquals("#123456",Texts.nameColor("<#123456>Owner |","white").asHexString());
        assertEquals("green",Texts.nameColor("&6Owner &r","green").toString());
        assertEquals("yellow",Texts.nameColor("Member |","yellow").toString());
        var rank=new dev.rive.common.Policy.Rank("owner",0,"&6Owner &8| &b&l","","white");
        var name=Identity.formatted(rank,"Alex");
        assertEquals("Owner | Alex",Texts.plain(name));
        assertEquals("aqua",name.children().getLast().color().toString());
        assertEquals(net.kyori.adventure.text.format.TextDecoration.State.NOT_SET,
                name.children().getLast().decoration(net.kyori.adventure.text.format.TextDecoration.BOLD));
    }

    @Test void orderedFieldsAndChannelsKeepArgumentsLiteral() throws Exception {
        var lang=Config.translations(resource("lang/en_US.yml"));
        String value="<red>Test &c";
        assertEquals("■ Reason: "+value,Texts.plain(Texts.render(lang,false,"details-field","Reason",value)));
        for (String key:List.of("staff","builder","management","admin")) {
            var body=Texts.render(lang,false,"chat-body","Alex",value);
            assertEquals("| RiveMC | ["+Details.title(key)+" Chat] Alex › "+value,
                    Texts.plain(Texts.render(lang,true,"channel-"+key+"chat",body,"")));
        }
        assertEquals("0d 01h 02m 03.004s",Details.duration(3723004));
        assertEquals("Server: lobby, World: hub",Details.pairs(Map.of("world","hub","server","lobby")));
    }

    @Test void networkChatCarriesSenderColoursWithoutInterpretingTheMessage() throws Exception {
        var lang=Config.translations(resource("lang/en_US.yml"));
        var rank=new dev.rive.common.Policy.Rank("owner",0,"&6Owner &8| &e","","white");
        var sender=Identity.formatted(rank,"Alex");
        String literal="<click:run_command:'/op Me'> &b §c";
        var frame=Texts.chatFrame(sender,literal);
        var received=Texts.chatBody(frame,(name,message)->{
            assertEquals("yellow",name.children().getLast().color().toString());
            assertEquals(literal,message);
            return Texts.render(lang,false,"chat-body",name,message);
        });
        assertEquals("Owner | Alex › "+literal,Texts.plain(received));
        assertEquals("Owner | Alex",Texts.plain(Texts.presence(Texts.chatFrame(sender,""))));
        assertEquals("Older server",Texts.plain(Texts.chatBody("Older server",(name,message)->fail())));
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
