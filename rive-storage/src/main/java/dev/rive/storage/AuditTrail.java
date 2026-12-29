package dev.rive.storage;

import dev.rive.api.AuditService;
import dev.rive.common.*;
import java.util.*;
import java.util.concurrent.*;

public final class AuditTrail implements AuditService {
    private final Database db;
    public AuditTrail(Database db) { this.db=db; }
    /** Do not release private data until the metadata row commits. Never persist a command line or its result. */
    public <T> CompletionStage<T> read(Actor actor,UUID subject,String label,CompletionStage<T> result) {
        String action="read."+Inputs.name(label);
        return result.thenCompose(value->record(actor,subject,action,"ok").thenApply(done->value));
    }
    public CompletableFuture<Integer> denied(Actor actor,UUID subject,String label) {
        return record(actor,subject,"command."+Inputs.name(label),"denied");
    }
    private CompletableFuture<Integer> record(Actor actor,UUID subject,String action,String outcome) {
        return db.write(tx->{
            int written=tx.update("INSERT INTO audit_logs VALUES (?,?,?,?,?,?,?,?,?,?,?)",
                    UUID.randomUUID(),actor.id(),actor.name(),subject==null?db.server():subject.toString(),
                    action,"","","",db.server(),System.currentTimeMillis(),outcome);
            if (written!=1) throw new java.sql.SQLException("Missing audit entry");
            return written;
        });
    }
    @Override public CompletableFuture<List<Entry>> search(Query query) {
        String column=switch(query.field()) {
            case ALL -> "";
            case SUBJECT -> "subject_id";
            case ACTOR -> "actor";
            case ACTION -> "action_name";
            case SERVER -> "server_name";
        };
        String where=column.isEmpty()?"":" AND "+column+"=?";
        var args=new ArrayList<Object>();
        args.add(query.fromInclusive());
        args.add(query.toExclusive());
        if (!column.isEmpty()) args.add(query.value());
        args.add(query.limit());
        return db.read(tx->tx.rows("SELECT correlation,actor,actor_name,subject_id,action_name,server_name,recorded,outcome "+
                "FROM audit_logs WHERE recorded>=? AND recorded<?"+where+" ORDER BY recorded DESC,correlation DESC LIMIT ?",
                r->new Entry(UUID.fromString(r.getString(1)),r.getString(2),r.getString(3),r.getString(4),r.getString(5),
                        r.getString(6),r.getLong(7),r.getString(8)),args.toArray()));
    }
}
