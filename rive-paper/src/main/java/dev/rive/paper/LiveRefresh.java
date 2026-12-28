package dev.rive.paper;

import dev.rive.storage.LiveChanges;
import org.bukkit.Bukkit;

/** Poll once per backend, independently of best-effort Redis notifications. */
final class LiveRefresh implements Runnable {
    private final RiveCore app;
    private long cursor;
    private boolean pending;
    private boolean failed;
    LiveRefresh(RiveCore app) { this.app=app; }
    @Override public void run() {
        if (!app.ready || pending) return;
        pending=true;
        LiveChanges.after(app.db,cursor).whenComplete((changes,error)->app.main(()->{
            pending=false;
            if (error!=null) {
                if (!failed) app.getLogger().severe("Authorization refresh failed. Disconnecting players until storage recovers.");
                failed=true;
                for (var player:java.util.List.copyOf(Bukkit.getOnlinePlayers())) player.kick(app.cfg.text("unavailable",""));
                return;
            }
            if (app.permissions!=null) {
                if (failed || changes.graph()) app.permissions.refreshAll();
                else changes.accounts().forEach(app.permissions::refresh);
            }
            if (app.discipline!=null) {
                if (failed || changes.allSanctions()) Bukkit.getOnlinePlayers().forEach(p->app.discipline.refresh(p.getUniqueId()));
                else changes.sanctions().forEach(app.discipline::refresh);
            }
            failed=false;
            cursor=changes.revision();
        }));
    }
}
