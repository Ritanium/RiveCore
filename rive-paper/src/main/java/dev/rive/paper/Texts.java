package dev.rive.paper;

import java.util.*;
import java.util.regex.Pattern;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.configuration.file.YamlConfiguration;

/** Only translate formatting codes in trusted templates and rank decorations, never in arguments. */
final class Texts {
    private static final Pattern LEGACY=Pattern.compile("(?i)&([0-9a-fk-or])");
    private static final List<String> FORMAT=List.of("black","dark_blue","dark_green","dark_aqua","dark_red",
            "dark_purple","gold","gray","dark_gray","blue","green","aqua","red","light_purple","yellow",
            "white","obfuscated","bold","strikethrough","underlined","italic","reset");

    static String markup(String source) {
        return LEGACY.matcher(source).replaceAll(m->{
            int i="0123456789abcdefklmnor".indexOf(Character.toLowerCase(m.group(1).charAt(0)));
            return (i<16?"<reset>":"")+"<"+FORMAT.get(i)+">";
        });
    }

    static Component component(Object value) {
        return value instanceof Component c?c:Component.text(String.valueOf(value));
    }

    static String plain(Component c) {
        return PlainTextComponentSerializer.plainText().serialize(c);
    }

    static Component prefix(String text) {
        var parsed=MiniMessage.miniMessage().deserialize(markup(text.stripTrailing()));
        String plain=plain(parsed);
        return plain.isEmpty() || plain.endsWith(" ")?parsed:parsed.appendSpace();
    }

    // A trailing &e may have no glyph of its own. A probe captures its effective colour
    // without carrying decorations, click events or hover text over to the player name.
    static TextColor nameColor(String prefix,String rankColor) {
        var fallback=color(rankColor);
        if (prefix.isBlank()) return fallback;
        String format=markup(prefix.stripTrailing());
        if (format.endsWith("<reset>")) return fallback;
        var parsed=MiniMessage.miniMessage().deserialize(format+"\uE000");
        var last=lastColor(parsed,null);
        return last==null?fallback:last;
    }
    private static TextColor lastColor(Component part,TextColor inherited) {
        var current=part.color()==null?inherited:part.color();
        TextColor last=part instanceof TextComponent text && !text.content().isBlank()?current:null;
        for (var child:part.children()) {
            var next=lastColor(child,current);
            if (next!=null) last=next;
        }
        return last;
    }
    static TextColor color(String key) {
        return key.startsWith("#")?TextColor.fromHexString(key):NamedTextColor.NAMES.value(key);
    }
    static Component highlight(Collection<String> entries) {
        return Component.join(net.kyori.adventure.text.JoinConfiguration.separator(Component.text(", ",NamedTextColor.GREEN)),
                entries.stream().map(item->Component.text(item,NamedTextColor.GOLD)).toList());
    }

    // Only the server-built sender uses the legacy colour codec. The message is always literal.
    private static final net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer CHAT_NAMES=
            net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer.builder().hexColors().build();
    static String chatFrame(Component sender,String text) {
        return CHAT_NAMES.serialize(sender)+"\0"+text;
    }
    static Component presence(String frame) {
        if (!frame.endsWith("\0")) return Component.text(frame);
        return CHAT_NAMES.deserialize(frame.substring(0,frame.length()-1));
    }
    static Component chatBody(String frame,java.util.function.BiFunction<Component,String,Component> format) {
        int split=frame.indexOf('\0');
        if (split<0) return Component.text(frame);
        return format.apply(CHAT_NAMES.deserialize(frame.substring(0,split)),frame.substring(split+1));
    }

    static Component render(YamlConfiguration lang,boolean withPrefix,String key,Object value,Object detail) {
        String template=lang.getString(key);
        if (template==null) template=Objects.toString(lang.getString("invalid"),"<red>Invalid argument.");
        var body=MiniMessage.miniMessage().deserialize(markup(template),
                Placeholder.component("value",component(value)),Placeholder.component("detail",component(detail)));
        if (!withPrefix) return body;
        return Component.empty().append(prefix(Objects.toString(lang.getString("prefix"),""))).append(body);
    }

    static Component list(Collection<Component> names) {
        return Component.join(net.kyori.adventure.text.JoinConfiguration.separator(
                Component.text(", ",NamedTextColor.DARK_GRAY)),names);
    }

    private Texts() {}
}
