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
    static Case row(ResultSet r) throws SQLException {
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
    public record Statistics(String kind,long total,long active,long revoked) {}

    public CompletableFuture<List<Statistics>> statistics(UUID issuer) {
        return db.read(tx -> {
            var query = "SELECT kind,COUNT(*),"
                    +"SUM(CASE WHEN revoked_at=0 AND created<=? AND expires>? THEN 1 ELSE 0 END),"
                    +"SUM(CASE WHEN revoked_at<>0 THEN 1 ELSE 0 END) FROM punishments "
                    +"WHERE scope IN ('*',?) "+(issuer==null ? "" : "AND issuer=? ")+"GROUP BY kind ORDER BY kind";
            long now = System.currentTimeMillis();
            Object[] args = issuer==null ? new Object[]{now,now,journal.server()} : new Object[]{now,now,journal.server(),issuer};
            return tx.rows(query,r -> new Statistics(r.getString(1),r.getLong(2),r.getLong(3),r.getLong(4)),args);
        });
    }

    static Case current(Sql tx,Case expected) throws SQLException {
        var stored = tx.first("SELECT * FROM punishments WHERE id=?",Moderation::row,expected.id());
        if (stored.isEmpty() || !stored.get().equals(expected) || expected.revokedAt()!=0)
            throw new IllegalArgumentException("conflict");
        return stored.get();
    }

    private void authorize(Sql tx,Actor actor,Case item,String action,String permission) throws SQLException {
        var staff = access.guard(tx,actor,item.player(),"rivecore.punishment."+action);
        if (staff==null) return;
        if (!item.scope().equals(journal.server()) || !staff.check("rivecore.punishment."+permission).allowed()
                || item.silent() && !staff.check("rivecore.punishment.silent").allowed())
            throw new IllegalArgumentException("denied");
    }

    public CompletableFuture<Case> edit(Actor actor,Case expected,String duration,String reason) {
        return journal.change(actor,expected.player().toString(),"punish.edit",Inputs.text(reason),tx -> {
            Case item = current(tx,expected);
            authorize(tx,actor,item,"edit",item.kind());
            long expires = item.expires();
            if (!duration.equals("keep")) {
                long now = System.currentTimeMillis();
                if (item.created()>now || expires<=now || Set.of("warn","kick").contains(item.kind()))
                    throw new IllegalArgumentException("conflict");
                expires = Inputs.until(duration,now);
            }
            if (expires==item.expires() && reason.equals(item.reason())) throw new IllegalArgumentException("conflict");
            if (tx.update("UPDATE punishments SET reason=?,expires=? WHERE id=? AND revoked_at=0",reason,expires,item.id())!=1)
                throw new IllegalArgumentException("conflict");
            var changed = tx.first("SELECT * FROM punishments WHERE id=?",Moderation::row,item.id()).orElseThrow();
            return new Delta<>(changed,item.toString(),changed.toString());
        });
    }

    static String reversal(String kind) {
        return switch (kind) {
            case "ban","ipban" -> "unban";
            case "mute","shadowmute" -> "unmute";
            case "blacklist","restrict" -> "un"+kind;
            case "warn","kick" -> kind;
            default -> throw new IllegalArgumentException("invalid");
        };
    }

    Case revokeCase(Sql tx,Actor actor,Case item,String reason) throws SQLException {
        authorize(tx,actor,item,"revoke",reversal(item.kind()));
        if (tx.update("UPDATE punishments SET revoked_by=?,revoked_at=?,revoke_reason=? WHERE id=? AND revoked_at=0",
                actor.id(),System.currentTimeMillis(),reason,item.id())!=1) throw new IllegalArgumentException("conflict");
        return tx.first("SELECT * FROM punishments WHERE id=?",Moderation::row,item.id()).orElseThrow();
    }

    public CompletableFuture<Case> revokeCase(Actor actor,Case expected,String reason) {
        return journal.change(actor,expected.player().toString(),"punish.revoke",Inputs.text(reason),tx -> {
            var item = current(tx,expected);
            var changed = revokeCase(tx,actor,item,reason);
            return new Delta<>(changed,item.toString(),changed.toString());
        });
    }

    public CompletableFuture<Case> issue(Actor actor,UUID player,String kind,long expiry,String scope,boolean silent,String reason) {
        if (!Set.of("ban","blacklist","ipban","mute","shadowmute","warn","kick","restrict").contains(kind))
            throw new IllegalArgumentException("invalid");
        return journal.change(actor,player.toString(),"punish."+kind,Inputs.text(reason),tx -> {
            var staff=access.guard(tx,actor,player,"rivecore.punishment."+kind);
            if (staff!=null && (!scope.equals(journal.server()) || silent && !staff.check("rivecore.punishment.silent").allowed()))
                throw new IllegalArgumentException("denied");
            var item=insert(tx,actor,player,kind,expiry,scope,silent,reason,System.currentTimeMillis());
            return new Delta<>(item,"",item.toString());
        });
    }

    private static Case insert(Sql tx,Actor actor,UUID player,String kind,long expiry,String scope,
                               boolean silent,String reason,long now) throws SQLException {
        String key = kind.equals("ipban") ? tx.first("SELECT address_key FROM login_history WHERE player=? ORDER BY recorded DESC LIMIT 1",
                r -> r.getString(1),player).orElseThrow(() -> new IllegalArgumentException("unknown")) : "";
        UUID id=UUID.randomUUID();
        long end=kind.equals("warn") || kind.equals("kick") ? now : expiry;
        if (tx.update("INSERT INTO punishments VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)",id,player,kind,actor.id(),reason,
                now,end,scope,silent?1:0,key,"",0,"")!=1) throw new SQLException("Missing punishment");
        return new Case(id,player,kind,actor.id(),reason,now,end,scope,silent,"",0,"");
    }

    private Escalation.Step next(Sql tx,Actor actor,UUID player,Escalation rule,boolean silent,long now) throws SQLException {
        var staff=access.guard(tx,actor,player,"rivecore.punishment.punish");
        if (staff!=null && (!staff.check(rule.permission()).allowed()
                || silent && !staff.check("rivecore.punishment.silent").allowed()))
            throw new IllegalArgumentException("denied");
        int previous=tx.rows("SELECT p.id FROM punishments p JOIN punishment_templates t ON t.punishment=p.id "
                +"WHERE p.player=? AND p.scope=? AND p.revoked_at=0 AND p.created>? AND p.created<=? "
                +"AND t.template_key=? LIMIT ?",r -> r.getString(1),player,actor.console()?"*":journal.server(),
                now-rule.window(),now,rule.key(),rule.steps().size()-1).size();
        var step=rule.steps().get(previous);
        if (staff!=null && !staff.check("rivecore.punishment."+step.kind()).allowed())
            throw new IllegalArgumentException("denied");
        return step;
    }

    public CompletableFuture<Escalation.Step> preview(Actor actor,UUID player,Escalation rule,boolean silent) {
        return db.read(tx -> next(tx,actor,player,rule,silent,System.currentTimeMillis()));
    }

    public CompletableFuture<Case> escalate(Actor actor,UUID player,Escalation rule,boolean silent,Escalation.Step expected) {
        return journal.change(actor,player.toString(),"punish.escalate",rule.reason(),tx -> {
            long now=System.currentTimeMillis();
            var step=next(tx,actor,player,rule,silent,now);
            if (expected!=null && !step.equals(expected)) throw new IllegalArgumentException("conflict");
            long expires=step.duration().isEmpty()?now:Inputs.until(step.duration(),now);
            var item=insert(tx,actor,player,step.kind(),expires,actor.console()?"*":journal.server(),silent,rule.reason(),now);
            if (tx.update("INSERT INTO punishment_templates VALUES (?,?)",item.id(),rule.key())!=1)
                throw new SQLException("Missing template reference");
            return new Delta<>(item,"",rule.key()+" "+item);
        });
    }
    public CompletableFuture<Integer> revoke(Actor actor,UUID player,String kind,String reason) {
        return journal.change(actor,player.toString(),"punish.un"+kind,Inputs.text(reason),tx -> {
            access.guard(tx,actor,player,"rivecore.punishment.un"+kind);
            String extra = switch (kind) { case "ban" -> "ipban"; case "mute" -> "shadowmute"; default -> kind; };
            long now = System.currentTimeMillis();
            var affected=tx.rows("SELECT id FROM punishments WHERE player=? AND kind IN (?,?) AND revoked_at=0 AND expires>? AND (scope=? OR ?=1)",
                    r -> r.getString(1),player,kind,extra,now,journal.server(),actor.console()?1:0);
            if (affected.isEmpty()) throw new IllegalArgumentException("no-active-case");
            for (var id : affected) tx.update("UPDATE punishments SET revoked_by=?,revoked_at=?,revoke_reason=? WHERE id=?",
                    actor.id(),now,reason,id);
            return new Delta<>(affected.size(),affected.toString(),"revoked");
        });
    }
    /** Immutable evidence menu state. The count also covers appends outside the visible page. */
    public record EvidenceReview(Case item,List<String> links,long total) {
        public EvidenceReview { links=List.copyOf(links); }
    }
    private static EvidenceReview review(Sql tx,Case item) throws SQLException {
        long count=tx.first("SELECT COUNT(*) FROM punishment_evidence WHERE punishment=?",
                r->r.getLong(1),item.id()).orElseThrow();
        var links=tx.rows("SELECT url FROM punishment_evidence WHERE punishment=? ORDER BY recorded DESC,id LIMIT 50",
                r->r.getString(1),item.id());
        return new EvidenceReview(item,links,count);
    }
    public CompletableFuture<EvidenceReview> reviewEvidence(UUID id) {
        return db.read(tx->review(tx,tx.first("SELECT * FROM punishments WHERE id=?",Moderation::row,id)
                .orElseThrow(()->new IllegalArgumentException("invalid"))));
    }
    public CompletableFuture<String> confirmEvidence(Actor actor,EvidenceReview expected,String url) {
        return appendEvidence(actor,expected.item().id(),url,expected);
    }
    public CompletableFuture<String> evidence(Actor actor,UUID id,String url) {
        return appendEvidence(actor,id,url,null);
    }
    private CompletableFuture<String> appendEvidence(Actor actor,UUID id,String url,EvidenceReview expected) {
        var uri=java.net.URI.create(Inputs.text(url));
        if (!"https".equals(uri.getScheme()) || uri.getHost()==null || uri.getUserInfo()!=null) throw new IllegalArgumentException("invalid");
        return journal.change(actor,id.toString(),"punish.evidence","",tx -> {
            var item=tx.first("SELECT * FROM punishments WHERE id=?",Moderation::row,id).orElseThrow();
            var staff = access.guard(tx,actor,item.player(),"rivecore.punishment.evidence");
            if (staff!=null && !item.scope().equals("*") && !item.scope().equals(journal.server()))
                throw new IllegalArgumentException("denied");
            if (expected!=null && !review(tx,item).equals(expected)) throw new IllegalArgumentException("conflict");
            var evidenceId = UUID.randomUUID();
            tx.update("INSERT INTO punishment_evidence VALUES (?,?,?,?,?)",evidenceId,id,actor.id(),url,System.currentTimeMillis());
            return new Delta<>(url,"",evidenceId.toString());
        });
    }
    public CompletableFuture<List<String>> evidence(UUID id) {
        return reviewEvidence(id).thenApply(EvidenceReview::links);
    }
}
