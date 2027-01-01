package dev.rive.paper;

import dev.rive.common.Envelope;
import dev.rive.common.Inputs;
import dev.rive.storage.LiveChanges;
import java.net.URI;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import java.util.logging.Logger;
import redis.clients.jedis.*;

final class RedisBus implements AutoCloseable {
    private final Logger log;
    private final URI uri;
    private final String channel,server;
    private final Envelope envelope;
    private final ExecutorService io=new ThreadPoolExecutor(2,2,0,TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(512),Thread.ofPlatform().daemon(true).name("rive-redis-",0).factory());
    private final JedisPubSub listener;
    private volatile boolean stopped;
    private volatile Jedis subscription;
    RedisBus(String server,String channel,Logger log,Consumer<Envelope.Message> consumer) {
        this.server=server;
        this.log=log;
        this.channel=channel;
        uri=URI.create(Objects.requireNonNull(System.getenv("RIVE_REDIS_URL")));
        if (!"rediss".equals(uri.getScheme()) && !("redis".equals(uri.getScheme()) &&
                Set.of("localhost","127.0.0.1").contains(uri.getHost()))) throw new IllegalArgumentException("redis");
        envelope=new Envelope(System.getenv("RIVE_REDIS_KEY"));
        listener=new JedisPubSub() {
            @Override public void onMessage(String topic,String frame) {
                if (topic.equals(channel)) envelope.verify(frame,System.currentTimeMillis())
                        .filter(m->!server.equals(m.source())).ifPresent(consumer);
            }
        };
        io.execute(()->{
            int delay=1;
            while(!stopped) {
                try(var connection=new Jedis(uri,3000)) {
                    subscription=connection;
                    connection.subscribe(listener,channel);
                } catch (RuntimeException ex) {
                    if (!stopped) log.warning("Redis subscription disconnected. Retrying.");
                } finally { subscription=null; }
                if (stopped) break;
                try {Thread.sleep(delay*1000L);}
                catch (InterruptedException ex) {Thread.currentThread().interrupt();return;}
                delay=Math.min(delay*2,30);
            }
        });
    }
    void sendPolicy(String action,String subject) {
        if (LiveChanges.accountAction(action)) send("policy","account "+subject);
        else if (LiveChanges.graphAction(action)) send("policy","graph");
    }
    static void receivePolicy(String body,Consumer<Set<UUID>> refresh,Runnable reload) {
        if (body.startsWith("account ")) {
            UUID id;
            try {id=UUID.fromString(Inputs.accountId(body.substring(8)));}
            catch (IllegalArgumentException malformed) {reload.run();return;}
            refresh.accept(Set.of(id));
        } else reload.run(); // Legacy policy frames carry an untyped subject.
    }
    void send(String type,String body) {
        if (stopped) return;
        var frame=envelope.sign(new Envelope.Message(UUID.randomUUID(),System.currentTimeMillis(),server,type,body));
        try {
            io.execute(()->{
                for (int n=1;n<=3 && !stopped;n++) {
                    try(var client=new Jedis(uri,3000)) {client.publish(channel,frame);return;}
                    catch (RuntimeException ex) {
                        if (n==3) log.warning("Redis publication failed");
                        else try {Thread.sleep(n*250L);} catch(InterruptedException interrupted) {Thread.currentThread().interrupt();return;}
                    }
                }
            });
        } catch (RejectedExecutionException e) {log.warning("Redis queue saturated");}
    }
    void disconnectListener() {
        var client=subscription;
        if (client!=null) client.close();
    }
    @Override public void close() {
        stopped=true;
        io.shutdownNow();
        Thread.ofPlatform().daemon(true).start(this::disconnectListener);
    }
}
