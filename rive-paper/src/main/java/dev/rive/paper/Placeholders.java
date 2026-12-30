package dev.rive.paper;

import dev.rive.storage.Ledger;
import dev.rive.storage.PlaceholderMetrics;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import me.clip.placeholderapi.expansion.Relational;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.PlayerQuitEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

final class Placeholders extends PlaceholderExpansion implements Listener, Relational {
    private final RiveCore app;
    private final Map<UUID,Map<String,String>> data=new ConcurrentHashMap<>();
    private final Map<UUID,PlaceholderMetrics.Stats> privateData=new HashMap<>();
    private final PlaceholderMetrics metrics;
    private final PlaceholderAccess access;
    private boolean updating;
    private long open;
    Placeholders(RiveCore app) {
        this.app=app;
        access=new PlaceholderAccess(app.routes::commandNode);
        var config=app.cfg.load("placeholders");
        if (!config.isBoolean("private-relational")) throw new IllegalArgumentException("private-relational");
        metrics=config.getBoolean("private-relational")?new PlaceholderMetrics(app.db):null;
        Bukkit.getPluginManager().registerEvents(this,app);
        Bukkit.getScheduler().runTaskTimer(app,this::snapshot,40,200);
    }
    @Override public String getIdentifier() {return "rivecore";}
    @Override public String getAuthor() {return "RiveCore";}
    @Override public String getVersion() {return app.getPluginMeta().getVersion();}
    @Override public boolean persist() {return true;}
    private boolean hidden(UUID id) {return app.staff!=null && app.staff.vanished(id);}
    @Override public String onRequest(OfflinePlayer p,String key) {
        if (!app.ready || p==null || key==null || hidden(p.getUniqueId())) return "";
        return data.getOrDefault(p.getUniqueId(),Map.of()).getOrDefault(key,"");
    }
    @Override public String onPlaceholderRequest(Player viewer,Player subject,String key) {
        if (metrics==null || !app.ready || viewer==null || subject==null || key==null || !Bukkit.isPrimaryThread()
                || !viewer.isOnline() || !subject.isOnline() || !viewer.canSee(subject)) return "";
        UUID id=subject.getUniqueId();
        boolean vanished=hidden(id);
        if (!access.allowed(key,viewer.getUniqueId().equals(id),vanished,node->app.routes.allowed(viewer,node))) return "";
        if (key.equals("vanished")) return app.staff==null?"":Boolean.toString(vanished);
        var info=privateData.get(id);
        if (info==null) return "";
        return switch(key) {
            case "first_join" -> app.cfg.enabled("profiles")?Instant.ofEpochMilli(info.firstJoin()).toString():"";
            case "last_seen" -> app.cfg.enabled("profiles")?Instant.ofEpochMilli(info.lastSeen()).toString():"";
            case "playtime" -> app.cfg.enabled("profiles")?Long.toString(info.played()/1000):"";
            case "balance" -> app.economy==null?"":Ledger.format(info.balance());
            case "balance_formatted" -> app.economy==null?"":Ledger.format(info.balance())+" "+app.economy.base;
            case "punishment_count" -> app.discipline==null?"":Long.toString(info.cases());
            case "reports_open" -> app.cfg.enabled("reports")?Long.toString(open):"";
            default -> "";
        };
    }
    @EventHandler public void leave(PlayerQuitEvent e) {
        UUID id=e.getPlayer().getUniqueId();
        data.remove(id);
        privateData.remove(id);
    }
    private void snapshot() {
        if (!app.ready) return;
        var online=new HashMap<UUID,Player>();
        int count=0,staff=0;
        for (var player:Bukkit.getOnlinePlayers()) {
            UUID id=player.getUniqueId();
            online.put(id,player);
            if (hidden(id)) continue;
            count++;
            if (app.staff!=null && app.staff.onDuty(id)) staff++;
        }
        for (var p:online.values()) {
            UUID id=p.getUniqueId();
            var v=app.identity.get(id);
            if (v==null || hidden(id)) {data.remove(id);continue;}
            var values=new HashMap<String,String>();
            values.put("rank",v.rank().id());
            values.put("rank_display",v.rank().displayName());
            values.put("rank_prefix",v.rank().prefix());
            values.put("rank_suffix",v.rank().suffix());
            values.put("rank_weight",""+v.rank().weight());
            values.put("displayname",v.name());
            values.put("tag",PlainTextComponentSerializer.plainText().serialize(v.tag()));
            values.put("ping",""+p.getPing());
            values.put("server",app.db.server());
            values.put("online",""+count);
            values.put("network_online",""+(app.network==null?count:app.network.count()));
            if (app.staff!=null) values.put("staff_online",""+staff);
            data.put(id,Map.copyOf(values));
        }
        if (metrics==null || updating || online.isEmpty()) return;
        updating=true;
        var economy=app.economy;
        metrics.read(online.keySet(),economy==null?"":economy.base,economy==null?0:economy.initial,
                app.discipline!=null,app.cfg.enabled("reports")).whenComplete((snapshot,error)->app.main(()->{
            updating=false;
            privateData.clear();
            if (error!=null) {
                app.getLogger().warning("Private placeholder refresh unavailable");
                return;
            }
            open=snapshot.openReports();
            snapshot.players().forEach((id,value)->{
                if (Bukkit.getPlayer(id)==online.get(id)) privateData.put(id,value);
            });
        }));
    }
}
