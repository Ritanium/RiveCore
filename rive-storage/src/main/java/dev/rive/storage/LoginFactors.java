package dev.rive.storage;

import dev.rive.common.*;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.CompletableFuture;

public final class LoginFactors {
    public enum Status { VERIFIED, REJECTED, LOCKED }
    private record State(long step,int failures,long until) {}
    private final Database db;
    private final Clock clock;
    private final int limit;
    private final long delay;
    public LoginFactors(Database db,Clock clock,int limit,long delay) {
        if (limit<1 || limit>10 || delay<30000 || delay>86400000) throw new IllegalArgumentException("security");
        this.db=db;
        this.clock=clock;
        this.limit=limit;
        this.delay=delay;
    }
    public CompletableFuture<Status> check(Actor actor,Totp factor,String input) {
        return db.change(actor,actor.id(),"security.login","factor",tx->{
            long now=clock.millis();
            State old=tx.first("SELECT last_step,failures,blocked_until FROM login_factors WHERE player=?",
                    row->new State(row.getLong(1),row.getInt(2),row.getLong(3)),actor.id()).orElse(new State(-1,0,0));
            if (old.until>now) return new Database.Delta<>(Status.LOCKED,"","locked");
            var step=factor.verify(input,now,old.step);
            var recovery=factor.recovery(input);
            boolean ok=step.isPresent();
            if (!ok && recovery.isPresent() &&
                    tx.first("SELECT 1 FROM spent_recovery WHERE player=? AND code_hash=?",r->true,actor.id(),recovery.get()).isEmpty()) {
                tx.update("INSERT INTO spent_recovery VALUES (?,?,?)",actor.id(),recovery.get(),now);
                ok=true;
            }
            int count=ok ? 0 : old.failures+1;
            long until=count>=limit?now+delay:0;
            tx.update("DELETE FROM login_factors WHERE player=?",actor.id());
            tx.update("INSERT INTO login_factors VALUES (?,?,?,?)",actor.id(),step.orElse(old.step),until==0?count:0,until);
            var state=ok ? Status.VERIFIED : until>0 ? Status.LOCKED : Status.REJECTED;
            return new Database.Delta<>(state,"",state.name());
        });
    }
}
