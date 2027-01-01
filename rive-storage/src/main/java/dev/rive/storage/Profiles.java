package dev.rive.storage;

import dev.rive.api.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.sql.*;

public final class Profiles implements ProfileService, RiveAPI {
    private final Database db;
    private final Observations observations;
    private final boolean network;
    private final ProfileRetention retention;
    private final LongSupplier clock;
    public Profiles(Database db) {this(db,false);}
    public Profiles(Database db,boolean network) {this(db,network,ProfileRetention.KEEP_ALL);}
    public Profiles(Database db,boolean network,ProfileRetention retention) {
        this(db,network,retention,System::currentTimeMillis);
    }
    Profiles(Database db,boolean network,ProfileRetention retention,LongSupplier clock) {
        this.db=db;
        this.network=network;
        this.retention=retention;
        this.clock=clock;
        observations=new Observations(db,clock);
    }
    public Observations observations() { return observations; }
    @Override public Map<String,String> serverContext() {return Map.of("server",db.server());}
    @Override public ProfileService profiles() { return this; }
    @Override public AutoCloseable subscribe(Consumer<Change> consumer) { return observations.subscribe(consumer); }

    private static Profile profile(ResultSet rs) throws SQLException {
        return new Profile(UUID.fromString(rs.getString("id")), rs.getString("username"),
                rs.getLong("first_join"), rs.getLong("last_seen"), rs.getLong("played"));
    }
    @Override public CompletableFuture<Optional<Profile>> find(UUID id) {
        return db.read(tx -> tx.first("SELECT * FROM players WHERE id=?", Profiles::profile, id));
    }
    @Override public CompletableFuture<Optional<Profile>> lookup(String key) {
        if (key.length() == 36) return find(UUID.fromString(key));
        return db.read(tx -> {
            var rows = tx.rows("SELECT * FROM players WHERE lookup_name=? ORDER BY last_seen DESC LIMIT 2",
                    Profiles::profile, key.toLowerCase(Locale.ROOT));
            if (rows.size() > 1) throw new IllegalArgumentException("ambiguous");
            return rows.stream().findFirst();
        });
    }
    public record NameChange(String name,long recorded) {}
    public record CompletedSession(String server,long started,long ended) {}

    public CompletableFuture<Integer> purgeExpiredHistory() {
        if (!retention.enabled()) return CompletableFuture.completedFuture(0);
        return db.write(tx->retention.purge(tx,clock.getAsLong()));
    }

    // Apply the same boundary when paging an already loaded menu.
    public boolean retained(NameChange name) {return name.recorded()>=retention.nameCutoff(clock.getAsLong());}
    public boolean retained(CompletedSession session) {return session.ended()>=retention.sessionCutoff(clock.getAsLong());}

    /** Bounded, single-account history for the in-game viewer. Never expose session tokens. */
    public CompletableFuture<List<NameChange>> names(UUID id) {
        return db.read(tx->tx.rows(
                "SELECT username,recorded FROM username_history WHERE player=? AND recorded>=? ORDER BY recorded DESC LIMIT 100",
                r->new NameChange(r.getString(1),r.getLong(2)),id,retention.nameCutoff(clock.getAsLong())));
    }

    public CompletableFuture<List<CompletedSession>> completedSessions(UUID id) {
        return db.read(tx->tx.rows(
                "SELECT server_name,started,ended FROM player_sessions WHERE player=? AND ended>=? "
                        +"ORDER BY started DESC,id DESC LIMIT 100",
                r->new CompletedSession(r.getString(1),r.getLong(2),r.getLong(3)),id,retention.sessionCutoff(clock.getAsLong())));
    }

    public CompletableFuture<UUID> resolve(String key) {
        if (key.length() == 36) return CompletableFuture.completedFuture(UUID.fromString(key));
        return lookup(key).thenApply(p -> p.orElseThrow(() -> new IllegalArgumentException("unknown")).id());
    }
    public CompletableFuture<Profile> join(UUID id, String name, UUID session, long now) {
        String lookup = name.toLowerCase(Locale.ROOT);
        return db.write(tx -> {
            var old = tx.first("SELECT * FROM players WHERE id=?", Profiles::profile, id);
            if (old.isEmpty()) tx.update("INSERT INTO players VALUES (?,?,?,?,?,0)", id, name, lookup, now, now);
            else tx.update("UPDATE players SET username=?,lookup_name=?,last_seen=? WHERE id=?", name, lookup, now, id);
            if (old.isEmpty() || !old.get().name().equals(name))
                tx.update("INSERT INTO username_history VALUES (?,?,?)", id, name, now);
            tx.update("INSERT INTO player_sessions VALUES (?,?,?,?,NULL)", session, id, db.server(), now);
            if (network) NetworkPresence.join(tx,db.server(),id,session,name,now);
            return tx.first("SELECT * FROM players WHERE id=?", Profiles::profile, id).orElseThrow();
        }).thenApply(loaded->{observations.loaded(id);return loaded;});
    }
    public CompletableFuture<Integer> leave(UUID id, UUID session, long now) {
        return db.write(tx -> {
            var start = tx.first("SELECT started FROM player_sessions WHERE id=? AND player=? AND ended IS NULL",
                    r -> r.getLong(1), session, id);
            if (start.isEmpty()) return 0;
            tx.update("UPDATE player_sessions SET ended=? WHERE id=?", now, session);
            if (network) NetworkPresence.leave(tx,id,session);
            return tx.update("UPDATE players SET last_seen=CASE WHEN last_seen>? THEN last_seen ELSE ? END,played=played+? WHERE id=?",
                    now,now,Math.max(0,now-start.get()),id);
        });
    }
}
