package dev.rive.storage;

import dev.rive.api.PunishmentService;
import dev.rive.common.*;
import dev.rive.storage.Database.Delta;
import java.util.*;
import java.sql.*;
import java.util.concurrent.*;

public final class Moderation implements PunishmentService {
    private final Database db;
    private final Database.Journal journal;
    private final Access access;
    public Moderation(Database db,Access access) {this(db,access,db.journal());}
    Moderation(Database db,Access access,Database.Journal journal) {
        this.journal=journal; this.db=db; this.access=access; }
    private static Case row(ResultSet r) throws SQLException {
        return new Case(UUID.fromString(r.getString(1)),UUID.fromString(r.getString(2)),r.getString(3),r.getString(4),
                r.getString(5),r.getLong(6),r.getLong(7),r.getString(8),r.getInt(9)==1,r.getString(11),r.getLong(12),r.getString(13));
    }
    public CompletableFuture<List<Case>> active(UUID id,String address) {
        return db.read(tx -> tx.rows("SELECT * FROM punishments WHERE revoked_at=0 AND expires>? AND scope IN ('*',?) "
                +"AND (player=? OR (kind='ipban' AND address_key=? AND address_key<>'')) ORDER BY created DESC",
                Moderation::row,System.currentTimeMillis(),journal.server(),id,address));
    }
    public CompletableFuture<Integer> remember(UUID player,String key,long retainAfter) {
        return db.write(tx -> {
            tx.update("DELETE FROM login_history WHERE recorded<? OR (player=? AND address_key=?)",retainAfter,player,key);
            return tx.update("INSERT INTO login_history VALUES (?,?,?)",player,key,System.currentTimeMillis());
        });
    }
    public CompletableFuture<List<String>> associations(UUID id) {
        return db.read(tx -> tx.rows("SELECT DISTINCT b.player FROM login_history a JOIN login_history b "
                +"ON a.address_key=b.address_key WHERE a.player=? AND b.player<>? LIMIT 50",r -> r.getString(1),id,id));
    }
    @Override public CompletableFuture<List<Case>> history(UUID id) { return history(id,false); }
    public CompletableFuture<List<Case>> history(UUID id,boolean staff) {
        return db.read(tx -> tx.rows("SELECT * FROM punishments WHERE "+(staff?"issuer":"player")+"=? ORDER BY created DESC LIMIT 50",
                Moderation::row,id));
    }
    @Override public CompletableFuture<Optional<Case>> details(UUID id) {
        return db.read(tx -> tx.first("SELECT * FROM punishments WHERE id=?",Moderation::row,id));
    }
    public CompletableFuture<Case> issue(Actor actor,UUID player,String kind,long expiry,String scope,boolean silent,String reason) {
        if (!Set.of("ban","blacklist","ipban","mute","shadowmute","warn","kick","restrict").contains(kind))
            throw new IllegalArgumentException("invalid");
        return journal.change(actor,player.toString(),"punish."+kind,Inputs.text(reason),tx -> {
            var staff=access.guard(tx,actor,player,"rivecore.punishment."+kind);
            if (staff!=null && (!scope.equals(journal.server()) || silent && !staff.check("rivecore.punishment.silent").allowed()))
                throw new IllegalArgumentException("denied");
            String key = kind.equals("ipban") ? tx.first("SELECT address_key FROM login_history WHERE player=? ORDER BY recorded DESC LIMIT 1",
                    r -> r.getString(1),player).orElseThrow(() -> new IllegalArgumentException("unknown")) : "";
            var id=UUID.randomUUID();
            long now=System.currentTimeMillis();
            long end=kind.equals("warn") || kind.equals("kick") ? now : expiry;
            var item=new Case(id,player,kind,actor.id(),reason,now,end,scope,silent,"",0,"");
            tx.update("INSERT INTO punishments VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)",id,player,kind,actor.id(),reason,
                    now,end,scope,silent?1:0,key,"",0,"");
            return new Delta<>(item,"",item.toString());
        });
    }
    public CompletableFuture<Integer> revoke(Actor actor,UUID player,String kind,String reason) {
        return journal.change(actor,player.toString(),"punish.un"+kind,Inputs.text(reason),tx -> {
            access.guard(tx,actor,player,"rivecore.punishment.un"+kind);
            String extra = switch (kind) { case "ban" -> "ipban"; case "mute" -> "shadowmute"; default -> kind; };
            long now = System.currentTimeMillis();
            var affected=tx.rows("SELECT id FROM punishments WHERE player=? AND kind IN (?,?) AND revoked_at=0 AND expires>? AND (scope=? OR ?=1)",
                    r -> r.getString(1),player,kind,extra,now,journal.server(),actor.console()?1:0);
            if (affected.isEmpty()) throw new IllegalArgumentException("unknown");
            for (var id : affected) tx.update("UPDATE punishments SET revoked_by=?,revoked_at=?,revoke_reason=? WHERE id=?",
                    actor.id(),now,reason,id);
            return new Delta<>(affected.size(),affected.toString(),"revoked");
        });
    }
    public CompletableFuture<String> evidence(Actor actor,UUID id,String url) {
        var uri=java.net.URI.create(Inputs.text(url));
        if (!"https".equals(uri.getScheme()) || uri.getHost()==null || uri.getUserInfo()!=null) throw new IllegalArgumentException("invalid");
        return journal.change(actor,id.toString(),"punish.evidence","",tx -> {
            var item=tx.first("SELECT * FROM punishments WHERE id=?",Moderation::row,id).orElseThrow();
            access.guard(tx,actor,item.player(),"rivecore.punishment.evidence");
            tx.update("INSERT INTO punishment_evidence VALUES (?,?,?,?,?)",UUID.randomUUID(),id,actor.id(),url,System.currentTimeMillis());
            return new Delta<>(url,"",url);
        });
    }
    public CompletableFuture<List<String>> evidence(UUID id) {
        return db.read(tx -> tx.rows("SELECT url FROM punishment_evidence WHERE punishment=? ORDER BY recorded DESC LIMIT 50",
                r -> r.getString(1),id));
    }
}
