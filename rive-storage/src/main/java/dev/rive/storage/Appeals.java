package dev.rive.storage;

import dev.rive.api.PunishmentService.Case;
import dev.rive.common.Actor;
import dev.rive.common.Inputs;
import dev.rive.storage.Database.Delta;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/** One appeal per case. Only the case owner and console can use the applicant view. */
public final class Appeals {
    public enum State { PENDING, APPROVED, DENIED, REVOKED }
    public record Status(State state,String resolution) {}
    public record Review(Case item,String submittedBy,String message,long submitted) {}
    public static final int PAGE_SIZE = 45;
    private static final String PENDING = "SELECT p.*,a.submitted_by,a.message,a.submitted FROM punishment_appeals a "
            +"JOIN punishments p ON p.id=a.punishment WHERE a.decision='PENDING' AND p.revoked_at=0";
    private final Database db;
    private final Access access;
    private final Moderation moderation;

    public Appeals(Database db,Access access) {
        this.db = db;
        this.access = access;
        this.moderation = new Moderation(db,access);
    }

    public CompletableFuture<UUID> submit(Actor actor,UUID id,String message) {
        String body = Inputs.text(message);
        return db.change(actor,id.toString(),"appeal.submit","",tx -> {
            var item = tx.first("SELECT * FROM punishments WHERE id=?",Moderation::row,id)
                    .orElseThrow(() -> new IllegalArgumentException("invalid"));
            if (!actor.console() && !item.player().toString().equals(actor.id()))
                throw new IllegalArgumentException("invalid");
            if (item.revokedAt()!=0 || tx.first("SELECT punishment FROM punishment_appeals WHERE punishment=?",
                    r -> r.getString(1),id).isPresent()) throw new IllegalArgumentException("conflict");
            if (tx.update("INSERT INTO punishment_appeals VALUES (?,?,?,?,'PENDING','',0,'')",
                    id,actor.id(),body,System.currentTimeMillis())!=1) throw new SQLException("Missing appeal");
            return new Delta<>(id,"",State.PENDING.name());
        });
    }

    public CompletableFuture<Status> status(Actor actor,UUID id) {
        return db.read(tx -> tx.first("SELECT a.decision,a.resolution,p.revoked_at FROM punishment_appeals a "
                +"JOIN punishments p ON p.id=a.punishment WHERE a.punishment=? AND (p.player=? OR ?=1)",r -> {
            var state = State.valueOf(r.getString(1));
            // A direct revocation also closes the pending appeal without disclosing internal staff notes.
            if (state==State.PENDING && r.getLong(3)!=0) state = State.REVOKED;
            return new Status(state,r.getString(2));
        },id,actor.id(),actor.console()?1:0).orElseThrow(() -> new IllegalArgumentException("invalid")));
    }

    private static Review row(ResultSet r) throws SQLException {
        return new Review(Moderation.row(r),r.getString("submitted_by"),r.getString("message"),r.getLong("submitted"));
    }

    public CompletableFuture<List<Review>> pending(Actor reviewer,int page) {
        if (page<1 || page>10000) throw new IllegalArgumentException("invalid");
        return db.read(tx -> tx.rows(PENDING+" AND (p.scope=? OR ?=1) ORDER BY a.submitted,a.punishment LIMIT ? OFFSET ?",
                Appeals::row,db.server(),reviewer.console()?1:0,PAGE_SIZE,(page-1)*PAGE_SIZE));
    }

    public CompletableFuture<Review> find(Actor reviewer,UUID id) {
        return db.read(tx -> tx.first(PENDING+" AND p.id=? AND (p.scope=? OR ?=1)",
                Appeals::row,id,db.server(),reviewer.console()?1:0).orElseThrow(() -> new IllegalArgumentException("invalid")));
    }

    public CompletableFuture<State> decide(Actor actor,Review expected,boolean approve,String resolution) {
        String response = Inputs.text(resolution);
        var state = approve ? State.APPROVED : State.DENIED;
        var item = expected.item();
        String action = approve ? "punish.appeal" : "appeal.deny";
        return db.change(actor,item.player().toString(),action,"",tx -> {
            var actual = tx.first(PENDING+" AND p.id=?",Appeals::row,item.id());
            if (actual.isEmpty() || !actual.get().equals(expected)) throw new IllegalArgumentException("conflict");
            var policy = access.guard(tx,actor,item.player(),"rivecore.punishment.appeal.review");
            if (policy!=null && (!item.scope().equals(db.server()) || item.issuer().equals(actor.id())
                    || item.silent() && !policy.check("rivecore.punishment.silent").allowed()))
                throw new IllegalArgumentException("denied");
            if (approve) moderation.revokeCase(tx,actor,item,response);
            if (tx.update("UPDATE punishment_appeals SET decision=?,reviewed_by=?,reviewed=?,resolution=? "
                    +"WHERE punishment=? AND decision='PENDING'",state.name(),actor.id(),System.currentTimeMillis(),
                    response,item.id())!=1) throw new IllegalArgumentException("conflict");
            return new Delta<>(state,item.id()+" "+State.PENDING,item.id()+" "+state);
        });
    }
}
