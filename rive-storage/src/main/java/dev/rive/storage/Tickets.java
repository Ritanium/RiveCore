package dev.rive.storage;

import dev.rive.api.ReportService;
import dev.rive.common.*;
import dev.rive.storage.Database.Delta;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;

public final class Tickets implements ReportService {
    private final Database db;
    private final Database.Journal journal;
    private final long cooldown;
    public Tickets(Database db,long cooldown) {this(db,cooldown,db.journal());}
    Tickets(Database db,long cooldown,Database.Journal journal) {
        this.journal=journal;this.db=db;this.cooldown=cooldown;}
    private static Report row(ResultSet r) throws SQLException {
        return new Report(UUID.fromString(r.getString(1)),r.getString(2),r.getString(3),r.getString(4),
                r.getString(5),r.getInt(6),r.getLong(7),r.getString(8),r.getLong(9),r.getString(10),r.getString(11),r.getString(12));
    }
    public CompletableFuture<UUID> submit(Actor actor,String target,String category,String message,int priority,String evidence) {
        if (actor.id().equals(target)) throw new IllegalArgumentException("invalid");
        if (!evidence.isEmpty()) {
            var uri=java.net.URI.create(Inputs.text(evidence));
            if (!"https".equals(uri.getScheme()) || uri.getHost()==null || uri.getUserInfo()!=null)
                throw new IllegalArgumentException("invalid");
        }
        return journal.change(actor,target,"report.create",Inputs.text(message),tx->{
            long now=System.currentTimeMillis();
            if (tx.first("SELECT id FROM reports WHERE creator=? AND (created>? OR (target=? AND category=? AND resolved=0))",
                    r->r.getString(1),actor.id(),now-cooldown,target,category).isPresent()) throw new IllegalArgumentException("limit");
            var id=UUID.randomUUID();
            tx.update("INSERT INTO reports VALUES (?,?,?,?,?,?,?,?,?,?,?,?)",id,actor.id(),target,category,message,
                    priority,now,"",0,"",journal.server(),evidence);
            return new Delta<>(id,"",id.toString());
        });
    }
    public CompletableFuture<UUID> process(Actor actor,UUID id,boolean close,String resolution) {
        return journal.change(actor,id.toString(),close?"report.resolve":"report.claim",resolution,tx->{
            var item=tx.first("SELECT * FROM reports WHERE id=?",Tickets::row,id).orElseThrow();
            if (item.resolved()!=0 || !item.assignee().isEmpty() && !actor.console() && !actor.id().equals(item.assignee()))
                throw new IllegalArgumentException("conflict");
            tx.update("UPDATE reports SET assignee=?,resolved=?,resolution=? WHERE id=?",actor.id(),
                    close?System.currentTimeMillis():0,resolution,id);
            return new Delta<>(id,item.toString(),actor.id()+" "+resolution);
        });
    }
    @Override public CompletableFuture<List<Report>> open(int offset) {
        if (offset<0) throw new IllegalArgumentException("invalid");
        return db.read(tx->tx.rows("SELECT * FROM reports WHERE resolved=0 ORDER BY priority DESC,created,id LIMIT 90 OFFSET ?",Tickets::row,offset));
    }
    @Override public CompletableFuture<Optional<Report>> report(UUID id) {
        return db.read(tx->tx.first("SELECT * FROM reports WHERE id=?",Tickets::row,id));
    }
    public CompletableFuture<List<Report>> history(Actor actor) {
        return db.read(tx->tx.rows("SELECT * FROM reports WHERE creator=? ORDER BY created DESC LIMIT 30",Tickets::row,actor.id()));
    }
}
