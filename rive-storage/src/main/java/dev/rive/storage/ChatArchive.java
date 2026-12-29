package dev.rive.storage;

import dev.rive.api.ReportService.Report;
import dev.rive.common.Inputs;
import java.sql.SQLException;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/** The ticket keeps an expiring reference, never another copy of the chat body. */
public final class ChatArchive {
    public static final long REPORT_WINDOW=300_000L;
    public record Snapshot(UUID id,UUID author,String text,long recorded,long expires,String server) {
        public boolean recent(long now) {return recorded<=now && now<expires && now-recorded<REPORT_WINDOW;}
        String reference() {return "chat:"+id+":"+expires;}
        void verify(Sql tx,String backend,long now) throws SQLException {
            if (!server.equals(backend) || !recent(now) ||
                    tx.first("SELECT message FROM chat_snapshots WHERE id=? AND player=? AND recorded=? AND server_name=?",
                            r->r.getString(1),id,author,recorded,server).filter(text::equals).isEmpty())
                throw new IllegalArgumentException("conflict");
        }
    }
    private final Database db;
    private final long retention;
    private final Clock clock;
    public ChatArchive(Database db,long retention,Clock clock) {
        if (retention<=0 || retention>Long.MAX_VALUE/2) throw new IllegalArgumentException("retention");
        this.db=db;
        this.retention=retention;
        this.clock=clock;
    }
    public CompletableFuture<Snapshot> record(UUID author,String text) {
        long now=clock.millis();
        var item=new Snapshot(UUID.randomUUID(),author,text,now,now+retention,db.server());
        return db.write(tx->{
            tx.update("INSERT INTO chat_snapshots VALUES (?,?,?,?,?)",item.id(),author,text,now,item.server());
            return item;
        });
    }
    public CompletableFuture<List<String>> history(UUID author) {
        return db.read(tx->tx.rows("SELECT message FROM chat_snapshots WHERE player=? AND recorded>? "
                +"ORDER BY recorded DESC,id LIMIT 30",r->r.getString(1),author,clock.millis()-retention));
    }
    public CompletableFuture<Integer> purge() {
        return db.write(tx->tx.update("DELETE FROM chat_snapshots WHERE server_name=? AND recorded<=?",db.server(),clock.millis()-retention));
    }
    public CompletableFuture<Optional<String>> evidence(Report report) {
        var parts=report.evidence().split(":",-1);
        if (!report.category().equals("chat") || parts.length!=3 || !parts[0].equals("chat"))
            return CompletableFuture.completedFuture(Optional.empty());
        var id=Inputs.accountId(parts[1]);
        long expires=Long.parseLong(parts[2]);
        return db.read(tx->{
            long now=clock.millis();
            if (expires<=now) return Optional.empty();
            return tx.first("SELECT message FROM chat_snapshots WHERE id=? AND player=? AND server_name=? AND recorded>?",
                    r->r.getString(1),id,report.target(),report.server(),now-retention);
        });
    }
}
