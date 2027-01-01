package dev.rive.paper;

import dev.rive.storage.LiveChanges;
import org.bukkit.Bukkit;

/** Poll once per backend, independently of best-effort Redis notifications. */
final class LiveRefresh implements Runnable {
    private final RiveCore app;
    private long cursor;
    private boolean pending;
    private long started;
    private boolean failed;
    LiveRefresh(RiveCore app) { this.app=app; }
    private void unavailable() {
        if (failed) return;
        app.getLogger().severe("Authorization refresh failed. Disconnecting players until storage recovers.");
        if (app.permissions!=null) app.permissions.suspend();
        failed=true;
        for (var player:java.util.List.copyOf(Bukkit.getOnlinePlayers())) player.kick(app.cfg.text("unavailable",""));
    }
    @Override public void run() {
        if (!app.ready) return;
        if (pending) {
            // Never pile up duplicate reads behind a stalled worker.
            if (System.nanoTime()-started>=java.util.concurrent.TimeUnit.SECONDS.toNanos(15)) unavailable();
            return;
        }
        pending=true;
        started=System.nanoTime();
        LiveChanges.after(app.db,cursor).whenComplete((changes,error)->app.main(()->{
            pending=false;
            if (error!=null) {unavailable();return;}
            if (app.permissions!=null) {
                if (failed) app.permissions.recover();
                else changes.refreshPolicy(app.permissions::refreshAccounts,app.permissions::refreshAll);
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
