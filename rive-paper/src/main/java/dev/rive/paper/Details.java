package dev.rive.paper;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;

/** Ordered chat fields. Only translation templates carry markup, including for command output in the console. */
final class Details {
    private static final DateTimeFormatter UTC=DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss 'UTC'",Locale.ROOT)
            .withZone(ZoneOffset.UTC);
    static String time(long instant) {
        return instant==Long.MAX_VALUE?"Permanent":UTC.format(Instant.ofEpochMilli(instant));
    }
    static String duration(long millis) {
        return ProfileTimes.format(millis).replaceFirst("s$",String.format(Locale.ROOT,".%03ds",millis%1000));
    }
    static String title(String key) {
        if (key.isBlank()) return "None";
        String words=key.toLowerCase(Locale.ROOT).replace('_',' ').replace('-',' ').replace('.',' ');
        return Character.toUpperCase(words.charAt(0))+words.substring(1);
    }
    static String scope(String scope) {return scope.equals("*")?"Global":scope;}
    static String pairs(Map<String,?> values) {
        var result=new StringJoiner(", ");
        new TreeMap<>(values).forEach((key,value)->result.add(title(key)+": "+value));
        return result.length()==0?"All":result.toString();
    }

    private final Config config;
    private final TextComponent.Builder body=Component.text();
    Details(Config config,String heading) {
        this.config=config;
        body.append(config.text("details-title",heading));
    }
    Details add(String label,Object value) {
        if (value==null || value instanceof String s && s.isBlank()) return this;
        body.appendNewline().append(config.fragment("details-field",label,value));
        return this;
    }
    Component build() {return body.build();}
}
