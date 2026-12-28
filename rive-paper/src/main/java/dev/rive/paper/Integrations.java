package dev.rive.paper;

import dev.rive.storage.Editor;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import net.kyori.adventure.text.event.ClickEvent;

final class Integrations implements AutoCloseable {
    private final RiveCore app;
    private final URI origin;
    private final ExecutorService queue=new ThreadPoolExecutor(1,1,10,TimeUnit.SECONDS,new ArrayBlockingQueue<>(100),
            Thread.ofPlatform().daemon(true).name("rive-webhook-",0).factory());
    private HttpClient http;
    Integrations(RiveCore app) {
        this.app=app;
        var web=app.cfg.load("web");
        origin=web.getBoolean("enabled")?URI.create(web.getString("origin","")):null;
        if (origin!=null && (!"https".equals(origin.getScheme()) || origin.getHost()==null || !origin.getPath().isEmpty()
                || origin.getUserInfo()!=null || origin.getFragment()!=null || origin.getQuery()!=null))
            throw new IllegalArgumentException("origin");
        var discord=app.cfg.load("discord");
        if (!discord.getBoolean("enabled")) return;
        var url=URI.create(Objects.requireNonNull(System.getenv("RIVE_DISCORD_WEBHOOK")));
        if (!"https".equals(url.getScheme()) || !"discord.com".equals(url.getHost())
                || !url.getPath().startsWith("/api/webhooks/") || url.getUserInfo()!=null) throw new IllegalArgumentException("webhook");
        var events=Set.copyOf(discord.getStringList("events"));
        int color=discord.getInt("color");
        http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        app.db.subscribe(event->{
            if (!events.contains(event.action())) return;
            String json="""
                    {"allowed_mentions":{"parse":[]},"embeds":[{"title":"%s","description":"%s • %s","color":%d}]}
                    """.formatted(event.action().replaceAll("[^a-zA-Z0-9_.-]",""),event.server(),event.correlation(),color);
            queue.execute(()->{
                try {
                    var request=HttpRequest.newBuilder(url).timeout(Duration.ofSeconds(5))
                            .header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(json)).build();
                    int status=http.send(request,HttpResponse.BodyHandlers.discarding()).statusCode();
                    if (status/100!=2) app.getLogger().warning("Discord status "+status);
                } catch (InterruptedException e) {Thread.currentThread().interrupt();}
                catch (java.io.IOException e) {app.getLogger().warning("Discord delivery failed");}
            });
        });
    }
    boolean enabled() {return origin!=null;}
    void editor(Routes.Call c) {
        c.require("rivecore.admin.editor");
        var p=c.player();
        if (!enabled()) throw new IllegalArgumentException("unavailable");
        c.await(new Editor(app.db).issue(c.actor(),app.cfg.root.getStringList("protected")),token->
                p.sendMessage(app.cfg.text("editor","").clickEvent(ClickEvent.openUrl(origin+"/#"+token))));
    }
    @Override public void close() {
        queue.shutdownNow();
        if (http!=null) http.shutdownNow();
    }
}
