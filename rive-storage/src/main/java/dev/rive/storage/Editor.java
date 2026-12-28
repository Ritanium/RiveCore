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
    public record Session(Actor actor,String server,boolean write,Set<String> protectedIds,long expiry) {}
    public record Edit(String kind,String owner,String node,String action,String context,String duration) {}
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
                        Set.copyOf(Arrays.asList(r.getString(7).split(","))),r.getLong(4)),hash(secret),now,exchange?1:0)
                .orElseThrow(SecurityException::new);
        var account=Access.load(tx,UUID.fromString(row.actor.id()),Access.graph(tx));
        if (!account.at(Map.of("server",row.server),now).check("rivecore.admin.editor").allowed()) throw new SecurityException();
        boolean root=account.direct().stream().anyMatch(v->v.pattern().equals("rivecore.policy.root") && v.allow()
                && v.context().isEmpty() && v.expiry()==Long.MAX_VALUE);
        return new Session(row.actor,row.server,root,row.protectedIds,row.expiry);
    }
    public CompletableFuture<String> issue(Actor actor,List<String> protectedIds) {
        if (actor.console()) throw new SecurityException();
        String secret=token();
        return db.change(actor,actor.id(),"editor.open","",tx->{
            long now=System.currentTimeMillis();
            tx.update("DELETE FROM web_sessions WHERE actor=? OR expires<=?",actor.id(),now);
            tx.update("INSERT INTO web_sessions VALUES (?,?,?,?,?,?,?)",hash(secret),actor.id(),actor.name(),now+60000,
                    1,db.server(),String.join(",",protectedIds));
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
                case "user" -> Access.load(tx,UUID.fromString(owner),graph).direct();
                case "rank" -> graph.rules().stream().filter(r->r.owner().equals(owner)).toList();
                default -> throw new IllegalArgumentException("invalid");
            };
            return new Preview(version,rules,graph.parents());
        });
    }
    public CompletableFuture<Integer> apply(String key,Session session,long version,List<Edit> edits) {
        if (edits==null || edits.isEmpty() || edits.size()>100) throw new IllegalArgumentException("invalid");
        return db.change(session.actor,session.actor.id(),"permission.panel","editor",tx->{
            var current=require(tx,key,false);
            if (!current.write || !current.actor.equals(session.actor)) throw new SecurityException();
            if (version!=revision(tx)) throw new ConcurrentModificationException();
            var before=new ArrayList<String>();
            long now=System.currentTimeMillis();
            for (var edit:edits) {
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
                    case "user" -> UUID.fromString(edit.owner).toString();
                    case "rank" -> Access.graph(tx).get(Inputs.name(edit.owner)).id();
                    default -> throw new IllegalArgumentException("invalid");
                };
                String node=Inputs.node(edit.node);
                if (current.protectedIds.contains(subject) || current.actor.id().equals(subject) || node.equals("rivecore.policy.root"))
                    throw new SecurityException();
                String ctx=Inputs.encode(Inputs.contexts(edit.context.split(",")));
                before.add(subject+" "+node+" "+ctx+" "+tx.first("SELECT allowed,expires FROM permission_rules WHERE kind=? AND owner_id=? AND node=? AND context_key=?",
                        r->r.getInt(1)+" "+r.getLong(2),edit.kind,subject,node,ctx).orElse("unset"));
                tx.update("DELETE FROM permission_rules WHERE kind=? AND owner_id=? AND node=? AND context_key=?",edit.kind,subject,node,ctx);
                if (!edit.action.equals("remove")) {
                    if (!Set.of("allow","deny").contains(edit.action)) throw new IllegalArgumentException("invalid");
                    tx.update("INSERT INTO permission_rules VALUES (?,?,?,?,?,?)",subject,edit.kind,node,
                            edit.action.equals("allow")?1:0,ctx,Inputs.until(edit.duration,now));
                }
            }
            Access.graph(tx);
            return new Delta<>(edits.size(),before.toString(),edits.toString());
        });
    }
}
