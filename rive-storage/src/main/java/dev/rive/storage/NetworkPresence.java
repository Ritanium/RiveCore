package dev.rive.storage;

import dev.rive.api.NetworkService.Server;
import java.sql.SQLException;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/** A login owns one presence row across backends. Only its session may hide or remove it. */
public final class NetworkPresence {
    public record Online(UUID id,String username,String server) {}
    private final Database db;
    private final String server;
    private final Clock clock;
    private final long lifetime;
    public NetworkPresence(Database db,Clock clock,int heartbeatSeconds) {
        if (heartbeatSeconds<5 || heartbeatSeconds>300) throw new IllegalArgumentException("heartbeat");
        this.db=db;
        this.server=db.server();
        this.clock=clock;
        lifetime=heartbeatSeconds*3000L;
    }

    private static void recount(Sql tx,String server) throws SQLException {
        tx.update("UPDATE servers SET online_count=(SELECT COUNT(*) FROM presence WHERE server_name=? AND username<>'') WHERE id=?",
                server,server);
    }
    static void join(Sql tx,String server,UUID player,UUID session,String username,long now) throws SQLException {
        var previous=tx.first("SELECT p.server_name,s.started FROM presence p JOIN player_sessions s ON s.id=p.session_id WHERE p.id=?",
                row->Map.entry(row.getString(1),row.getLong(2)),player);
        if (previous.isPresent() && previous.get().getValue()>now) throw new IllegalArgumentException("conflict");
        tx.update("DELETE FROM presence WHERE id=?",player);
        tx.update("INSERT INTO presence(id,server_name,username,session_id) VALUES (?,?,?,?)",player,server,username,session);
        if (previous.isPresent() && !previous.get().getKey().equals(server)) recount(tx,previous.get().getKey());
        recount(tx,server);
    }
    static void leave(Sql tx,UUID player,UUID session) throws SQLException {
        var owner=tx.first("SELECT server_name FROM presence WHERE id=? AND session_id=?",r->r.getString(1),player,session);
        if (owner.isPresent()) {
            tx.update("DELETE FROM presence WHERE id=? AND session_id=?",player,session);
            recount(tx,owner.get());
        }
    }
    public CompletableFuture<Boolean> visibility(UUID player,UUID session,String username,boolean hidden) {
        return db.write(tx->{
            if (tx.update("UPDATE presence SET username=? WHERE id=? AND session_id=? AND server_name=?",
                    hidden?"":username,player,session,server)==0) return false;
            recount(tx,server);
            return true;
        });
    }

    public CompletableFuture<Void> reset() {
        return db.write(tx->{
            tx.update("DELETE FROM presence WHERE server_name=?",server);
            tx.update("DELETE FROM servers WHERE id=?",server);
            return null;
        });
    }
    public CompletableFuture<List<Server>> heartbeat(int capacity,double tps,Set<UUID> connected) {
        long sampled=clock.millis();
        Set<UUID> online=Set.copyOf(connected);
        return db.write(tx->{
            // Repair a missed logout after a storage outage. A newer login may have committed after sampling.
            var previous=tx.rows("SELECT p.id,p.session_id FROM presence p JOIN player_sessions s ON p.session_id=s.id "
                    +"WHERE p.server_name=? AND s.started<?",r->Map.entry(UUID.fromString(r.getString(1)),r.getString(2)),
                    server,sampled);
            for (var player:previous) if (!online.contains(player.getKey()))
                tx.update("DELETE FROM presence WHERE id=? AND session_id=?",player.getKey(),player.getValue());
            long now=clock.millis();
            tx.update("DELETE FROM servers WHERE id=?",server);
            tx.update("INSERT INTO servers(id,heartbeat,online_count,capacity,tps,valid_until) VALUES (?,?,0,?,?,?)",
                    server,now,capacity,tps,now+lifetime);
            recount(tx,server);
            return servers(tx,now);
        });
    }
    private static List<Server> servers(Sql tx,long now) throws SQLException {
        return tx.rows("SELECT id,heartbeat,online_count,capacity,tps FROM servers WHERE valid_until>? ORDER BY id",
                r->new Server(r.getString(1),r.getLong(2),r.getInt(3),r.getInt(4),r.getDouble(5)),now);
    }
    public CompletableFuture<List<Server>> servers() {return db.read(tx->servers(tx,clock.millis()));}
    public CompletableFuture<List<Online>> online(String name,int offset) {
        if (name.length()>64 || offset<0 || offset>1000000) throw new IllegalArgumentException("invalid");
        return db.read(tx->tx.rows("SELECT p.id,p.username,p.server_name FROM presence p JOIN servers s ON p.server_name=s.id "
                +"WHERE s.valid_until>? AND p.username<>'' AND (LOWER(p.username)=? OR ?='') ORDER BY p.username,p.id LIMIT 100 OFFSET ?",
                r->new Online(UUID.fromString(r.getString(1)),r.getString(2),r.getString(3)),clock.millis(),name.toLowerCase(Locale.ROOT),name,offset));
    }
}
