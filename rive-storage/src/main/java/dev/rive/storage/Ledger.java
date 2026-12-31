package dev.rive.storage;

import dev.rive.api.EconomyService;
import dev.rive.common.Actor;
import dev.rive.storage.Database.Delta;
import java.math.BigDecimal;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;

public final class Ledger implements EconomyService {
    public record Currency(long initial,long limit) {
        public Currency { if (initial<0 || limit<=0) throw new IllegalArgumentException("invalid"); }
    }
    private final Database db;
    private final Map<String,Currency> units;
    private final Access access;
    public Ledger(Database db,Map<String,Currency> units) {
        this(db,units,null);
    }
    public Ledger(Database db,Map<String,Currency> units,Access access) {
        this.access=access;
        this.db=db;
        this.units=Map.copyOf(units);
        if (units.isEmpty()) throw new IllegalArgumentException("currency");
    }
    public static long parse(String amount) {
        if (!amount.matches("[0-9]{1,17}(\\.[0-9]{1,2})?")) throw new IllegalArgumentException("invalid");
        return new BigDecimal(amount).movePointRight(2).longValueExact();
    }
    public static String format(long amount) { return BigDecimal.valueOf(amount,2).toPlainString(); }
    public boolean supports(String key) { return units.containsKey(key); }
    private Currency unit(String key) {
        if (!units.containsKey(key)) throw new IllegalArgumentException("currency");
        return units.get(key);
    }
    private long amount(Sql tx,UUID id,String currency) throws SQLException {
        return tx.first("SELECT amount FROM balances WHERE player=? AND currency=?",r->r.getLong(1),id,currency)
                .orElse(unit(currency).initial());
    }
    private static void put(Sql tx,UUID id,String currency,long amount) throws SQLException {
        if (amount<0) throw new IllegalArgumentException("funds");
        tx.update("DELETE FROM balances WHERE player=? AND currency=?",id,currency);
        tx.update("INSERT INTO balances VALUES (?,?,?)",id,currency,amount);
    }
    // A later refund must fit even if somebody pays or resets this account while the action is pending.
    private static void ensureRefundRoom(Sql tx,UUID player,String currency,long balance) throws SQLException {
        long room=Long.MAX_VALUE-balance;
        for (long held:tx.rows("SELECT cost FROM command_uses WHERE player=? AND currency=? AND pending=1",
                r->r.getLong(1),player,currency)) {
            if (held>room) throw new IllegalArgumentException("limit");
            room-=held;
        }
    }
    void command(Sql tx,UUID player,UUID id,String currency,long delta) throws SQLException {
        if (delta==0) throw new IllegalArgumentException("invalid");
        long next=Math.addExact(amount(tx,player,currency),delta);
        put(tx,player,currency,next);
        append(tx,new Transfer(id,player,player,delta,currency,delta<0?"command":"refund",System.currentTimeMillis()));
    }
    @Override public CompletableFuture<Long> balance(UUID player,String currency) {
        return db.read(tx -> amount(tx,player,currency));
    }
    private static Transfer row(ResultSet r) throws SQLException {
        return new Transfer(UUID.fromString(r.getString(1)),UUID.fromString(r.getString(2)),UUID.fromString(r.getString(3)),
                r.getLong(4),r.getString(5),r.getString(6),r.getLong(7));
    }
    private static void append(Sql tx,Transfer t) throws SQLException {
        tx.update("INSERT INTO transactions VALUES (?,?,?,?,?,?,?)",t.id(),t.from(),t.to(),t.amount(),t.currency(),t.action(),t.time());
    }
    @Override public CompletableFuture<Transfer> pay(UUID request,UUID from,UUID to,long amount,String currency) {
        return pay(request,new Actor(from.toString(),from.toString()),to,amount,currency);
    }
    public CompletableFuture<Transfer> pay(UUID request,Actor actor,UUID to,long amount,String currency) {
        var from=UUID.fromString(actor.id());
        if (from.equals(to) || amount<=0 || amount>unit(currency).limit()) throw new IllegalArgumentException("invalid");
        return db.change(actor,to.toString(),"balance.pay",request.toString(),tx -> {
            var old=tx.first("SELECT * FROM transactions WHERE id=?",Ledger::row,request);
            if (old.isPresent()) {
                var prior=old.orElseThrow();
                if (!prior.action().equals("pay") || !prior.from().equals(from) || !prior.to().equals(to)
                        || !prior.currency().equals(currency) || prior.amount()!=amount) throw new IllegalArgumentException("conflict");
                return new Delta<>(prior,"retry","unchanged");
            }
            if (tx.first("SELECT player FROM player_settings WHERE player=? AND setting='no-pay'",r->r.getString(1),to).isPresent())
                throw new IllegalArgumentException("denied");
            var transfer=new Transfer(request,from,to,amount,currency,"pay",System.currentTimeMillis());
            long a=amount(tx,from,currency), b=amount(tx,to,currency);
            put(tx,from,currency,Math.subtractExact(a,amount));
            long credit=Math.addExact(b,amount);
            ensureRefundRoom(tx,to,currency,credit);
            put(tx,to,currency,credit);
            append(tx,transfer);
            return new Delta<>(transfer,currency+" "+a+" "+b,currency+" "+(a-amount)+" "+(b+amount));
        });
    }
    public CompletableFuture<Long> adjust(Actor actor,UUID player,String op,long amount,String currency) {
        if (amount<0) throw new IllegalArgumentException("invalid");
        return db.change(actor,player.toString(),"balance."+op,currency,tx -> {
            if (!actor.console()) {
                if (access==null) throw new IllegalArgumentException("denied");
                access.guard(tx,actor,player,"rivecore.economy.admin");
            }
            if ((op.equals("set") || op.equals("reset")) && tx.first(
                    "SELECT 1 FROM command_uses WHERE player=? AND currency=? AND pending=1 AND cost>0",
                    row->true,player,currency).isPresent()) throw new IllegalArgumentException("limit");
            long current=amount(tx,player,currency);
            long next=switch(op) {
                case "give" -> Math.addExact(current,amount);
                case "take" -> Math.subtractExact(current,amount);
                case "set" -> amount;
                case "reset" -> unit(currency).initial();
                default -> throw new IllegalArgumentException("usage");
            };
            if (next>current) ensureRefundRoom(tx,player,currency,next);
            put(tx,player,currency,next);
            append(tx,new Transfer(UUID.randomUUID(),actor.console()?new UUID(0,0):UUID.fromString(actor.id()),
                    player,next-current,currency,op,System.currentTimeMillis()));
            return new Delta<>(next,""+current,""+next);
        });
    }
    public CompletableFuture<Boolean> toggle(UUID player) {
        return db.write(tx -> {
            if (tx.update("DELETE FROM player_settings WHERE player=? AND setting='no-pay'",player)>0) return true;
            tx.update("INSERT INTO player_settings VALUES (?,'no-pay','true')",player);
            return false;
        });
    }
    @Override public CompletableFuture<List<Transfer>> history(UUID id,int offset) {
        if (offset<0) throw new IllegalArgumentException("invalid");
        return db.read(tx -> tx.rows("SELECT * FROM transactions WHERE sender=? OR recipient=? ORDER BY recorded DESC,id LIMIT 20 OFFSET ?",
                Ledger::row,id,id,offset));
    }
    public record Standing(UUID id,String name,long amount) {}
    public CompletableFuture<List<Standing>> standings(String currency) {
        long seed=unit(currency).initial();
        return db.read(tx -> tx.rows("SELECT p.id,p.username,COALESCE(b.amount,?) AS total FROM players p LEFT JOIN balances b ON "
                +"p.id=b.player AND b.currency=? ORDER BY total DESC,p.id LIMIT 10",r->new Standing(UUID.fromString(r.getString(1)),r.getString(2),r.getLong(3)),seed,currency));
    }
    public CompletableFuture<List<String>> top(String currency) {
        return standings(currency).thenApply(rows->rows.stream().map(r->r.name()+" "+format(r.amount())).toList());
    }
}
