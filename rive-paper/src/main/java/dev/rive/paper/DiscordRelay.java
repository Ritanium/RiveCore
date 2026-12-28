package dev.rive.paper;

import dev.rive.api.RiveAPI.Change;
import java.io.IOException;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Logger;
import org.bukkit.configuration.ConfigurationSection;

final class DiscordRelay implements AutoCloseable {
    private final Logger logger;
    private final List<DiscordRoute> routes=new ArrayList<>();
    private final HttpClient http;
    private final ThreadPoolExecutor queue=new ThreadPoolExecutor(1,1,10,TimeUnit.SECONDS,new ArrayBlockingQueue<>(100),
            Thread.ofPlatform().daemon(true).name("rive-discord-",0).factory());
    private final AtomicLong lastWarning=new AtomicLong();
    private long globalRetry;

    DiscordRelay(Logger logger,ConfigurationSection config) {
        this.logger=logger;
        var destinations=config.getConfigurationSection("routes");
        if (destinations==null) add(config); // Original single-webhook configuration.
        else {
            for (String key:destinations.getKeys(false)) add(Objects.requireNonNull(destinations.getConfigurationSection(key)));
            if (routes.isEmpty() || routes.size()>10) throw new IllegalArgumentException("discord");
        }
        http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).followRedirects(HttpClient.Redirect.NEVER).build();
    }
    private void add(ConfigurationSection cfg) {
        var variable=cfg.getString("secret","RIVE_DISCORD_WEBHOOK");
        if (!variable.matches("RIVE_DISCORD_[A-Z0-9_]{1,64}")) throw new IllegalArgumentException("discord");
        routes.add(new DiscordRoute(cfg.getString("type","webhook"),System.getenv(variable),cfg.getString("channel",""),
                cfg.getStringList("events"),cfg.getInt("color",2534299),cfg.getString("title","{event}"),
                cfg.getString("message","{server} • {correlation}"),cfg.getStringList("fields")));
    }
    boolean accepts(String event) {return routes.stream().anyMatch(r->r.accepts(event));}
    void publish(Change event) {
        if (!accepts(event.action()) || queue.isShutdown()) return;
        try {
            queue.execute(()->{
                for (var route:routes) if (route.accepts(event.action())) deliver(route,event);
            });
        } catch (RejectedExecutionException ex) {warn("Discord queue full or closing");}
    }
    private void warn(String message) {
        long now=System.currentTimeMillis(),previous=lastWarning.get();
        if (now-previous>30000 && lastWarning.compareAndSet(previous,now)) logger.warning(message);
    }
    private void deliver(DiscordRoute route,Change event) {
        long now=System.currentTimeMillis();
        if (route.paused(now) || globalRetry>now) return;
        try {
            var response=http.send(route.request(event),HttpResponse.BodyHandlers.discarding());
            int status=response.statusCode();
            if (status==429) {
                long received=System.currentTimeMillis();
                route.pause(received,response.headers().firstValue("Retry-After").orElse("60"));
                if (response.headers().firstValue("X-RateLimit-Global").isPresent())
                    globalRetry=route.resumeAt();
            } else if (status==401 || status==403 || status==404) route.pause(now,"600");
            if (status/100!=2) warn("Discord delivery status "+status);
        } catch (InterruptedException e) {Thread.currentThread().interrupt();}
        catch (IOException | RuntimeException e) {warn("Discord delivery failed");}
    }
    @Override public void close() {
        queue.shutdown();
        Thread.ofPlatform().name("rive-discord-close").start(()->{
            try {
                if (!queue.awaitTermination(6,TimeUnit.SECONDS)) queue.shutdownNow();
            } catch (InterruptedException ex) {queue.shutdownNow();Thread.currentThread().interrupt();}
            finally {http.shutdownNow();}
        });
    }
}
