package dev.rive.storage;

import dev.rive.common.*;
import dev.rive.storage.Database.Delta;
import java.util.*;
import java.util.concurrent.*;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.NoSuchAlgorithmException;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;

public final class Editor {
    private static final SecureRandom RANDOM=new SecureRandom();
    private final Database db;
    public Editor(Database db) {this.db=db;}
    public record Session(Actor actor,String server,boolean write,Set<String> protectedIds,long expiry) {
        public Session { protectedIds=Inputs.protectedIds(protectedIds); }
    }
    public record Edit(String kind,String owner,String node,String action,String context,String duration) {
        public Edit {
            if (kind==null || owner==null || node==null || action==null || context==null || duration==null ||
                    kind.length()>6 || owner.length()>48 || node.length()>160 || action.length()>6 ||
                    context.length()>220 || duration.length()>32) throw new IllegalArgumentException("invalid");
        }
    }
    public record Preview(long revision,List<Policy.Rule> rules,Map<String,Set<String>> parents) {}
    private static String token() {
        var bytes=new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
    private static String hash(String secret) {
        if (secret==null || !secret.matches("[a-zA-Z0-9_-]{43}")) throw new SecurityException();
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(secret.getBytes(StandardCharsets.UTF_8))); }
        catch (NoSuchAlgorithmException e) {throw new IllegalStateException(e);}
    }
    private static Session require(Sql tx,String secret,boolean exchange) throws SQLException {
        long now=System.currentTimeMillis();
        var row=tx.first("SELECT * FROM web_sessions WHERE token_hash=? AND expires>? AND single_use=?",
                r->new Session(new Actor(r.getString(2),r.getString(3)),r.getString(6),false,
                        r.getString(7).isEmpty()?Set.of():Set.copyOf(Arrays.asList(r.getString(7).split(",",-1))),r.getLong(4)),hash(secret),now,exchange?1:0)
                .orElseThrow(SecurityException::new);
        var account=Access.load(tx,UUID.fromString(row.actor.id()),Access.graph(tx));
        if (!account.at(Map.of("server",row.server),now).check("rivecore.admin.editor").allowed()) throw new SecurityException();
        boolean root=account.direct().stream().anyMatch(v->v.pattern().equals("rivecore.policy.root") && v.allow()
                && v.context().isEmpty() && v.expiry()==Long.MAX_VALUE);
        return new Session(row.actor,row.server,root,row.protectedIds,row.expiry);
    }
    // A viewer's existing link or token must never acquire root rights on promotion.
    // Retire the affected account's credentials inside the same transaction as the rule change.
    private static final Set<String> SESSION_RULES=Set.of("rivecore.policy.root","rivecore.admin.editor",
            "rivecore.admin.*","rivecore.*","*");
    static void invalidateDirectAccess(Sql tx,String kind,String subject,String node) throws SQLException {
        if (kind.equals("user") && SESSION_RULES.contains(node))
            tx.update("DELETE FROM web_sessions WHERE actor=?",subject);
    }
    public CompletableFuture<Integer> invalidateServerSessions() {
        return db.write(tx->tx.update("DELETE FROM web_sessions WHERE server_name=?",db.server()));
    }
    public CompletableFuture<String> issue(Actor actor,Collection<String> protectedIds) {
        if (actor.console()) throw new SecurityException();
        String protectedList=String.join(",",Inputs.protectedIds(protectedIds));
        String secret=token();
        return db.change(actor,actor.id(),"editor.open","",tx->{
            long now=System.currentTimeMillis();
            tx.update("DELETE FROM web_sessions WHERE actor=? OR expires<=?",actor.id(),now);
            tx.update("INSERT INTO web_sessions VALUES (?,?,?,?,?,?,?)",hash(secret),actor.id(),actor.name(),now+60000,
                    1,db.server(),protectedList);
            require(tx,secret,true);
            return new Delta<>(secret,"","issued");
        });
    }
    public CompletableFuture<String> redeem(String code) {
        return db.write(tx->{
            require(tx,code,true);
            String secret=token();
            if (tx.update("UPDATE web_sessions SET token_hash=?,single_use=0,expires=? WHERE token_hash=? AND single_use=1",
                    hash(secret),System.currentTimeMillis()+600000,hash(code))!=1) throw new SecurityException();
            return secret;
        });
    }
    public CompletableFuture<Session> authorize(String key) {return db.read(tx->require(tx,key,false));}
    public CompletableFuture<Integer> logout(String key) {return db.write(tx->tx.update("DELETE FROM web_sessions WHERE token_hash=?",hash(key)));}
    private long revision(Sql tx) throws SQLException {
        return tx.first("SELECT revision FROM policy_revision WHERE id=1",r->r.getLong(1)).orElseThrow();
    }
    public CompletableFuture<Preview> preview(String kind,String owner) {
        return db.read(tx->{
            long version=revision(tx);
            var graph=Access.graph(tx);
            var rules=switch (kind) {
                case "user" -> Access.load(tx,UUID.fromString(Inputs.accountId(owner)),graph).direct();
                case "rank" -> {
                    var id=graph.get(Inputs.name(owner)).id();
                    yield graph.rules().stream().filter(r->r.owner().equals(id)).toList();
                }
                default -> throw new IllegalArgumentException("invalid");
            };
            return new Preview(version,rules,graph.parents());
        });
    }
    private Database.Journal secured(String key,Session session,String permission) {
        return db.new Journal(session.server,tx->{
            var current=require(tx,key,false);
            if (!current.write || !current.equals(session)) throw new SecurityException();
            if (!permission.isEmpty()) {
                var account=Access.load(tx,UUID.fromString(current.actor.id()),Access.graph(tx));
                if (!account.at(Map.of("server",current.server),System.currentTimeMillis()).check(permission).allowed())
                    throw new SecurityException();
            }
            return null;
        });
    }

    public record Management(String operation,String target,String value,String duration,String reason) {
        public Management {
            if (operation==null || target==null || value==null || duration==null || reason==null ||
                    operation.length()>32 || target.length()>48 || value.length()>500 || duration.length()>32 || reason.length()>500)
                throw new IllegalArgumentException("invalid");
        }
    }
    /** Explicit operations only. The server, actor and protected accounts come from the redeemed session. */
    public CompletableFuture<String> manage(String key,Session session,Management request) {
        String op=request.operation;
        String permission=switch (op) {
            case "rank.create","rank.rename","rank.setweight","rank.setprefix","rank.setsuffix","rank.setcolor","rank.delete",
                    "rank.setdisplay","rank.sethidden","rank.setstaff","rank.setdonor","rank.setmeta","rank.unsetmeta" -> "rivecore.rank.manage";
            case "grant.create","grant.revoke" -> "rivecore.grant.manage";
            case "report.claim" -> "rivecore.command.claimreport";
            case "report.assign" -> "rivecore.command.assignreport";
            case "report.resolve" -> "rivecore.command.closereport";
            case "punish.ban","punish.mute","punish.restrict","punish.warn","punish.unban","punish.unmute","punish.unrestrict" ->
                    "rivecore.punishment."+op.substring(7);
            default -> throw new IllegalArgumentException("invalid");
        };
        var journal=secured(key,session,permission);
        var access=new Access(db,session.protectedIds,journal);
        var actor=session.actor;
        if (op.startsWith("rank.")) {
            if (request.value.contains("<") || request.value.contains(">")) throw new IllegalArgumentException("invalid");
            return access.edit(actor,op.substring(5),request.target,request.value).thenApply(g->request.target);
        }
        var target=UUID.fromString(request.target);
        if (!target.toString().equals(request.target)) throw new IllegalArgumentException("invalid");
        long now=System.currentTimeMillis();
        return switch (op) {
            case "grant.create" -> access.issue(actor,target,request.value,now,Inputs.until(request.duration,now),
                    session.server,request.reason).thenApply(UUID::toString);
            case "grant.revoke" -> access.revoke(actor,target,UUID.fromString(request.value),request.reason).thenApply(UUID::toString);
            case "report.assign" -> new Tickets(db,0,journal).assign(actor,target,UUID.fromString(Inputs.accountId(request.value)))
                    .thenApply(UUID::toString);
            case "report.claim","report.resolve" -> {
                boolean resolve=op.equals("report.resolve");
                yield new Tickets(db,0,journal).process(actor,target,resolve,resolve?Inputs.text(request.reason):"").thenApply(UUID::toString);
            }
            case "punish.unban","punish.unmute","punish.unrestrict" ->
                    new Moderation(db,access,journal).revoke(actor,target,op.substring(9),request.reason).thenApply(Object::toString);
            default -> new Moderation(db,access,journal).issue(actor,target,op.substring(7),
                    op.equals("punish.warn")?now:Inputs.until(request.duration,now),session.server,false,request.reason)
                    .thenApply(item->item.id().toString());
        };
    }
    public CompletableFuture<Integer> apply(String key,Session session,long version,List<Edit> edits) {
        if (edits==null || edits.isEmpty() || edits.size()>100 || edits.stream().anyMatch(Objects::isNull))
            throw new IllegalArgumentException("invalid");
        var batch=List.copyOf(edits);
        return secured(key,session,"").change(session.actor,session.actor.id(),"permission.panel","editor",tx->{
            var current=session;
            if (version!=revision(tx)) throw new ConcurrentModificationException();
            var before=new ArrayList<String>();
            long now=System.currentTimeMillis();
            for (var edit:batch) {
                if (edit.kind.equals("parent")) {
                    String child=Inputs.name(edit.owner),parent=Inputs.name(edit.node);
                    var graph=Access.graph(tx);
                    graph.get(child);graph.get(parent);
                    before.add(child+" "+graph.parents().get(child));
                    tx.update("DELETE FROM rank_inheritance WHERE child=? AND parent=?",child,parent);
                    if (edit.action.equals("allow")) tx.update("INSERT INTO rank_inheritance VALUES (?,?)",child,parent);
                    else if (!edit.action.equals("remove")) throw new IllegalArgumentException("invalid");
                    continue;
                }
                String subject=switch(edit.kind) {
                    case "user" -> Inputs.accountId(edit.owner);
                    case "rank" -> Access.graph(tx).get(Inputs.name(edit.owner)).id();
                    default -> throw new IllegalArgumentException("invalid");
                };
                String node=Inputs.node(edit.node);
                if (edit.kind.equals("user")) Access.checkSubject(tx,current.actor,subject,current.protectedIds);
                if (node.equals("rivecore.policy.root")) throw new SecurityException();
                String ctx=Inputs.encode(Inputs.contexts(edit.context.split(",")));
                before.add(subject+" "+node+" "+ctx+" "+tx.first("SELECT allowed,expires FROM permission_rules WHERE kind=? AND owner_id=? AND node=? AND context_key=?",
                        r->r.getInt(1)+" "+r.getLong(2),edit.kind,subject,node,ctx).orElse("unset"));
                tx.update("DELETE FROM permission_rules WHERE kind=? AND owner_id=? AND node=? AND context_key=?",edit.kind,subject,node,ctx);
                if (!edit.action.equals("remove")) {
                    if (!Set.of("allow","deny").contains(edit.action)) throw new IllegalArgumentException("invalid");
                    tx.update("INSERT INTO permission_rules VALUES (?,?,?,?,?,?)",subject,edit.kind,node,
                            edit.action.equals("allow")?1:0,ctx,Inputs.until(edit.duration,now));
                }
                invalidateDirectAccess(tx,edit.kind,subject,node);
            }
            Access.graph(tx);
            return new Delta<>(batch.size(),before.toString(),batch.toString());
        });
    }
}
