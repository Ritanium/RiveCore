package dev.rive.storage;

import dev.rive.common.Actor;
import dev.rive.common.Inputs;
import dev.rive.storage.Database.Delta;
import java.sql.SQLException;
import java.time.Clock;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** A pending command owns its debit until Paper reports completion or cancellation. */
public final class CommandUses {
    public record Rule(long cost,String currency,long cooldown,String vaultProvider) {
        public Rule(long cost,String currency,long cooldown) { this(cost,currency,cooldown,""); }
        public boolean external() { return !vaultProvider.isEmpty(); }
        public Rule {
            if (cost<0 || cooldown<0 || cost==0 && cooldown==0) throw new IllegalArgumentException("invalid");
            if (!vaultProvider.isEmpty()) {
                if (cost<=0 || vaultProvider.length()>40 || !Inputs.text(vaultProvider).equals(vaultProvider.strip()))
                    throw new IllegalArgumentException("invalid");
                currency="@vault/"+vaultProvider;
            } else if (cost>0) currency=Inputs.name(currency);
            else currency="";
        }
    }
    public record Claim(UUID token,Actor actor,UUID target,String label,Rule rule,long deadline) {}
    private final Database db;
    private final Access access;
    private final Ledger ledger;
    private final Clock clock;

    public CommandUses(Database db,Access access,Ledger ledger,Clock clock) {
        this.db=db;
        this.access=access;
        this.ledger=ledger;
        this.clock=clock;
    }

    public CompletableFuture<Claim> reserve(Actor actor,UUID target,String label,String permission,Rule rule,boolean bypass) {
        UUID player=UUID.fromString(actor.id());
        String key=Inputs.name(label);
        if (!rule.external() && rule.cost()>0 && ledger==null) throw new IllegalArgumentException("currency");
        return db.change(actor,target.toString(),"command."+key,"request",tx -> {
            if (!player.equals(target)) access.guard(tx,actor,target,permission);
            long now=clock.millis();
            long previous=tx.first("SELECT pending,cooldown_until FROM command_uses WHERE player=? AND label=?",r -> {
                if (r.getInt(1)==1 || !bypass && r.getLong(2)>now) throw new IllegalArgumentException("limit");
                return r.getLong(2);
            },player,key).orElse(0L);
            long until=rule.cooldown()==Long.MAX_VALUE ? Long.MAX_VALUE : Math.addExact(now,rule.cooldown());
            // Bypassing a cooldown must not shorten an existing one if the permission is later removed.
            if (bypass) until=previous;
            var claim=new Claim(UUID.randomUUID(),actor,target,key,rule,now+30000);
            if (!rule.external() && rule.cost()>0) ledger.command(tx,player,claim.token(),rule.currency(),-rule.cost());
            tx.update("DELETE FROM command_uses WHERE player=? AND label=? AND pending=0",player,key);
            if (tx.update("INSERT INTO command_uses VALUES (?,?,?,?,?,?,?,1,?,?)",player,key,claim.token(),db.server(),
                    now,until,previous,rule.currency(),rule.cost())!=1) throw new SQLException("Missing command reservation");
            return new Delta<>(claim,"",claim.token()+" "+rule.cost()+" "+rule.currency(),"requested");
        });
    }

    public boolean valid(Claim claim) { return clock.millis()<claim.deadline(); }

    public CompletableFuture<Void> settle(Claim claim,boolean completed) {
        UUID player=UUID.fromString(claim.actor().id());
        String operation=completed ? "complete" : "cancel";
        return db.change(claim.actor(),claim.target().toString(),"command."+claim.label(),operation,tx -> {
            String sql="UPDATE command_uses SET pending=0"+(completed?"":",cooldown_until=previous_until");
            if (tx.update(sql+" WHERE token=? AND player=? AND label=? AND server_name=? AND pending=1 AND currency=? AND cost=?",
                    claim.token(),player,claim.label(),db.server(),claim.rule().currency(),claim.rule().cost())!=1)
                throw new IllegalArgumentException("conflict");
            if (!completed && !claim.rule().external() && claim.rule().cost()>0)
                ledger.command(tx,player,UUID.randomUUID(),claim.rule().currency(),claim.rule().cost());
            return new Delta<>(null,claim.token().toString(),operation,completed?"ok":"cancelled");
        });
    }
}
