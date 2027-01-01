package dev.rive.paper;

import dev.rive.common.Envelope;
import java.net.URI;
import java.util.*;
import java.util.concurrent.*;
import java.util.logging.Logger;
import org.junit.jupiter.api.Test;
import redis.clients.jedis.Jedis;
import static org.junit.jupiter.api.Assertions.*;

class RedisIT {
    @Test void verifiedDeliveryAndDuplicateSuppression() throws Exception {
        URI redis=URI.create(Objects.requireNonNull(System.getenv("RIVE_REDIS_URL")));
        if (!"127.0.0.1".equals(redis.getHost()) || redis.getPort()!=26379 || redis.getUserInfo()==null)
            throw new IllegalArgumentException("Expected isolated Redis on 127.0.0.1 port 26379");
        String channel="rive-test-"+UUID.randomUUID();
        var first=new LinkedBlockingQueue<Envelope.Message>();
        var second=new LinkedBlockingQueue<Envelope.Message>();
        var logger=Logger.getAnonymousLogger();
        try (var sender=new RedisBus("hub",channel,logger,first::add);
             var receiver=new RedisBus("game",channel,logger,second::add,1000);
             var client=new Jedis(redis,3000)) {
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(12);
            while (client.pubsubNumSub(channel).getOrDefault(channel,0L)<2) {
                if (System.nanoTime()>=deadline) fail("Subscription timeout");
                Thread.sleep(100);
            }
            while (receiver.heartbeatReplies()==0) {
                if (System.nanoTime()>=deadline) fail("No subscription PONG");
                Thread.sleep(100);
            }
            sender.send("broadcast","network test");
            var delivered=second.poll(5,TimeUnit.SECONDS);
            assertNotNull(delivered);
            assertEquals("hub",delivered.source());
            assertEquals("network test",delivered.body());
            assertTrue(first.isEmpty());
            var target=UUID.randomUUID();
            sender.sendPolicy("grant.revoke",target.toString());
            var account=Objects.requireNonNull(second.poll(5,TimeUnit.SECONDS));
            assertEquals("policy",account.type());
            var changes=new ArrayList<Set<UUID>>();
            RedisBus.receivePolicy(account.body(),changes::add,()->fail("Expected one account"));
            assertEquals(List.of(Set.of(target)),changes);
            sender.sendPolicy("permission.panel","editor");
            var graph=Objects.requireNonNull(second.poll(5,TimeUnit.SECONDS));
            assertEquals("policy",graph.type());
            var reloads=new ArrayList<String>();
            for (String body:List.of(graph.body(),target.toString(),"account invalid"))
                RedisBus.receivePolicy(body,ids->fail("Expected full refresh"),()->reloads.add(body));
            assertEquals(3,reloads.size());
            var envelope=new Envelope(System.getenv("RIVE_REDIS_KEY"));
            var frame=envelope.sign(new Envelope.Message(UUID.randomUUID(),System.currentTimeMillis(),"third","policy","change"));
            client.publish(channel,"invalid");
            client.publish(channel,frame);
            client.publish(channel,frame);
            assertEquals("change",Objects.requireNonNull(first.poll(5,TimeUnit.SECONDS)).body());
            assertEquals("change",Objects.requireNonNull(second.poll(5,TimeUnit.SECONDS)).body());
            assertNull(second.poll(350,TimeUnit.MILLISECONDS));
            assertTrue(first.isEmpty());

            // Drop only our own listener socket. The subscription loop must recover without a server restart.
            receiver.disconnectListener();
            long reconnectBy=System.nanoTime()+TimeUnit.SECONDS.toNanos(12);
            boolean disconnected=false;
            while (System.nanoTime()<reconnectBy) {
                long count=client.pubsubNumSub(channel).getOrDefault(channel,0L);
                if (count<2) disconnected=true;
                if (disconnected && count==2) break;
                Thread.sleep(80);
            }
            assertTrue(disconnected);
            sender.send("broadcast","reconnected");
            assertEquals("reconnected",Objects.requireNonNull(second.poll(4,TimeUnit.SECONDS)).body());
        }
    }
}
