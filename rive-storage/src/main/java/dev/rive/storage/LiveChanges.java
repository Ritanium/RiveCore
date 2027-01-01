package dev.rive.storage;

import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/** Durable cache invalidations. Keep only the most recent revision per subject and category. */
public record LiveChanges(long revision, boolean graph, boolean allSanctions, Set<UUID> accounts, Set<UUID> sanctions) {
    private record Item(String category,String subject,long revision) {}
    public static boolean accountAction(String action) {
        return action.startsWith("grant.") || action.equals("permission.user");
    }
    public static boolean graphAction(String action) {
        return action.startsWith("rank.") || action.startsWith("permission.") && !accountAction(action);
    }
    /** Local commits are delivered before the mutation stage completes. */
    public static AutoCloseable watchPolicy(Database db,Consumer<Set<UUID>> refresh,Runnable reload) {
        return db.subscribe(event->{
            if (accountAction(event.action())) refresh.accept(Set.of(UUID.fromString(event.subject())));
            else if (graphAction(event.action())) reload.run();
        });
    }
    /** A graph change subsumes every account change in this revision range. */
    public void refreshPolicy(Consumer<Set<UUID>> refresh,Runnable reload) {
        if (graph) reload.run();
        else if (!accounts.isEmpty()) refresh.accept(accounts);
    }
    static void record(Sql tx,String action,String subject) throws SQLException {
        String category;
        if (accountAction(action)) category="account";
        else if (graphAction(action)) {
            category="graph";
            subject="*";
        } else if (action.startsWith("punish.") && !action.equals("punish.evidence")) category="sanction";
        else return;
        tx.update("DELETE FROM live_revisions WHERE category=? AND subject_id=?",category,subject);
        tx.update("INSERT INTO live_revisions SELECT ?,?,revision FROM rive_lock WHERE id=1",category,subject);
    }
    public static CompletableFuture<LiveChanges> after(Database db,long last) {
        return db.read(tx->{
            var items=tx.rows("SELECT category,subject_id,revision FROM live_revisions WHERE revision>? ORDER BY revision DESC LIMIT 257",
                    r->new Item(r.getString(1),r.getString(2),r.getLong(3)),last);
            if (items.isEmpty()) return new LiveChanges(last,false,false,Set.of(),Set.of());
            long version=items.getFirst().revision;
            if (items.size()>256) return new LiveChanges(version,true,true,Set.of(),Set.of());
            Set<UUID> accounts=new HashSet<>(),sanctions=new HashSet<>();
            boolean graph=false;
            for (var item:items) switch (item.category) {
                case "graph" -> graph=true;
                case "account" -> accounts.add(UUID.fromString(item.subject));
                case "sanction" -> sanctions.add(UUID.fromString(item.subject));
                default -> throw new SQLException("Invalid cache category");
            }
            return new LiveChanges(version,graph,false,Set.copyOf(accounts),Set.copyOf(sanctions));
        });
    }
}
