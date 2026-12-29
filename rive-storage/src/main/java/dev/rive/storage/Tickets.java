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
    private final Map<String,String> permissions;
    public Tickets(Database db,long cooldown) {this(db,cooldown,Map.of());}
    public Tickets(Database db,long cooldown,Map<String,String> permissions) {
        this(db,cooldown,db.journal(),permissions);
    }
    Tickets(Database db,long cooldown,Database.Journal journal) {this(db,cooldown,journal,Map.of());}
    private Tickets(Database db,long cooldown,Database.Journal journal,Map<String,String> permissions) {
        if (cooldown<0) throw new IllegalArgumentException("cooldown");
        this.journal=journal;
        this.db=db;
        this.cooldown=cooldown;
        this.permissions=Map.copyOf(permissions);
    }
    private String node(String label) {
        return permissions.getOrDefault(label,"rivecore.command."+label);
    }
    private static Report row(ResultSet r) throws SQLException {
        return new Report(UUID.fromString(r.getString(1)),r.getString(2),r.getString(3),r.getString(4),
                r.getString(5),r.getInt(6),r.getLong(7),r.getString(8),r.getLong(9),r.getString(10),r.getString(11),r.getString(12));
    }
    public CompletableFuture<UUID> submit(Actor actor,String target,String category,String message,int priority,String evidence) {
        if (!evidence.isEmpty()) {
            var uri=java.net.URI.create(Inputs.text(evidence));
            if (!"https".equals(uri.getScheme()) || uri.getHost()==null || uri.getUserInfo()!=null)
                throw new IllegalArgumentException("invalid");
        }
        return submit(actor,target,category,message,priority,evidence,null);
    }
    public CompletableFuture<UUID> submitChat(Actor actor,ChatArchive.Snapshot snapshot,String reason,int priority) {
        if (actor.console()) throw new IllegalArgumentException("player");
        return submit(actor,snapshot.author().toString(),"chat",reason,priority,snapshot.reference(),snapshot);
    }
    private CompletableFuture<UUID> submit(Actor actor,String target,String category,String message,int priority,
                                            String evidence,ChatArchive.Snapshot snapshot) {
        String subject=target.isEmpty()?"":Inputs.accountId(target);
        String kind=Inputs.name(category);
        String body=Inputs.text(message);
        if (actor.id().equals(subject) || priority<0) throw new IllegalArgumentException("invalid");
        var id=UUID.randomUUID();
        return journal.change(actor,id.toString(),"report.create","",tx->{
            long now=System.currentTimeMillis();
            if (snapshot!=null) snapshot.verify(tx,journal.server(),now);
            if (tx.first("SELECT id FROM reports WHERE creator=? AND (created>? OR (target=? AND category=? AND resolved=0))",
                    r->r.getString(1),actor.id(),now-cooldown,subject,kind).isPresent()) throw new IllegalArgumentException("limit");
            if (tx.update("INSERT INTO reports VALUES (?,?,?,?,?,?,?,?,?,?,?,?)",id,actor.id(),subject,kind,body,
                    priority,now,"",0,"",journal.server(),evidence)!=1) throw new SQLException("Missing report");
            return new Delta<>(id,"",kind+" "+priority);
        });
    }

    public CompletableFuture<UUID> process(Actor actor,UUID id,boolean close,String resolution) {
        return change(actor,id,close?"closereport":"claimreport",actor.id(),resolution,null);
    }
    public CompletableFuture<UUID> assign(Actor actor,UUID id,UUID staff) {
        return change(actor,id,"assignreport",staff.toString(),"",null);
    }
    public CompletableFuture<UUID> confirm(Actor actor,Report expected,String label,UUID staff,String response) {
        String handler=label.equals("assignreport")?Objects.requireNonNull(staff).toString():actor.id();
        return change(actor,expected.id(),label,handler,response,expected);
    }
    private static boolean involved(Report item,String id) {
        return item.creator().equals(id) || item.target().equals(id);
    }
    private CompletableFuture<UUID> change(Actor actor,UUID id,String label,String handler,String response,Report expected) {
        String action=switch(label) {
            case "claimreport" -> "report.claim";
            case "assignreport" -> "report.assign";
            case "closereport" -> "report.resolve";
            default -> throw new IllegalArgumentException("invalid");
        };
        boolean assign=label.equals("assignreport"), close=label.equals("closereport");
        return journal.change(actor,id.toString(),action,"",tx->{
            var item=tx.first("SELECT * FROM reports WHERE id=?",Tickets::row,id)
                    .orElseThrow(()->new IllegalArgumentException("unknown"));
            if (item.resolved()!=0 || expected!=null && !expected.equals(item)
                    || !item.assignee().isEmpty() && !actor.console() && !actor.id().equals(item.assignee())
                    || !close && handler.equals(item.assignee())) throw new IllegalArgumentException("conflict");
            long now=System.currentTimeMillis();
            if (!actor.console() || assign) {
                var graph=Access.graph(tx);
                var context=Map.of("server",journal.server());
                if (!actor.console() && (involved(item,actor.id()) || !Access.load(tx,UUID.fromString(actor.id()),graph)
                        .at(context,now).check(node(label)).allowed())) throw new IllegalArgumentException("denied");
                if (assign && (involved(item,handler) || !Access.load(tx,UUID.fromString(handler),graph)
                        .at(context,now).check(node("claimreport")).allowed())) throw new IllegalArgumentException("denied");
            }
            String resolution=close?Inputs.text(response):"";
            if (tx.update("UPDATE reports SET assignee=?,resolved=?,resolution=? WHERE id=? AND resolved=0 AND assignee=?",
                    handler,close?now:0,resolution,id,item.assignee())!=1) throw new IllegalArgumentException("conflict");
            return new Delta<>(id,item.assignee(),handler+(close?" resolved":""));
        });
    }
    @Override public CompletableFuture<List<Report>> open(int offset) {
        if (offset<0) throw new IllegalArgumentException("invalid");
        return db.read(tx->tx.rows("SELECT * FROM reports WHERE resolved=0 ORDER BY priority DESC,created,id LIMIT 90 OFFSET ?",Tickets::row,offset));
    }
    public CompletableFuture<List<Report>> closed(int offset) {
        if (offset<0) throw new IllegalArgumentException("invalid");
        return db.read(tx->tx.rows("SELECT * FROM reports WHERE resolved>0 ORDER BY resolved DESC,id LIMIT 90 OFFSET ?",Tickets::row,offset));
    }
    @Override public CompletableFuture<Optional<Report>> report(UUID id) {
        return db.read(tx->tx.first("SELECT * FROM reports WHERE id=?",Tickets::row,id));
    }
    public CompletableFuture<List<Report>> history(Actor actor) {
        return db.read(tx->tx.rows("SELECT * FROM reports WHERE creator=? ORDER BY created DESC LIMIT 30",Tickets::row,actor.id()));
    }
}
