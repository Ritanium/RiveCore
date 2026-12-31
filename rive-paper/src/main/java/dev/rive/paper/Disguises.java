package dev.rive.paper;

import dev.rive.common.Inputs;
import dev.rive.common.Policy.Rank;
import dev.rive.storage.DisguiseHistory;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

final class Disguises {
    record Presentation(String name,Rank rank) {}
    private static final String STAFF="rivecore.staff.mode";
    private static final String RANK="rivecore.disguise.rank.";
    private static final String SKIN="rivecore.disguise.skin.";
    private final RiveCore app;
    private final Aliases aliases;
    private final Set<String> ranks=new TreeSet<>();
    private final SkinCatalog skins;
    private final DisguiseHistory history;

    Disguises(RiveCore app,YamlConfiguration cfg) {
        this.app=app;
        aliases=new Aliases(cfg.getString("random-prefix","Guest"),cfg.getStringList("reserved"));
        skins=new SkinCatalog(cfg.getConfigurationSection("skins"));
        history=new DisguiseHistory(app.db);
        var routes=app.routes;
        for (String name:cfg.getStringList("visual-ranks")) {
            String rank=Inputs.name(name);
            ranks.add(rank);
            routes.secondary(RANK+rank,"Display the "+rank+" rank with /disguise");
        }
        for (String id:skins.keys()) routes.secondary(SKIN+id,"Use the "+id+" skin");
        routes.add("disguise","disguise","command.disguise","[nickname|random] [rank]",this::change,
                c->c.args.length<=1?List.of("random"):c.sender instanceof Player p?
                        ranks.stream().filter(r->visual(p,r)!=null).toList():List.of());
        routes.add("disguise","nick","command.nick","<nickname>",this::change,c->List.of());
        for (String key:List.of("undisguise","unnick"))
            routes.add("disguise",key,"command."+key,"",this::change,c->List.of());
        routes.add("disguise","skin","command.skin","<id|off>",this::change,c->{
            var allowed=new ArrayList<>(skins.keys());
            allowed.removeIf(id->!c.can(SKIN+id));
            allowed.add("off");
            return allowed;
        });
        routes.add("disguise","realname","command.realname","<nick>",this::inspect,c->List.of());
        routes.add("disguise","disguisehistory","<player>",c->{
            c.require(STAFF);
            c.await(app.profiles.resolve(c.arg(0)),id->{
                c.require(STAFF);
                c.sensitive(id,history.recent(id),rows->{
                    c.require(STAFF);
                    if (rows.isEmpty()) c.say("disguise-none","");
                    for (var row:rows) {
                        String detail=row.nickname().isEmpty()?"—":row.nickname();
                        if (row.rank()!=null) detail+=" ["+row.rank()+"]";
                        c.show(c.details("Disguise history").add("Time",Details.time(row.time().toEpochMilli()))
                                .add(row.skin()!=null?"Skin":"Name",row.skin()!=null?row.skin():detail));
                    }
                });
            });
        });
    }
    static boolean publicRank(Rank rank) {
        return rank!=null && !rank.hidden() && !"true".equals(rank.metadata().get("staff"));
    }
    private Rank visual(Player p,String key) {
        if (app.permissions==null || !ranks.contains(key) || !app.routes.allowed(p,RANK+key)) return null;
        var rank=app.permissions.visualRanks().get(key);
        return publicRank(rank)?rank:null;
    }
    private void check(Player p,Aliases.Alias alias,String skin) {
        if (alias!=null) {
            if (Bukkit.getPlayerExact(alias.name())!=null) throw new IllegalArgumentException("conflict");
            if (alias.rank()!=null && visual(p,alias.rank())==null) throw new IllegalArgumentException("denied");
        }
        if (skin!=null && !skin.equals("off") && (!skins.keys().contains(skin) || !app.routes.allowed(p,SKIN+skin)))
            throw new IllegalArgumentException("denied");
    }
    private void change(Routes.Call c) {
        var p=c.player();
        var id=p.getUniqueId();
        String cmd=c.label();
        int limit=switch (cmd) {case "disguise"->2;case "nick","skin"->1;default->0;};
        if (c.args.length>limit) throw new IllegalArgumentException("usage");
        String name=switch (cmd) {
            case "nick"->c.arg(0);
            case "disguise"->c.opt(0,"random").equalsIgnoreCase("random")?aliases.random():c.arg(0);
            default->"";
        };
        String rank=c.args.length==2?Inputs.name(c.arg(1)):null;
        String skin=cmd.equals("skin")?Inputs.name(c.arg(0)):null;
        var alias=name.isEmpty()?null:new Aliases.Alias(name,rank,cmd);
        check(p,alias,skin);
        var claim=aliases.begin(id,alias);
        try {
            history.request(c.actor(),cmd,name,rank,skin).whenComplete((result,error)->app.main(()->{
                try {
                    if (!p.isOnline()) return;
                    if (error!=null) {c.error(error);return;}
                    c.safe(()->{
                        c.require(c.entry.node());
                        check(p,alias,skin);
                        if (!aliases.finish(claim,skin==null)) throw new IllegalArgumentException("conflict");
                        if (skin!=null || cmd.equals("undisguise")) skins.apply(p,skin==null?"off":skin);
                        app.identity.refresh(p);
                        if (alias==null) c.ok(c.opt(0,"")); else c.say("disguise-applied",app.identity.name(p));
                    });
                } finally {aliases.finish(claim,false);}
            }));
        } catch (RuntimeException failure) {
            aliases.finish(claim,false);
            throw failure;
        }
    }
    private void inspect(Routes.Call c) {
        c.require(STAFF);
        UUID id=aliases.find(c.arg(0));
        var target=id==null?null:Bukkit.getPlayer(id);
        if (target==null || !c.visible(target)) throw new IllegalArgumentException("unknown");
        c.sensitive(id,CompletableFuture.completedFuture(target.getName()),name->{
            c.require(STAFF);
            if (!target.isOnline() || !c.visible(target) || !id.equals(aliases.find(c.arg(0))))
                throw new IllegalArgumentException("unknown");
            var view=app.identity.get(id);
            c.show(c.details("Real identity").add("Player",Identity.formatted(
                    app.permissions==null?null:app.permissions.presentation(id),name))
                    .add("Displayed rank",view.rank().id()).add("UUID",id));
        });
    }
    Presentation presentation(Player p,Rank actual) {
        var id=p.getUniqueId();
        String skin=skins.current(id);
        if (skin!=null && (!app.routes.available(p,"skin") || !app.routes.allowed(p,SKIN+skin))) skins.apply(p,"off");
        var alias=aliases.get(id);
        if (alias!=null) {
            Rank rank=alias.rank()==null?actual:visual(p,alias.rank());
            if (rank!=null && app.routes.available(p,alias.command())) return new Presentation(alias.name(),rank);
            aliases.clear(id);
        }
        return new Presentation(p.getName(),actual);
    }
    void joined(Player p) {
        UUID displaced=aliases.joined(p.getName());
        if (displaced==null) return;
        var owner=Bukkit.getPlayer(displaced);
        if (owner!=null) app.identity.refresh(owner);
    }
    void leave(UUID id) {aliases.leave(id);skins.leave(id);}
    void close() {for (var p:Bukkit.getOnlinePlayers()) skins.apply(p,"off");}
}
