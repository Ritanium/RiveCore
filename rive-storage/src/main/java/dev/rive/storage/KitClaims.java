package dev.rive.storage;

import dev.rive.common.*;
import java.io.*;
import java.sql.SQLException;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/** Reservations are persisted before inventory mutation. Only the owning token can settle one. */
public final class KitClaims {
    public record Kit(String name,String contents,long cooldown) {}
    public record Claim(UUID token,UUID player,String kit,long deadline) {}
    private final Database db;
    private final Clock clock;
    public KitClaims(Database db,Clock clock) {this.db=db;this.clock=clock;}

    /** Check framing before Paper allocates the array and the individual item buffers. */
    public static byte[] bytes(String encoded) {
        if (encoded.length()>65535) throw new IllegalArgumentException("invalid");
        try {
            byte[] bytes=Base64.getDecoder().decode(encoded);
            try (var data=new DataInputStream(new ByteArrayInputStream(bytes))) {
                if (data.readUnsignedByte()!=1) throw new IOException();
                int count=data.readInt();
                if (count<1 || count>36) throw new IOException();
                for(int i=0;i<count;i++) {
                    int n=data.readInt();
                    if (n<1 || n>data.available()) throw new IOException();
                    data.skipNBytes(n);
                }
                if (data.available()!=0) throw new IOException();
                return bytes;
            }
        } catch (IOException | IllegalArgumentException ex) {throw new IllegalArgumentException("invalid",ex);}
    }

    private Kit find(Sql tx,String name) throws SQLException {
        return tx.first("SELECT contents,cooldown FROM kits WHERE id=?",r->new Kit(name,r.getString(1),r.getLong(2)),name)
                .orElseThrow(()->new IllegalArgumentException("unknown"));
    }
    private void available(Sql tx,UUID player,String kit,long now) throws SQLException {
        if (tx.first("SELECT 1 FROM kit_cooldowns WHERE player=? AND kit=? AND (expires>? OR pending_until>?)",
                r->true,player,kit,now,now).isPresent()) throw new IllegalArgumentException("limit");
    }
    public CompletableFuture<Kit> load(UUID player,String name) {
        return db.read(tx->{
            available(tx,player,name,clock.millis());
            return find(tx,name);
        });
    }
    public CompletableFuture<Claim> reserve(UUID player,Kit kit) {
        return db.write(tx->{
            if (kit.cooldown<0 || !kit.equals(find(tx,kit.name))) throw new IllegalArgumentException("conflict");
            long now=clock.millis();
            available(tx,player,kit.name,now);
            var claim=new Claim(UUID.randomUUID(),player,kit.name,now+30000);
            long end=kit.cooldown==Long.MAX_VALUE?Long.MAX_VALUE:Math.addExact(now,kit.cooldown);
            tx.update("DELETE FROM kit_cooldowns WHERE player=? AND kit=?",player,kit.name);
            tx.update("INSERT INTO kit_cooldowns (player,kit,expires,claim_id,pending_until) VALUES (?,?,?,?,?)",
                    player,kit.name,end,claim.token,claim.deadline);
            return claim;
        });
    }
    public boolean valid(Claim claim) {return clock.millis()<claim.deadline;}
    public CompletableFuture<Boolean> settle(Claim claim,boolean delivered) {
        String action=delivered?"UPDATE kit_cooldowns SET claim_id=NULL,pending_until=NULL":"DELETE FROM kit_cooldowns";
        return db.write(tx->tx.update(action+" WHERE player=? AND kit=? AND claim_id=?",
                claim.player,claim.kit,claim.token)==1);
    }
    public static void delete(Sql tx,String key) throws SQLException {
        if (tx.first("SELECT 1 FROM kit_cooldowns WHERE kit=? AND pending_until>?",r->true,key,System.currentTimeMillis())
                .isPresent()) throw new IllegalArgumentException("conflict");
        if (tx.update("DELETE FROM kits WHERE id=?",key)==0) throw new IllegalArgumentException("unknown");
        tx.update("DELETE FROM kit_cooldowns WHERE kit=?",key);
    }
}
