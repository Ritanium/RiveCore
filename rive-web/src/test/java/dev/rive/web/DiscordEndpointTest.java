package dev.rive.web;

import dev.rive.common.*;
import dev.rive.storage.*;
import java.security.*;
import java.time.Instant;
import java.util.*;
import java.util.logging.Logger;
import org.junit.jupiter.api.*;
import org.springframework.mock.web.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class DiscordEndpointTest {
    private final String guild="111111111111111111",app="222222222222222222",user="333333333333333333",channel="444444444444444444";
    private Database db;
    private DiscordEndpoint endpoint;
    private KeyPair keys;
    private final Actor player=new Actor(UUID.randomUUID().toString(),"Member");
    private DiscordAccounts accounts;
    private Access access;
    @BeforeEach void open() throws Exception {
        db=new Database(new Settings("hub","jdbc:sqlite::memory:","","",1),Logger.getAnonymousLogger());
        db.open().join();
        access=new Access(db,List.of());
        access.seed(Map.of("default",0,"vip",5),List.of("rivecore.command.discord","rivecore.staff.chat","rivecore.command.serverstatus","rivecore.discord.roles")).join();
        keys=KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        byte[] encoded=keys.getPublic().getEncoded();
        endpoint=new DiscordEndpoint(db,Map.of("RIVE_DISCORD_INTERACTIONS","true","RIVE_DISCORD_APPLICATION",app,
                "RIVE_DISCORD_GUILD",guild,"RIVE_DISCORD_CHANNEL",channel,
                "RIVE_DISCORD_PUBLIC_KEY",HexFormat.of().formatHex(encoded,encoded.length-32,encoded.length)));
        accounts=new DiscordAccounts(db,guild);
    }
    @AfterEach void close() {if (endpoint!=null) endpoint.close();db.close();}
    private MockHttpServletResponse post(String body,long age,boolean tamper) throws Exception {
        var request=new MockHttpServletRequest("POST","/discord/interactions");
        request.setSecure(true);
        var signer=Signature.getInstance("Ed25519");
        signer.initSign(keys.getPrivate());
        String timestamp=String.valueOf(Instant.now().getEpochSecond()-age);
        signer.update((timestamp+body).getBytes(UTF_8));
        request.addHeader("X-Signature-Timestamp",timestamp);
        request.addHeader("X-Signature-Ed25519",HexFormat.of().formatHex(signer.sign()));
        request.setContent((tamper?body+" ":body).getBytes(UTF_8));
        var response=new MockHttpServletResponse();
        var chain=new MockFilterChain();
        new AccessFilter(new Editor(db),endpoint).doFilter(request,response,chain);
        assertNull(chain.getRequest());
        return response;
    }
    private String command(String action,String input,int id) {
        return """
                {"application_id":"%s","guild_id":"%s","channel_id":"%s","id":"9000000000000000%d","type":2,
                 "member":{"user":{"id":"%s"},"roles":[]},
                 "data":{"name":"rive","options":[{"name":"action","value":"%s"},{"name":"input","value":"%s"}]}}
                """.formatted(app,guild,channel,id,user,action,input);
    }
    @Test void checksSignatureFreshnessAndScopeBeforeLinking() throws Exception {
        String ping="{\"type\":1,\"application_id\":\""+app+"\"}";
        assertEquals(401,post(ping,0,true).getStatus());
        assertEquals(401,post(ping,90,false).getStatus());
        assertEquals("{\"type\":1}",post(ping,0,false).getContentAsString());
        String secret=accounts.begin(player,user).join();
        String link=command("link",secret,1);
        assertTrue(post(link.replace(user,channel),0,false).getContentAsString().contains("denied"));
        assertTrue(post(link.replace(guild,channel),0,false).getContentAsString().contains("denied"));
        assertTrue(post(link.replace(channel,guild),0,false).getContentAsString().contains("denied"));
        assertTrue(post(link,0,false).getContentAsString().contains("Account linked"));
        assertTrue(post(link,0,false).getContentAsString().contains("denied"));
        String status=command("status","",2);
        assertTrue(post(status,0,false).getContentAsString().contains("No fresh"));
        assertTrue(post(status,0,false).getContentAsString().contains("denied"));
        assertTrue(db.read(tx->tx.rows("SELECT new_value FROM audit_logs",r->r.getString(1))).join()
                .stream().noneMatch(s->s.contains(secret)));
    }
    @Test void statusUsesTheExpiryPublishedByTheBackend() throws Exception {
        post(command("link",accounts.begin(player,user).join(),1),0,false);
        var older=java.time.Clock.fixed(Instant.now().minusSeconds(80),java.time.ZoneOffset.UTC);
        new NetworkPresence(db,older,60).heartbeat(100,20,Set.of()).join();
        assertTrue(post(command("status","",2),0,false).getContentAsString().contains("hub 0/100"));
        new NetworkPresence(db,older,5).heartbeat(100,20,Set.of()).join();
        assertTrue(post(command("status","",3),0,false).getContentAsString().contains("No fresh"));
    }
    @Test void queuedAssignmentsExpireAndRequireTheSameLinkAndBothPermissions() throws Exception {
        post(command("link",accounts.begin(player,user).join(),1),0,false);
        var mapping=Map.of("vip",app);
        var id=UUID.fromString(player.id());
        var grant=access.issue(Actor.CONSOLE,id,"vip",0,Long.MAX_VALUE,"hub","fixture").join();
        var batch=accounts.dispatch("90000000000000006",user,"roles","",mapping,Set.of()).join().batch();
        var add=batch.changes().getFirst();
        assertTrue(add.add());
        assertTrue(accounts.current(batch,add,mapping).join());
        assertFalse(accounts.current(batch,add,Map.of("vip",channel)).join());
        assertFalse(accounts.current(batch,new DiscordAccounts.Role(app,false),mapping).join());
        assertFalse(accounts.current(new DiscordAccounts.RoleBatch(guild,user,player.id(),"hub",
                batch.linked(),1,batch.changes()),add,mapping).join());
        for (var permission:List.of("rivecore.command.discord","rivecore.discord.roles")) {
            access.set(Actor.CONSOLE,"user",player.id(),permission,false,Map.of(),Long.MAX_VALUE).join();
            assertFalse(accounts.current(batch,add,mapping).join());
            access.set(Actor.CONSOLE,"user",player.id(),permission,true,Map.of(),Long.MAX_VALUE).join();
            assertTrue(accounts.current(batch,add,mapping).join());
        }
        access.revoke(Actor.CONSOLE,id,grant,"fixture").join();
        assertFalse(accounts.current(batch,add,mapping).join());
        access.issue(Actor.CONSOLE,id,"vip",0,Long.MAX_VALUE,"*","fixture").join();
        assertTrue(accounts.current(batch,add,mapping).join());
        accounts.unlink(player).join();
        assertFalse(accounts.current(batch,add,mapping).join());
        post(command("link",accounts.begin(player,user).join(),7),0,false);
        assertFalse(accounts.current(batch,add,mapping).join());
    }
    @Test void queuedRemovalChecksTheOriginalBackendAndNewGrants() throws Exception {
        post(command("link",accounts.begin(player,user).join(),1),0,false);
        var mapping=Map.of("vip",app);
        var id=UUID.fromString(player.id());
        access.issue(Actor.CONSOLE,id,"vip",0,Long.MAX_VALUE,"arena","other backend").join();
        var batch=accounts.dispatch("90000000000000008",user,"roles","",mapping,Set.of(app)).join().batch();
        var remove=batch.changes().getFirst();
        assertFalse(remove.add());
        assertTrue(accounts.current(batch,remove,mapping).join());
        access.issue(Actor.CONSOLE,id,"vip",0,Long.MAX_VALUE,"hub","current backend").join();
        assertFalse(accounts.current(batch,remove,mapping).join());
    }
    @Test void requiresConfirmationAndInvalidatesOnUnlink() throws Exception {
        post(command("link",accounts.begin(player,user).join(),1),0,false);
        assertTrue(post(command("warn",UUID.randomUUID()+" test",2),0,false).getContentAsString().contains("denied"));
        assertTrue(post(command("staffchat","hello",3),0,false).getContentAsString().contains("confirm"));
        UUID id=UUID.fromString(player.id());
        var request=accounts.pending(id).join().getFirst();
        assertTrue(accounts.pending(UUID.randomUUID()).join().isEmpty());
        assertTrue(accounts.accept(player,request).join());
        assertThrows(java.util.concurrent.CompletionException.class,()->accounts.accept(player,request).join());
        access.issue(Actor.CONSOLE,id,"vip",0,Long.MAX_VALUE,"hub","fixture").join();
        var reply=accounts.dispatch("90000000000000004",user,"roles","",Map.of("vip",app,"staff",channel),Set.of(channel)).join();
        assertEquals(Set.of(new DiscordAccounts.Role(app,true),new DiscordAccounts.Role(channel,false)),Set.copyOf(reply.roles()));
        post(command("staffchat","other",5),0,false);
        var stale=accounts.pending(id).join().getFirst();
        accounts.unlink(player).join();
        assertThrows(java.util.concurrent.CompletionException.class,()->accounts.accept(player,stale).join());
        assertTrue(accounts.pending(id).join().isEmpty());
    }
}
