package dev.rive.paper;

import java.util.*;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

final class CoreCommands {
    private final RiveCore app;
    CoreCommands(RiveCore app) { this.app = app; }

    void register() {
        app.routes.add("core","rivecore","","[help|version|status|modules|diagnostics|debug|reload|editor|migrate|import|export]", c -> {
            switch (c.opt(0,"help")) {
                case "migrate","import","export" -> app.transfers.run(c);
                case "editor" -> app.integrations.editor(c);
                case "help" -> c.line(String.join(", ",app.routes.help(c.sender)));
                case "version" -> c.line(app.getPluginMeta().getVersion());
                case "modules" -> c.line(app.cfg.modules.getKeys(false).stream().filter(app.cfg::enabled).toList());
                case "status", "diagnostics", "debug" -> {
                    c.require("rivecore.admin.status");
                    if (!"status".equals(c.arg(0))) c.line(app.db.queueStats());
                    c.await(app.db.read(tx -> tx.first("SELECT MAX(version_no) FROM schema_versions",r -> r.getInt(1))),
                            version -> {
                                c.require("rivecore.admin.status");
                                c.line(Map.of("server",app.db.server(),"schema",version.orElseThrow(),
                                        "paper",Bukkit.getMinecraftVersion(),"driver",app.cfg.settings.driver()));
                            });
                }
                case "reload" -> {
                    c.require("rivecore.admin.reload");
                    if (c.args.length>2 || !c.opt(1,"messages").equals("messages")) throw new IllegalArgumentException("usage");
                    c.await(app.cfg.prepareMessages(),next->{
                        c.require("rivecore.admin.reload");
                        c.await(app.db.change(c.actor(),app.db.server(),"reload","messages",tx->
                                dev.rive.storage.Database.Delta.request()),ok->{
                            c.require("rivecore.admin.reload");
                            app.cfg.activateMessages(next);
                            c.say("reload","");
                        });
                    });
                }
                default -> throw new IllegalArgumentException("usage");
            }
        }, c -> {
            if (c.args.length==2 && c.args[0].equals("reload") && c.can("rivecore.admin.reload")) return List.of("messages");
            var options = new ArrayList<>(List.of("help","version","modules"));
            if (c.can("rivecore.admin.status")) options.addAll(List.of("status","debug","diagnostics"));
            if (c.sender==Bukkit.getConsoleSender()) options.addAll(List.of("migrate","import","export"));
            if (app.integrations.enabled() && c.can("rivecore.admin.editor")) options.add("editor");
            if (c.can("rivecore.admin.reload")) options.add("reload");
            return options;
        });
        for (String name : List.of("profile","seen","whois","playtime"))
            app.routes.add("profiles",name,"[player]",c -> {
                var self = c.sender instanceof Player p ? p : null;
                String key = c.args.length == 0 ? c.player().getUniqueId().toString() : c.arg(0);
                if (self == null || !self.getName().equalsIgnoreCase(key) && !self.getUniqueId().toString().equals(key))
                    c.require(c.entry.node() + ".others");
                c.await(app.profiles.lookup(key), result -> {
                    var profile = result.orElseThrow(() -> new IllegalArgumentException("unknown"));
                    c.account(profile.id(),java.util.concurrent.CompletableFuture.completedFuture(profile),record->{
                        var online=Bukkit.getPlayer(record.id());
                        if (online!=null && !c.visible(online)) throw new IllegalArgumentException("unknown");
                        c.say("profile",switch(name) {
                            case "seen" -> java.time.Instant.ofEpochMilli(record.lastSeen());
                            case "playtime" -> java.time.Duration.ofMillis(record.playedMillis());
                            default -> record;
                        });
                    });
                });
            });
        app.routes.add("core","audit","admin.audit","[player|staff|action|server] [value] [from=instant] [until=instant]",c -> {
            var input=AuditInput.parse(c.args);
            if (input.resolvePlayer()) c.await(app.profiles.resolve(input.value()),id->audit(c,input,id.toString()));
            else audit(c,input,input.value());
        },Routes.Call::names);
    }
    private void audit(Routes.Call c,AuditInput input,String value) {
        c.sensitive(input.resolvePlayer()?UUID.fromString(value):null,app.audit.search(input.query(value)),rows->c.line(rows.stream().map(row->
                java.time.Instant.ofEpochMilli(row.timestamp())+" "+row.actorName()+" "+row.action()+" "+
                        row.target()+" "+row.server()+" "+row.outcome()+" "+row.correlation()).toList()));
    }
}
