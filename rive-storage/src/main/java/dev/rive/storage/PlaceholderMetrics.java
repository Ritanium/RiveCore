package dev.rive.storage;

import java.util.*;
import java.util.concurrent.CompletableFuture;

/** Bulk read for the optional, viewer-aware expansion. No per-placeholder queries. */
public final class PlaceholderMetrics {
    public record Stats(long firstJoin,long lastSeen,long played,long balance,long cases) {}
    public record Snapshot(Map<UUID,Stats> players,long openReports) {
        public Snapshot {players=Map.copyOf(players);}
    }
    private final Database db;
    public PlaceholderMetrics(Database db) { this.db=db; }
    public CompletableFuture<Snapshot> read(Collection<UUID> players,String currency,long initial,boolean cases,boolean reports) {
        var ids=List.copyOf(players);
        return db.read(tx->{
            long count=reports?tx.first("SELECT COUNT(*) FROM reports WHERE resolved=0",r->r.getLong(1)).orElseThrow():0;
            var values=new HashMap<UUID,Stats>();
            for (int i=0;i<ids.size();i+=128) {
                var batch=ids.subList(i,Math.min(i+128,ids.size()));
                var args=new ArrayList<Object>();
                String balance="0",join="";
                if (!currency.isEmpty()) {
                    balance="COALESCE(b.amount,?)";
                    join=" LEFT JOIN balances b ON b.player=p.id AND b.currency=?";
                    args.add(initial);
                    args.add(currency);
                }
                args.addAll(batch);
                String sql="SELECT p.id,p.first_join,p.last_seen,p.played,"+balance+","+
                        (cases?"(SELECT COUNT(*) FROM punishments c WHERE c.player=p.id)":"0")+
                        " FROM players p"+join+" WHERE p.id IN ("+String.join(",",Collections.nCopies(batch.size(),"?"))+")";
                for (var item:tx.rows(sql,r->Map.entry(UUID.fromString(r.getString(1)),
                        new Stats(r.getLong(2),r.getLong(3),r.getLong(4),r.getLong(5),r.getLong(6))),args.toArray()))
                    values.put(item.getKey(),item.getValue());
            }
            return new Snapshot(values,count);
        });
    }
}
