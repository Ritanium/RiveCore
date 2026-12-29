package dev.rive.paper;

import java.util.*;
import dev.rive.common.Policy.Rank;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.*;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.*;

final class Displays implements Listener {
    private enum Metric {OFF,HEALTH,PING,LEVEL}
    private final RiveCore app;
    private final Map<UUID,ViewerBoard> boards=new HashMap<>();
    private final Map<UUID,ViewerTab> tabs=new HashMap<>();
    private final Map<UUID,ViewerBoard.Member> members=new HashMap<>();
    private final Set<UUID> yielded=new HashSet<>();
    private final DisplayLayout.Templates layouts;
    private final boolean sidebar,tablist,tags;
    private final Metric metric;
    private final Component below;
    private int step;
    private Map<String,Rank> sorted;
    private final Map<Integer,Integer> orders=new HashMap<>();

    // Derive order from the configured ranks. A hidden player's login must not move anyone else.
    private int order(Identity.View view) {
        if (app.permissions==null) return 1;
        var ranks=app.permissions.visualRanks();
        if (sorted!=ranks) {
            orders.clear();
            ranks.values().stream().filter(rank->!rank.hidden()).map(Rank::weight).distinct().sorted()
                    .forEach(weight->orders.put(weight,orders.size()+1));
            sorted=ranks;
        }
        return orders.getOrDefault(view.rank().weight(),1);
    }

    Displays(RiveCore app) {
        this.app=app;
        var cfg=app.cfg.load("scoreboard");
        layouts=DisplayLayout.load(cfg,app.db.server());
        sidebar=cfg.getBoolean("sidebar",true);
        tablist=cfg.getBoolean("tablist");
        tags=cfg.getBoolean("nametags");
        metric=Metric.valueOf(cfg.getString("below-name.metric","off").toUpperCase(Locale.ROOT));
        below=metric==Metric.OFF?null:MiniMessage.miniMessage().deserialize(cfg.getString("below-name.label",""));
        Bukkit.getPluginManager().registerEvents(this,app);
        Bukkit.getScheduler().runTaskTimer(app,this::refresh,40,Math.max(10,cfg.getInt("refresh-ticks",40)));
    }
    private TagResolver placeholders(Player p,Identity.View v,int count) {
        return TagResolver.resolver(Placeholder.unparsed("server",app.db.server()),
                Placeholder.unparsed("world",p.getWorld().getName()),Placeholder.unparsed("rank",v.rank().displayName()),
                Placeholder.unparsed("online",Integer.toString(count)),Placeholder.component("name",v.display()),
                Placeholder.component("prefix",v.prefix()),Placeholder.component("suffix",v.suffix()),
                Placeholder.component("tag",v.tag()),Placeholder.unparsed("ping",Integer.toString(p.getPing())),
                Placeholder.unparsed("level",Integer.toString(p.getLevel())),
                Placeholder.unparsed("health",Integer.toString((int)Math.ceil(p.getHealth()))));
    }
    private void refresh() {
        if (!app.ready) return;
        var players=Bukkit.getOnlinePlayers();
        int count=0;
        for (var p:players) {
            var view=app.identity.get(p.getUniqueId());
            if (view==null) continue;
            if (app.staff==null || !app.staff.vanished(p.getUniqueId())) count++;
            if (tags || below!=null) updateMember(p,view);
        }
        for (var p:players) {
            UUID id=p.getUniqueId();
            var view=app.identity.get(id);
            if (view==null) continue;
            var layout=layouts.forWorld(p.getWorld().getName());
            var options=view.options();
            boolean showSidebar=sidebar && options.sidebar();
            var values=showSidebar || tablist && options.tablist()?placeholders(p,view,count):TagResolver.empty();
            if (tablist) {
                var tab=tabs.computeIfAbsent(id,key->new ViewerTab(p));
                tab.presentation(p,view,order(view));
                if (options.tablist()) tab.banner(p,layout.header().render(step,values),layout.footer().render(step,values));
                else tab.clear(p);
            }
            if (yielded.contains(id)) continue;
            var board=boards.get(id);
            if (board!=null && !board.owns(p)) {
                boards.remove(id);
                yielded.add(id);
                continue;
            }
            if (!showSidebar && !tags && !(below!=null && options.below())) {
                if (board!=null) {boards.remove(id);board.restore(p);}
                continue;
            }
            boolean fresh=board==null;
            if (fresh) board=new ViewerBoard(p,tags,below);
            if (board.options(options) || fresh) {
                for (var other:players) {
                    var member=members.get(other.getUniqueId());
                    if (member!=null && p.canSee(other)) board.member(member);
                }
            }
            board.sidebar(showSidebar?layout:null,step,values);
            if (fresh) {boards.put(id,board);board.attach(p);}
        }
        step++;
    }
    // A changed appearance should hide a real nametag immediately, even on a slow animation cycle.
    void changed(Player p,Identity.View view) {
        if (tags || below!=null) updateMember(p,view);
        var tab=tabs.get(p.getUniqueId());
        if (tab!=null) tab.presentation(p,view,order(view));
    }
    private void updateMember(Player p,Identity.View v) {
        int value=switch (metric) {
            case OFF->0;
            case HEALTH->(int)Math.ceil(p.getHealth());
            case PING->p.getPing();
            case LEVEL->p.getLevel();
        };
        var member=new ViewerBoard.Member(p.getName(),v.prefix(),v.suffix(),!v.name().equals(p.getName()),value);
        if (member.equals(members.put(p.getUniqueId(),member))) return;
        for (var viewer:Bukkit.getOnlinePlayers()) {
            var board=boards.get(viewer.getUniqueId());
            if (board!=null && viewer.canSee(p)) board.member(member);
        }
    }
    @EventHandler public void hide(PlayerHideEntityEvent event) {
        var board=boards.get(event.getPlayer().getUniqueId());
        if (board!=null && event.getEntity() instanceof Player p) board.remove(p.getName());
    }
    @EventHandler public void show(PlayerShowEntityEvent event) {
        var board=boards.get(event.getPlayer().getUniqueId());
        if (board!=null && event.getEntity() instanceof Player p) {
            var member=members.get(p.getUniqueId());
            if (member!=null) board.member(member);
        }
    }
    private void restore(Player p) {
        UUID id=p.getUniqueId();
        var board=boards.remove(id);
        if (board!=null) board.restore(p);
        var tab=tabs.remove(id);
        if (tab!=null) tab.restore(p);
        yielded.remove(id);
    }
    @EventHandler public void quit(PlayerQuitEvent event) {
        var p=event.getPlayer();
        restore(p);
        if (members.remove(p.getUniqueId())!=null) for (var board:boards.values()) board.remove(p.getName());
    }
    void close() {Bukkit.getOnlinePlayers().forEach(this::restore);}
}
