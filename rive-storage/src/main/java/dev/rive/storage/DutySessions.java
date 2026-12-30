package dev.rive.storage;

import dev.rive.common.Actor;
import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/** Returning to the stored origin is independent of current staff authority. */
public final class DutySessions {
    public record Origin(UUID world,double x,double y,double z,float yaw,float pitch) {
        public Origin {
            Objects.requireNonNull(world);
            if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z) ||
                    !Float.isFinite(yaw) || !Float.isFinite(pitch) || Math.abs(x)>29999980 || Math.abs(z)>29999980)
                throw new IllegalArgumentException("unsafe");
        }
        String encode() {return world+","+x+","+y+","+z+","+yaw+","+pitch;}
        static Origin decode(String value) {
            String[] p=value.split(",",-1);
            if (p.length!=6) throw new IllegalArgumentException("unsafe");
            return new Origin(UUID.fromString(p[0]),Double.parseDouble(p[1]),Double.parseDouble(p[2]),
                    Double.parseDouble(p[3]),Float.parseFloat(p[4]),Float.parseFloat(p[5]));
        }
    }
    public record Session(UUID id,Origin origin) {}
    public record Statistics(long completedMillis,long localStart,long reports,long punishments) {
        public long dutyMillis(long now) {
            if (localStart<=0 || now<=localStart) return completedMillis;
            return Math.addExact(completedMillis,now-localStart);
        }
    }

    private final Database db;
    public DutySessions(Database db) {this.db=db;}
    private Optional<Session> pending(Sql tx,String player) throws SQLException {
        return tx.first("SELECT id,origin FROM staff_sessions WHERE player=? AND server_name=? AND return_pending=1 ORDER BY started DESC,id DESC LIMIT 1",
                r->new Session(UUID.fromString(r.getString(1)),Origin.decode(r.getString(2))),player,db.server());
    }
    public CompletableFuture<Optional<Session>> pending(UUID id) {
        return db.read(tx->pending(tx,id.toString()));
    }
    public CompletableFuture<Session> enter(Actor actor,Origin origin) {
        if (actor.console()) throw new IllegalArgumentException("player");
        return db.change(actor,actor.id(),"staff.enter","",tx->{
            if (pending(tx,actor.id()).isPresent()) throw new IllegalArgumentException("staff-return-pending");
            var session=new Session(UUID.randomUUID(),origin);
            tx.update("INSERT INTO staff_sessions (id,player,server_name,started,ended,origin,return_pending) VALUES (?,?,?,?,0,?,1)",
                    session.id,actor.id(),db.server(),System.currentTimeMillis(),origin.encode());
            return new Database.Delta<>(session,"",session.id.toString());
        });
    }

    /** Read all counters together. Only the live local token can identify a billable open interval. */
    public CompletableFuture<Statistics> statistics(UUID player,UUID localSession) {
        return db.read(tx->tx.first("""
                SELECT COALESCE(SUM(CASE WHEN ended>0 AND ended>started THEN ended-started ELSE 0 END),0),
                       COALESCE(MAX(CASE WHEN id=? AND server_name=? AND ended=0 AND return_pending=1
                                         THEN started ELSE 0 END),0),
                       (SELECT COUNT(*) FROM reports WHERE assignee=? AND resolved>0),
                       (SELECT COUNT(*) FROM punishments WHERE issuer=?)
                FROM staff_sessions WHERE player=?
                """,row->new Statistics(row.getLong(1),row.getLong(2),row.getLong(3),row.getLong(4)),
                localSession,db.server(),player,player,player).orElseThrow());
    }

    /** Close the time interval once, even if teleport is delayed, cancelled or retried later. */
    public CompletableFuture<Boolean> end(Actor actor,UUID session) {
        return db.change(actor,actor.id(),"staff.exit",session.toString(),tx->{
            int n=tx.update("UPDATE staff_sessions SET ended=? WHERE id=? AND player=? AND server_name=? AND ended=0",
                    System.currentTimeMillis(),session,actor.id(),db.server());
            return new Database.Delta<>(n==1,"active",n==1?"awaiting return":"unchanged");
        });
    }
    public CompletableFuture<Boolean> returned(Actor actor,UUID session) {
        return db.change(actor,actor.id(),"staff.return",session.toString(),tx->{
            // A server crash leaves no reliable exit timestamp. Never count offline time as duty.
            int n=tx.update("UPDATE staff_sessions SET return_pending=0,ended=CASE WHEN ended=0 THEN started ELSE ended END "+
                    "WHERE id=? AND player=? AND server_name=? AND return_pending=1",session,actor.id(),db.server());
            return new Database.Delta<>(n==1,"pending",n==1?"returned":"unchanged");
        });
    }
}
