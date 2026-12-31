package dev.rive.paper;

import dev.rive.api.ProfileService.Profile;
import java.util.*;
import java.util.concurrent.CompletableFuture;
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
                case "version" -> c.line(app.getPluginMeta().getVersion());
                case "modules" -> c.line(app.cfg.modules.getKeys(false).stream().filter(app.cfg::enabled).toList());
                case "status", "diagnostics", "debug" -> {
                    c.require("rivecore.admin.status");
                    if (!"status".equals(c.arg(0))) {
                        c.line(app.db.queueStats());
                        if (app.permissions!=null) c.line(app.permissions.refreshStats());
                    }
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
            return c.args.length<=1?app.routes.guide.actions(c):Suggestions.formats(c);
        });
        for (String name : List.of("profile","seen","whois","playtime"))
            app.routes.add("profiles",name,"command."+name,name.equals("profile")?"[--menu] [player]":"[player]",c -> {
                if (name.equals("profile") && c.opt(0,"").equals("--menu")) {
                    if (c.args.length>2) throw new IllegalArgumentException("usage");
                    profileMenu(c,c.opt(1,c.player().getUniqueId().toString()));
                    return;
                }
                var self = c.sender instanceof Player p ? p : null;
                String key = c.args.length == 0 ? c.player().getUniqueId().toString() : c.arg(0);
                if (self == null || !self.getName().equalsIgnoreCase(key) && !self.getUniqueId().toString().equals(key))
                    c.require(c.entry.node() + ".others");
                c.await(app.profiles.lookup(key), result -> {
                    var profile = result.orElseThrow(() -> new IllegalArgumentException("unknown"));
                    c.account(profile.id(),CompletableFuture.completedFuture(profile),record->{
                        var online=Bukkit.getPlayer(record.id());
                        if (online!=null && !c.visible(online)) throw new IllegalArgumentException("unknown");
                        var times=profileTimes(record,online);
                        c.await(app.identity.resolve(record.id(),record.name()),who->{
                            if (online!=null && !c.visible(online)) throw new IllegalArgumentException("unknown");
                            if (self==null || !self.getUniqueId().equals(record.id())) c.require(c.entry.node()+".others");
                            c.say("profile-"+name,who.display(app.identity),switch(name) {
                                case "seen" -> java.time.Instant.ofEpochMilli(record.lastSeen());
                                case "playtime" -> java.time.Duration.ofMillis(times.totalMillis());
                                default -> record.id()+" • "+times.total();
                            });
                        });
                    });
                });
            },this::profileOptions);
        app.routes.add("core","audit","admin.audit","[player|staff|action|server] [value] [from=instant] [until=instant]",c -> {
            var input=AuditInput.parse(c.args);
            if (input.resolvePlayer()) c.await(app.profiles.resolve(input.value()),id->audit(c,input,id.toString()));
            else audit(c,input,input.value());
        },app.routes.suggestions::standard);
    }
    private Collection<String> profileOptions(Routes.Call c) {
        boolean menu=c.label().equals("profile") && c.sender instanceof Player;
        if (c.args.length>1 && !(menu && c.args.length==2 && c.args[0].equals("--menu"))) return List.of();
        var choices=new ArrayList<String>();
        if (menu && c.args.length<=1) choices.add("--menu");
        if (c.can(c.entry.node()+".others")) choices.addAll(c.names());
        return choices;
    }

    private ProfileTimes profileTimes(Profile profile,Player online) {
        Long started=online==null?null:app.sessionStart(profile.id());
        return ProfileTimes.of(profile,started,System.currentTimeMillis());
    }

    private void profileMenu(Routes.Call c,String key) {
        var viewer=c.player();
        var id=viewer.getUniqueId();
        boolean self=viewer.getName().equalsIgnoreCase(key) || id.toString().equalsIgnoreCase(key);
        String others=c.entry.node()+".others";
        if (!self) c.require(others);
        var actor=c.actor();
        var lookup=self?app.profiles.find(id):app.profiles.lookup(key);
        // Resolve and audit in one loading view. Never consult Bukkit from a SQL callback.
        var loading=lookup.thenCompose(found->{
            Profile profile=found.orElseThrow(()->new IllegalArgumentException("unknown"));
            var result=CompletableFuture.completedFuture(profile);
            return id.equals(profile.id())?result:app.audit.read(actor,profile.id(),"profile",result);
        });
        var display=loading.thenCompose(profile->app.identity.resolve(profile.id(),profile.name())
                .thenApply(name->Map.entry(profile,name)));
        app.menus.load(c,"profile",display,row->{
            var profile=row.getKey();
            if (!id.equals(profile.id())) c.require(others);
            var online=Bukkit.getPlayer(profile.id());
            if (online!=null && !c.visible(online)) throw new IllegalArgumentException("unknown");
            var times=profileTimes(profile,online);
            Runnable refresh=()->profileMenu(c,profile.id().toString());
            Runnable browse=()->app.menus.players(c,"profile-players",()->c.can(others),target->true,
                    target->profileMenu(c,target.getUniqueId().toString()),refresh);
            var history=new ProfileHistory(app,c,profile,row.getValue(),refresh);
            app.menus.profile(c,profile,row.getValue().display(app.identity),online,times,history.actions(c.can(others)?browse:null));
        });
    }

    private void audit(Routes.Call c,AuditInput input,String value) {
        c.sensitive(input.resolvePlayer()?UUID.fromString(value):null,app.audit.search(input.query(value)),rows->{
            if (rows.isEmpty()) {c.say("empty","");return;}
            var actors=new HashMap<String,UUID>();
            for (var row:rows) {
                try {actors.put(row.actor(),UUID.fromString(row.actor()));}
                catch (IllegalArgumentException ignored) { /* Console and service actors have no player rank. */ }
            }
            c.await(app.identity.resolve(actors.values()),names->{
                for (var row:rows) {
                    var actor=actors.containsKey(row.actor())?names.get(actors.get(row.actor())):null;
                    // Keep the name recorded at the time of the event, even after a rename.
                    var author=Identity.formatted(actor==null?null:actor.rank(),row.actorName());
                    c.say("audit-entry",author,java.time.Instant.ofEpochMilli(row.timestamp())+" • "+row.action()+" • "+
                            row.target()+" • "+row.server()+" • "+row.outcome()+" • "+row.correlation());
                }
            });
        });
    }
}
