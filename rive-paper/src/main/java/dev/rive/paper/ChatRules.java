package dev.rive.paper;

import java.text.Normalizer;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.bukkit.configuration.ConfigurationSection;

/** Match normalized copies. Never substitute them for the player's signed message. */
final class ChatRules {
    private static final Pattern MENTION=Pattern.compile("(?<![a-zA-Z0-9_])@([a-zA-Z0-9_]{1,16})(?![a-zA-Z0-9_])");
    private static final Pattern SPACE=Pattern.compile("[\\s\\p{Z}]+");
    private static final Pattern FORMAT=Pattern.compile("\\p{Cf}");
    private final long duplicateMs,burstMs;
    private final int max,caps,burst;
    private final List<Pattern> filters;
    private record Message(String key,long at) {}

    ChatRules(ConfigurationSection config) {
        duplicateMs=config.getLong("duplicates-ms");
        burstMs=config.getLong("burst-window-ms",5000);
        max=config.getInt("max-length");
        caps=config.getInt("max-uppercase-percent");
        burst=config.getInt("burst-limit",5);
        if (duplicateMs<0 || burstMs<0 || max<1 || max>1024 || caps<0 || caps>100 || burst<0 || burst>64)
            throw new IllegalArgumentException("chat");
        filters=Stream.concat(config.getStringList("filters").stream(),
                        config.getStringList("blocked-words").stream().map(ChatRules::clean).map(Pattern::quote))
                .map(v->Pattern.compile(v,Pattern.CASE_INSENSITIVE|Pattern.UNICODE_CASE)).toList();
    }

    List<Pattern> filters() {return filters;}
    static Set<String> mentions(String message) {
        if (message.indexOf('@')<0) return Set.of();
        var names=new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        var matcher=MENTION.matcher(message);
        while (matcher.find()) names.add(matcher.group(1));
        return names;
    }
    private static String clean(String text) {
        String normalized=Normalizer.normalize(text,Normalizer.Form.NFKC);
        return SPACE.matcher(FORMAT.matcher(normalized).replaceAll("")).replaceAll(" ").strip();
    }
    final class Window {
        private final Deque<Message> recent=new ArrayDeque<>();
        synchronized boolean accept(String raw,long now,long cooldown) {
            if (raw.length()>max || raw.isBlank()) return false;
            while (!recent.isEmpty() && now-recent.getFirst().at>=Math.max(cooldown,Math.max(duplicateMs,burstMs)))
                recent.removeFirst();
            if (!recent.isEmpty() && now-recent.getLast().at<cooldown) return false;
            String text=clean(raw);
            if (text.isEmpty() || text.length()>max) return false;
            if (text.length()>8 && caps<100) {
                long letters=text.codePoints().filter(Character::isLetter).count();
                if (letters>8 && text.codePoints().filter(Character::isUpperCase).count()*100>caps*letters) return false;
            }
            var key=text.toLowerCase(Locale.ROOT);
            int count=0;
            for (var message:recent) {
                long age=now-message.at;
                if (age<duplicateMs && key.equals(message.key)) return false;
                if (burst>0 && age<burstMs && ++count>=burst) return false;
            }
            if (filters.stream().anyMatch(pattern->pattern.matcher(text).find())) return false;
            if (recent.size()>=64) recent.removeFirst();
            recent.addLast(new Message(key,now));
            return true;
        }
    }
}
