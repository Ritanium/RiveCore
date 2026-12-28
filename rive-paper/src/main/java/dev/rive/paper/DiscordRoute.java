package dev.rive.paper;

import com.google.gson.*;
import dev.rive.api.RiveAPI.Change;
import java.net.URI;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Fixed Discord endpoints only. Never put destination credentials in messages, logs or exceptions. */
final class DiscordRoute {
    private final URI endpoint;
    private final String token;
    private final Set<String> events;
    private final List<String> fields;
    private final String title,description;
    private final int color;
    private long retryAt;

    DiscordRoute(String type,String secret,String channel,Collection<String> events,int color,
                 String title,String description,List<String> fields) {
        if (secret==null || events.isEmpty() || color<0 || color>0xffffff ||
                title.isBlank() || title.length()>200 || description.length()>1000 ||
                !Set.of("server","action","subject","correlation").containsAll(fields)) throw invalid();
        if (type.equals("webhook") && secret.matches("https://discord[.]com/api/webhooks/[0-9]{16,20}/[A-Za-z0-9._-]{24,256}")) {
            endpoint=URI.create(secret);
            token=null;
        } else if (type.equals("bot") && secret.matches("[a-zA-Z0-9._-]{24,256}") && channel.matches("[0-9]{16,20}")) {
            endpoint=URI.create("https://discord.com/api/v10/channels/"+channel+"/messages");
            token=secret;
        } else throw invalid();
        this.events=Set.copyOf(events);
        this.color=color;
        this.title=title;
        this.description=description;
        this.fields=fields.stream().distinct().toList();
    }
    private static IllegalArgumentException invalid() {return new IllegalArgumentException("discord");}
    boolean accepts(String event) {return events.contains(event);}
    private static String render(String text,Change event) {
        return text.replace("{event}",event.action()).replace("{server}",event.server())
                .replace("{correlation}",event.correlation().toString());
    }
    String payload(Change event) {
        var root=new JsonObject();
        var mentions=new JsonObject();
        mentions.add("parse",new JsonArray());
        root.add("allowed_mentions",mentions);
        var embed=new JsonObject();
        String heading=render(title,event),body=render(description,event);
        if (event.action().equals("staffchat")) body=event.subject();
        if (heading.length()>256 || body.length()>4096) throw invalid();
        embed.addProperty("title",heading);
        if (!body.isBlank()) embed.addProperty("description",body);
        embed.addProperty("color",color);
        var entries=new JsonArray();
        for (String key:fields) {
            String value=switch(key) {
                case "server" -> event.server();
                case "action" -> event.action();
                case "subject" -> event.subject().matches("[a-f0-9-]{36}")?event.subject():"";
                default -> event.correlation().toString();
            };
            if (value.isEmpty()) continue;
            var field=new JsonObject();
            field.addProperty("name",key);
            field.addProperty("value",value);
            field.addProperty("inline",true);
            entries.add(field);
        }
        if (!entries.isEmpty()) embed.add("fields",entries);
        var embeds=new JsonArray();
        embeds.add(embed);
        root.add("embeds",embeds);
        return root.toString();
    }
    HttpRequest request(Change event) {
        var request=HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(5))
                .header("Content-Type","application/json");
        if (token!=null) request.header("Authorization","Bot "+token);
        return request.POST(HttpRequest.BodyPublishers.ofString(payload(event))).build();
    }
    boolean paused(long now) {return retryAt>now;}
    long resumeAt() {return retryAt;}
    void pause(long now,String seconds) {
        long delay;
        try {delay=Long.parseLong(seconds);} catch (NumberFormatException ex) {delay=60;}
        retryAt=now+TimeUnit.SECONDS.toMillis(Math.clamp(delay,1,86400));
    }
}
