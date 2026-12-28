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
                    c.await(app.db.read(tx -> tx.first("SELECT MAX(version_no) FROM schema_versions",r -> r.getInt(1))),
                            version -> c.line(Map.of("server",app.db.server(),"schema",version.orElseThrow(),
                                    "paper",Bukkit.getMinecraftVersion(),"driver",app.cfg.settings.driver())));
                }
                case "reload" -> {
                    c.require("rivecore.admin.reload");
                    c.await(app.db.change(c.actor(),app.db.server(),"reload","", tx ->
                            new dev.rive.storage.Database.Delta<>(true,"","requested")), ok -> {
                        app.cfg.reload();
                        c.say("reload","");
                    });
                }
                default -> throw new IllegalArgumentException("usage");
            }
        }, c -> {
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
                    var online = Bukkit.getPlayer(profile.id());
                    if (online != null && !c.visible(online)) throw new IllegalArgumentException("unknown");
                    c.say("profile", switch (name) {
                        case "seen" -> java.time.Instant.ofEpochMilli(profile.lastSeen());
                        case "playtime" -> java.time.Duration.ofMillis(profile.playedMillis());
                        default -> profile;
                    });
                });
            });
        app.routes.add("core","audit","admin.audit","[staff|action|server] [value]",c -> {
            String filter = c.opt(0, "");
            String field = switch (filter) {
                case "staff" -> "actor";
                case "action" -> "action_name";
                case "server" -> "server_name";
                default -> "subject_id";
            };
            if (filter.isEmpty()) audit(c,field,"");
            else if (field.equals("actor") || field.equals("subject_id"))
                c.await(app.profiles.resolve(c.arg(field.equals("actor") ? 1 : 0)), id -> audit(c,field,id.toString()));
            else audit(c,field,c.arg(1));
        }, Routes.Call::names);
    }
    private void audit(Routes.Call c, String field, String value) {
        c.await(app.db.read(tx -> tx.rows("SELECT recorded,actor_name,action_name,subject_id,correlation FROM audit_logs "
                + "WHERE (?='' OR " + field + "=?) ORDER BY recorded DESC LIMIT 20",
                r -> java.time.Instant.ofEpochMilli(r.getLong(1)) + " " + r.getString(2) + " " + r.getString(3)
                        + " " + r.getString(4) + " " + r.getString(5), value,value)), rows -> c.line(rows));
    }
}
