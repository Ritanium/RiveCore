package dev.rive.paper;

import com.google.gson.*;
import dev.rive.api.RiveAPI.Change;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DiscordRouteTest {
    private final String secret=UUID.randomUUID().toString();
    private final String channel="123456789012345678";
    private final Change event=new Change(UUID.randomUUID(),"grant.create",UUID.randomUUID().toString(),1,"hub");
    private DiscordRoute route(String type,String credential,List<String> fields) {
        return new DiscordRoute(type,credential,channel,List.of(event.action()),123,"Review {event}",
                "Quoted \"{server}\" and @everyone",fields);
    }
    @Test void isolatesSecretsAndDisablesMentions() {
        var route=route("bot",secret,List.of("correlation"));
        assertTrue(route.accepts("grant.create"));
        assertFalse(route.accepts("staff.join"));
        var request=route.request(event);
        assertEquals("https://discord.com/api/v10/channels/"+channel+"/messages",request.uri().toString());
        assertEquals("Bot "+secret,request.headers().firstValue("Authorization").orElseThrow());
        String payload=route.payload(event);
        assertFalse(payload.contains(secret));
        assertFalse(payload.contains(event.subject()));
        var data=JsonParser.parseString(payload).getAsJsonObject();
        assertTrue(data.getAsJsonObject("allowed_mentions").getAsJsonArray("parse").isEmpty());
        assertEquals("Review grant.create",data.getAsJsonArray("embeds").get(0).getAsJsonObject().get("title").getAsString());
    }
    @Test void restrictsWebhookAndExplicitSubject() {
        String url="https://discord.com/api/webhooks/"+channel+"/"+secret;
        var route=route("webhook",url,List.of("subject"));
        assertTrue(route.request(event).headers().firstValue("Authorization").isEmpty());
        assertTrue(route.payload(event).contains(event.subject()));
        assertFalse(route.payload(event).contains(secret));
        assertFalse(route.payload(new Change(UUID.randomUUID(),"grant.create","sensitive",1,"hub")).contains("sensitive"));
        for (String value:List.of(url+"?redirect",url.replace("discord.com","discord.com.example.org"),url.replace("https","http"))) {
            var error=assertThrows(IllegalArgumentException.class,()->route("webhook",value,List.of()));
            assertFalse(error.toString().contains(secret));
        }
        assertThrows(IllegalArgumentException.class,()->route("bot",secret,List.of("address")));
        route.pause(1000,"90");
        assertTrue(route.paused(90999));
        assertFalse(route.paused(91000));
    }
}
