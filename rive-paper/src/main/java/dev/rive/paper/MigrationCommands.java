package dev.rive.paper;

import dev.rive.storage.migration.Migrations;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import org.bukkit.Bukkit;

final class MigrationCommands implements AutoCloseable {
    private final Migrations store;
    private final AtomicBoolean busy = new AtomicBoolean();

    MigrationCommands(RiveCore app) {
        store = new Migrations(app.db, app.getDataFolder().toPath().resolve("imports"),app.cfg.load("economy").getString("default","coins"));
    }
    boolean busy() { return busy.get(); }

    void run(Routes.Call c) {
        if (c.sender!=Bukkit.getConsoleSender()) throw new IllegalArgumentException("denied");
        if (c.arg(0).equals("export")) {
            if (c.args.length!=2) throw new IllegalArgumentException("migration-usage");
            if (!busy.compareAndSet(false,true)) throw new IllegalArgumentException("limit");
            try {
                c.await(store.export(c.arg(1)).whenComplete((v,e)->busy.set(false)),result->c.say("exported",result));
            } catch (RuntimeException ex) { busy.set(false);throw ex; }
            return;
        }
        boolean preview = c.arg(0).equals("migrate");
        if ((!preview && !c.arg(0).equals("import")) || c.args.length!=(preview?3:4))
            throw new IllegalArgumentException("migration-usage");
        if (!preview && !Bukkit.getOnlinePlayers().isEmpty()) throw new IllegalArgumentException("migration-offline");
        var format = Migrations.Format.valueOf(c.arg(1).toUpperCase(Locale.ROOT));
        String file = c.arg(2);
        if (!busy.compareAndSet(false,true)) throw new IllegalArgumentException("limit");
        try {
            var operation = preview ? store.preview(format,file) : store.apply(format,file,c.arg(3));
            c.await(operation.whenComplete((v,e) -> busy.set(false)),report -> {
                var summary=c.details(preview?"Migration preview":"Import completed");
                new java.util.TreeMap<>(report.counts()).forEach((key,count)->summary.add(Details.title(key),count));
                c.show(summary);
                report.warnings().forEach(w -> c.say("migration-warning",w));
                report.errors().forEach(e -> c.say("migration-error",e));
                if (preview && report.valid()) c.say("migration-ready",report.digest());
            });
        } catch (RuntimeException ex) {
            busy.set(false);
            throw ex;
        }
    }
    @Override public void close() { store.close(); }
}
