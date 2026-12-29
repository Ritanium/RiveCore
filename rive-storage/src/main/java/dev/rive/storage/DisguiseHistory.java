package dev.rive.storage;

import dev.rive.common.Actor;
import dev.rive.common.Inputs;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/** Validated presentation requests. Applying them still requires a live, authorized Paper session. */
public final class DisguiseHistory {
    private final Database db;
    public DisguiseHistory(Database db) {this.db=db;}

    public record Entry(Instant time,String nickname,String rank,String skin) {}
    public CompletableFuture<List<Entry>> recent(UUID id) {
        return db.read(tx->tx.rows("SELECT recorded,nickname,visual_rank,skin_key FROM disguises WHERE player=? ORDER BY recorded DESC,id LIMIT 50",
                r->new Entry(Instant.ofEpochMilli(r.getLong(1)),r.getString(2),r.getString(3),r.getString(4)),id));
    }
    public CompletableFuture<Boolean> request(Actor actor,String command,String nickname,String rank,String skin) {
        UUID player=UUID.fromString(actor.id());
        if (!nickname.isEmpty() && !nickname.matches("[A-Za-z0-9_]{3,16}")) throw new IllegalArgumentException("invalid");
        if (rank!=null && (nickname.isEmpty() || !rank.equals(Inputs.name(rank)))) throw new IllegalArgumentException("invalid");
        if (skin!=null && (!nickname.isEmpty() || !skin.equals(Inputs.name(skin)))) throw new IllegalArgumentException("invalid");
        return db.change(actor,player.toString(),"disguise",command,tx->{
            if (!nickname.isEmpty() && tx.first("SELECT id FROM players WHERE lookup_name=?",r->true,
                    nickname.toLowerCase(Locale.ROOT)).isPresent()) throw new IllegalArgumentException("conflict");
            tx.update("INSERT INTO disguises (id,player,nickname,recorded,visual_rank,skin_key) VALUES (?,?,?,?,?,?)",
                    UUID.randomUUID(),player,nickname,System.currentTimeMillis(),rank,skin);
            return new Database.Delta<>(true,"",String.join(" ",nickname,Objects.toString(rank,""),Objects.toString(skin,"")).trim(),"requested");
        });
    }
}
