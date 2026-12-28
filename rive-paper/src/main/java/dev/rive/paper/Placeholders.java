package dev.rive.paper;

import java.util.*;
import java.util.concurrent.*;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.event.*;
import org.bukkit.event.player.PlayerQuitEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

final class Placeholders extends PlaceholderExpansion implements Listener {
    private final RiveCore app;
    private final Map<UUID,Map<String,String>> data=new ConcurrentHashMap<>();
    Placeholders(RiveCore app) {
        this.app=app;
        Bukkit.getPluginManager().registerEvents(this,app);
        Bukkit.getScheduler().runTaskTimer(app,this::snapshot,40,200);
    }
    @Override public String getIdentifier() {return "rivecore";}
    @Override public String getAuthor() {return "RiveCore";}
    @Override public String getVersion() {return app.getPluginMeta().getVersion();}
    @Override public boolean persist() {return true;}
    @Override public String onRequest(OfflinePlayer p,String key) {
        if (p==null || app.staff!=null && app.staff.vanished(p.getUniqueId())) return "";
        return data.getOrDefault(p.getUniqueId(),Map.of()).getOrDefault(key,"");
    }
    @EventHandler public void leave(PlayerQuitEvent e) {data.remove(e.getPlayer().getUniqueId());}
    private void snapshot() {
        if (!app.ready) return;
        int count=(int)Bukkit.getOnlinePlayers().stream().filter(p->app.staff==null || !app.staff.vanished(p.getUniqueId())).count();
        for (var p:Bukkit.getOnlinePlayers()) {
            UUID id=p.getUniqueId();
            var v=app.identity.get(id);
            if (v==null || app.staff!=null && app.staff.vanished(id)) {data.remove(id);continue;}
            var values=new HashMap<String,String>();
            values.put("rank",v.rank().id());
            values.put("rank_prefix",v.rank().prefix());
            values.put("rank_suffix",v.rank().suffix());
            values.put("rank_weight",""+v.rank().weight());
            values.put("displayname",v.name());
            values.put("tag",PlainTextComponentSerializer.plainText().serialize(v.tag()));
            values.put("ping",""+p.getPing());
            values.put("server",app.db.server());
            values.put("online",""+count);
            values.put("network_online",""+(app.network==null?count:app.network.count()));
            data.put(id,Map.copyOf(values));
        }
    }
}
