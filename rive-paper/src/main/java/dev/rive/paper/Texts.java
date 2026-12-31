package dev.rive.paper;

import java.util.*;
import java.util.regex.Pattern;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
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
