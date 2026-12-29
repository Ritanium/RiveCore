package dev.rive.storage;

import dev.rive.common.*;
import dev.rive.storage.Database.Delta;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import static java.nio.charset.StandardCharsets.US_ASCII;

/** One guild and one originating backend per player. No Discord role grants Minecraft access. */
public final class DiscordAccounts {
    public record Request(String id,UUID player,String discord,String command,String arguments,long expires) {}
    public record Role(String id,boolean add) {}
    public record RoleBatch(String guild,String discord,String player,String server,long linked,long expires,List<Role> changes) {
        public RoleBatch {changes=List.copyOf(changes);}
    }
    public record Reply(String message,RoleBatch batch) {
        Reply(String message) {this(message,null);}
        public List<Role> roles() {return batch==null?List.of():batch.changes();}
    }
    private static final SecureRandom RANDOM=new SecureRandom();
    private final Database db;
    private final String guild;
    public DiscordAccounts(Database db,String guild) {
        this.db=db;
        this.guild=snowflake(guild);
    }
    public static String snowflake(String id) {
        if (id==null || !id.matches("[1-9][0-9]{15,19}")) throw new IllegalArgumentException("discord");
        return id;
    }
    private static String digest(String code) {
        if (!code.matches("[a-f0-9]{32}")) throw new IllegalArgumentException("invalid");
        try {return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(code.getBytes(US_ASCII)));}
        catch (NoSuchAlgorithmException e) {throw new IllegalStateException(e);}
    }
    public CompletableFuture<String> begin(Actor actor,String discord) {
        if (actor.console()) throw new SecurityException();
        snowflake(discord);
        byte[] random=new byte[16];
        RANDOM.nextBytes(random);
        String code=HexFormat.of().formatHex(random);
        return db.change(actor,actor.id(),"discord.begin","",tx->{
            long now=System.currentTimeMillis();
            if (tx.first("SELECT 1 FROM discord_links WHERE player=? OR (guild_id=? AND discord_id=?)",
                    r->true,actor.id(),guild,discord).isPresent()) throw new IllegalArgumentException("conflict");
            tx.update("DELETE FROM discord_pending WHERE player=? OR expires<=?",actor.id(),now);
            tx.update("INSERT INTO discord_pending VALUES (?,?,?,?,?,?)",actor.id(),guild,discord,db.server(),digest(code),now+90000);
            return new Delta<>(code,"","pending");
        });
    }
    public CompletableFuture<Boolean> unlink(Actor actor) {
        if (actor.console()) throw new SecurityException();
        return db.change(actor,actor.id(),"discord.unlink","",tx->{
            tx.update("DELETE FROM discord_pending WHERE player=?",actor.id());
            tx.update("DELETE FROM discord_requests WHERE player=?",actor.id());
            int count=tx.update("DELETE FROM discord_links WHERE player=?",actor.id());
            return new Delta<>(count!=0,"","unlinked");
        });
    }
    private static void require(Policy policy,String node) {
        if (!policy.check("rivecore."+node).allowed()) throw new SecurityException();
    }
    private void receipt(Sql tx,String interaction,long now) throws SQLException {
        tx.update("DELETE FROM discord_receipts WHERE expires<=?",now);
        if (tx.first("SELECT 1 FROM discord_receipts WHERE interaction_id=?",r->true,interaction).isPresent())
            throw new SecurityException();
        tx.update("INSERT INTO discord_receipts VALUES (?,?)",interaction,now+180000);
    }
    private record Link(String player,String server,long linked) {}
    private static boolean granted(Policy.Account account,String rank,String server,long now) {
        return account.grants().stream().anyMatch(g->g.rank().equals(rank) && g.status(now).equals("active")
                && (g.scope().equals("*") || g.scope().equals(server)));
    }
    /** Re-read authority on the delivery worker immediately before each HTTP operation. */
    public CompletableFuture<Boolean> current(RoleBatch batch,Role role,Map<String,String> mapping) {
        if (!guild.equals(batch.guild) || !batch.changes.contains(role)) return CompletableFuture.completedFuture(false);
        var rank=mapping.entrySet().stream().filter(e->role.id.equals(e.getValue())).map(Map.Entry::getKey).findFirst();
        if (rank.isEmpty()) return CompletableFuture.completedFuture(false);
        return db.read(tx->{
            if (System.currentTimeMillis()>=batch.expires) return false;
            var account=Access.load(tx,UUID.fromString(batch.player),Access.graph(tx));
            boolean linked=tx.first("SELECT 1 FROM discord_links WHERE guild_id=? AND discord_id=? AND player=? AND server_name=? AND linked=?",
                    r->true,guild,batch.discord,batch.player,batch.server,batch.linked).isPresent();
            long now=System.currentTimeMillis();
            if (!linked || now>=batch.expires) return false;
            var policy=account.at(Map.of("server",batch.server),now);
            return policy.check("rivecore.command.discord").allowed() && policy.check("rivecore.discord.roles").allowed()
                    && role.add==granted(account,rank.get(),batch.server,now);
        });
    }
    public CompletableFuture<Reply> dispatch(String interaction,String discord,String operation,String input,
                                               Map<String,String> mappedRoles,Set<String> currentRoles) {
        snowflake(interaction);
        snowflake(discord);
        if (!Set.of("link","status","lookup","roles","staffchat","warn","tempban","tempmute").contains(operation))
            throw new IllegalArgumentException("invalid");
        if (!input.isEmpty()) Inputs.text(input);
        boolean linking=operation.equals("link");
        String hash=linking?digest(input):"";
        return db.read(tx->lookup(tx,discord,hash)).thenCompose(link->{
            var actor=new Actor(link.player,"Discord");
            var journal=db.new Journal(link.server,tx->{
                if (!link.equals(lookup(tx,discord,hash))) throw new SecurityException();
                return null;
            });
            return journal.change(actor,link.player,"discord."+operation,"interaction",tx->{
                long now=System.currentTimeMillis();
                receipt(tx,interaction,now);
                var account=Access.load(tx,UUID.fromString(link.player),Access.graph(tx));
                var policy=account.at(Map.of("server",link.server),now);
                require(policy,"command.discord");
                Reply reply;
                switch(operation) {
                    case "link" -> {
                        tx.update("DELETE FROM discord_pending WHERE player=?",link.player);
                        tx.update("INSERT INTO discord_links VALUES (?,?,?,?,?)",link.player,guild,discord,link.server,now);
                        reply=new Reply("Account linked.");
                    }
                    case "status" -> {
                        require(policy,"command.serverstatus");
                        var servers=tx.rows("SELECT id,online_count,capacity FROM servers WHERE valid_until>? ORDER BY id LIMIT 20",
                                r->r.getString(1)+" "+r.getInt(2)+"/"+r.getInt(3),now);
                        reply=new Reply(servers.isEmpty()?"No fresh server data.":String.join("\n",servers));
                    }
                    case "lookup" -> {
                        require(policy,"command.profile");
                        require(policy,"command.profile.others");
                        var player=UUID.fromString(input);
                        reply=new Reply(tx.first("SELECT username,id FROM players WHERE id=?",r->r.getString(1)+" · "+r.getString(2),player)
                                .orElse("Unknown player."));
                    }
                    case "roles" -> {
                        require(policy,"discord.roles");
                        if (mappedRoles.isEmpty()) throw new SecurityException();
                        var changes=new ArrayList<Role>();
                        mappedRoles.forEach((rank,id)->{
                            boolean present=granted(account,rank,link.server,now);
                            if (present!=currentRoles.contains(id)) changes.add(new Role(id,present));
                        });
                        reply=changes.isEmpty()?new Reply("Roles already match."):new Reply("Role update queued.",
                                new RoleBatch(guild,discord,link.player,link.server,link.linked,now+30000,changes));
                    }
                    default -> {
                        if (operation.equals("staffchat")) {
                            require(policy,"staff.chat");
                            Inputs.text(input);
                        } else {
                            require(policy,"discord.moderate");
                            require(policy,"punishment."+operation.replaceFirst("^temp",""));
                            boolean timed=operation.startsWith("temp");
                            String[] parts=input.split(" ",timed?3:2);
                            if (parts.length!=(timed?3:2) || !UUID.fromString(parts[0]).toString().equals(parts[0]))
                                throw new IllegalArgumentException("invalid");
                            if (timed && Inputs.until(parts[1],now)>now+30L*86400000) throw new IllegalArgumentException("duration");
                            if (!Inputs.text(parts[parts.length-1]).matches("[^#\\s-].*")) throw new IllegalArgumentException("invalid");
                        }
                        tx.update("DELETE FROM discord_requests WHERE expires<=?",now);
                        if (tx.first("SELECT 1 FROM discord_requests WHERE player=?",r->true,link.player).isPresent())
                            throw new IllegalArgumentException("conflict");
                        tx.update("INSERT INTO discord_requests VALUES (?,?,?,?,?,?,?,?)",interaction,link.player,guild,discord,
                                link.server,operation,input,now+30000);
                        reply=new Reply("Run /discord confirm in Minecraft on "+link.server+" within 30 seconds. No action has been applied yet.");
                    }
                }
                return new Delta<>(reply,"",operation);
            });
        });
    }
    private Link lookup(Sql tx,String discord,String hash) throws SQLException {
        if (hash.isEmpty())
            return tx.first("SELECT player,server_name,linked FROM discord_links WHERE guild_id=? AND discord_id=?",
                    r->new Link(r.getString(1),r.getString(2),r.getLong(3)),guild,discord).orElseThrow(SecurityException::new);
        return tx.first("SELECT player,server_name FROM discord_pending WHERE guild_id=? AND discord_id=? AND code_hash=? AND expires>?",
                r->new Link(r.getString(1),r.getString(2),0),guild,discord,hash,System.currentTimeMillis()).orElseThrow(SecurityException::new);
    }
    public CompletableFuture<List<Request>> pending(UUID player) {
        return db.read(tx->tx.rows("SELECT interaction_id,player,discord_id,command_name,arguments,expires FROM discord_requests WHERE guild_id=? AND server_name=? AND player=? AND expires>? ORDER BY expires LIMIT 1",
                r->new Request(r.getString(1),UUID.fromString(r.getString(2)),r.getString(3),r.getString(4),r.getString(5),r.getLong(6)),
                guild,db.server(),player,System.currentTimeMillis()));
    }
    public CompletableFuture<Boolean> accept(Actor actor,Request request) {
        if (!request.player.toString().equals(actor.id())) throw new SecurityException();
        return db.change(actor,actor.id(),"discord.confirm",request.command,tx->{
            var current=lookup(tx,request.discord,"");
            if (!current.player.equals(actor.id()) || !current.server.equals(db.server()) ||
                    tx.update("DELETE FROM discord_requests WHERE interaction_id=? AND player=? AND guild_id=? AND discord_id=? AND server_name=? AND command_name=? AND arguments=? AND expires>?",
                            request.id,actor.id(),guild,request.discord,db.server(),request.command,request.arguments,System.currentTimeMillis())!=1)
                throw new SecurityException();
            return new Delta<>(true,"","confirmed");
        });
    }
}
