package dev.rive.web;

import dev.rive.storage.*;
import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.security.*;
import java.security.spec.X509EncodedKeySpec;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.logging.Logger;
import jakarta.servlet.http.*;
import org.springframework.stereotype.Component;
import tools.jackson.databind.*;
import tools.jackson.databind.json.JsonMapper;
import static dev.rive.storage.DiscordAccounts.snowflake;

@Component
final class DiscordEndpoint implements AutoCloseable {
    private static final int LIMIT=32768;
    private static final Logger LOG=Logger.getLogger("RiveDiscord");
    private final JsonMapper mapper=JsonMapper.builder().build();
    private final Database db;
    private final PublicKey key;
    private final String application,guild,channel,bot;
    private final Map<String,String> roles=new HashMap<>();
    private final ExecutorService worker=new ThreadPoolExecutor(1,1,1,TimeUnit.MINUTES,new ArrayBlockingQueue<>(16),
            Thread.ofPlatform().daemon(true).name("rive-roles-",0).factory());
    private final HttpClient http;
    @org.springframework.beans.factory.annotation.Autowired
    DiscordEndpoint(Database db) throws GeneralSecurityException {this(db,System.getenv());}
    DiscordEndpoint(Database db,Map<String,String> env) throws GeneralSecurityException {
        this.db=db;
        if (!"true".equals(env.get("RIVE_DISCORD_INTERACTIONS"))) {
            key=null;
            application=guild=channel=bot="";
            http=null;
            return;
        }
        application=snowflake(env.get("RIVE_DISCORD_APPLICATION"));
        guild=snowflake(env.get("RIVE_DISCORD_GUILD"));
        channel=snowflake(env.get("RIVE_DISCORD_CHANNEL"));
        String hex=env.getOrDefault("RIVE_DISCORD_PUBLIC_KEY","");
        if (!hex.matches("[a-fA-F0-9]{64}")) throw new IllegalArgumentException("discord");
        // RFC 8410 SubjectPublicKeyInfo for the application's raw Ed25519 public key.
        key=KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(
                HexFormat.of().parseHex("302a300506032b6570032100"+hex)));
        bot=env.getOrDefault("RIVE_DISCORD_BOT","");
        String mapping=env.getOrDefault("RIVE_DISCORD_ROLES","");
        if (!mapping.isEmpty()) {
            if (!bot.matches("[A-Za-z0-9._-]{24,256}")) throw new IllegalArgumentException("discord");
            for (String pair:mapping.split(",",-1)) {
                String[] parts=pair.split("=",-1);
                if (parts.length!=2 || roles.size()>=5 || roles.containsValue(parts[1]) || guild.equals(parts[1])
                        || roles.put(dev.rive.common.Inputs.name(parts[0]),snowflake(parts[1]))!=null)
                    throw new IllegalArgumentException("discord");
            }
        }
        http=roles.isEmpty()?null:HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    }
    private boolean authentic(String timestamp,String signature,byte[] body) {
        if (timestamp==null || signature==null || !timestamp.matches("[0-9]{10}") ||
                !signature.matches("[0-9a-fA-F]{128}") || Math.abs(Instant.now().getEpochSecond()-Long.parseLong(timestamp))>60)
            return false;
        try {
            var verifier=Signature.getInstance("Ed25519");
            verifier.initVerify(key);
            verifier.update(timestamp.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            verifier.update(body);
            return verifier.verify(HexFormat.of().parseHex(signature));
        } catch (GeneralSecurityException ex) {return false;}
    }
    void handle(HttpServletRequest req,HttpServletResponse res) throws IOException {
        if (key==null || !"POST".equals(req.getMethod())) {res.setStatus(404);return;}
        if (req.getContentLengthLong()>LIMIT) {res.setStatus(413);return;}
        byte[] body=req.getInputStream().readNBytes(LIMIT+1);
        if (body.length>LIMIT) {res.setStatus(413);return;}
        if (!authentic(req.getHeader("X-Signature-Timestamp"),req.getHeader("X-Signature-Ed25519"),body)) {
            res.setStatus(401);
            return;
        }
        res.setContentType("application/json");
        try {
            var root=mapper.readTree(body);
            if (!application.equals(root.path("application_id").asString(""))) throw new SecurityException();
            if (root.path("type").asInt(0)==1) {
                res.getOutputStream().write(mapper.writeValueAsBytes(Map.of("type",1)));
                return;
            }
            var data=root.path("data");
            if (root.path("type").asInt(0)!=2 || !"rive".equals(data.path("name").asString("")) ||
                    !guild.equals(root.path("guild_id").asString("")) || !channel.equals(root.path("channel_id").asString("")))
                throw new SecurityException();
            var member=root.path("member");
            String user=snowflake(member.path("user").path("id").asString(""));
            Set<String> current=new HashSet<>();
            if (!member.path("roles").isArray()) throw new SecurityException();
            for (var role:member.path("roles")) current.add(snowflake(role.asString("")));
            var options=new HashMap<String,String>();
            for (var option:data.path("options")) {
                String name=option.path("name").asString("");
                if (!Set.of("action","input").contains(name) || !option.path("value").isString() ||
                        options.put(name,option.path("value").asString())!=null) throw new SecurityException();
            }
            var accounts=new DiscordAccounts(db,guild);
            var result=accounts.dispatch(root.path("id").asString(""),user,
                    options.getOrDefault("action",""),options.getOrDefault("input",""),roles,current).get(2,TimeUnit.SECONDS);
            if (result.batch()!=null) worker.execute(()->sync(accounts,result.batch()));
            reply(res,result.message());
        } catch (RejectedExecutionException ex) {
            reply(res,"The role queue is full. Try again later.");
        } catch (TimeoutException ex) {
            reply(res,"Timed out. Check the account or pending action before trying again.");
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            res.setStatus(503);
        } catch (ExecutionException | RuntimeException ex) {
            reply(res,"Request denied, invalid or expired. Check the account link and permissions.");
        }
    }
    private void reply(HttpServletResponse res,String message) throws IOException {
        res.getOutputStream().write(mapper.writeValueAsBytes(Map.of("type",4,"data",
                Map.of("flags",64,"content",message,"allowed_mentions",Map.of("parse",List.of())))));
    }
    private void sync(DiscordAccounts accounts,DiscordAccounts.RoleBatch batch) {
        for (var role:batch.changes()) {
            try {
                if (!accounts.current(batch,role,roles).get(2,TimeUnit.SECONDS)) {
                    LOG.warning("Discarded a stale Discord role update");
                    return;
                }
                var endpoint=URI.create("https://discord.com/api/v10/guilds/"+guild+"/members/"+batch.discord()+"/roles/"+role.id());
                var request=HttpRequest.newBuilder(endpoint).header("Authorization","Bot "+bot)
                        .method(role.add()?"PUT":"DELETE",HttpRequest.BodyPublishers.noBody())
                        .timeout(Duration.ofSeconds(5)).build();
                int status=http.send(request,HttpResponse.BodyHandlers.discarding()).statusCode();
                if (status!=204) {LOG.warning("Discord role update failed with status "+status);return;}
            } catch (InterruptedException ex) {Thread.currentThread().interrupt();return;}
            catch (IOException | RuntimeException | TimeoutException | ExecutionException ex) {LOG.warning("Discord role update failed");return;}
        }
    }
    @Override public void close() {
        worker.shutdownNow();
        if (http!=null) http.shutdownNow();
    }
}
