package dev.rive.paper;

import java.util.*;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.*;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.*;

final class Cosmetics implements Listener {
    private record Trail(Player owner,Projectile projectile,int started) {}
    private final Map<UUID,Trail> trails=new HashMap<>();
    private final CosmeticRules.Cooldown shots=new CosmeticRules.Cooldown(),kills=new CosmeticRules.Cooldown();
    private final RiveCore app;
    private final CosmeticRules rules;
    private final boolean projectiles,killEffects;

    static Cosmetics create(RiveCore app,ConfigurationSection cfg) {
        return cfg.getBoolean("enabled")?new Cosmetics(app,cfg):null;
    }
    private Cosmetics(RiveCore app,ConfigurationSection cfg) {
        this.app=app;
        rules=CosmeticRules.read(cfg);
        projectiles=cfg.getBoolean("projectiles");
        killEffects=cfg.getBoolean("kills");
        for (var effect:options()) app.routes.secondary(node(effect),"Select the "+effect+" effect");
        Bukkit.getPluginManager().registerEvents(this,app);
        if (!options().isEmpty()) {
            if (cfg.getBoolean("particles",true))
                Bukkit.getScheduler().runTaskTimer(app,this::particles,40,rules.interval());
            if (projectiles) Bukkit.getScheduler().runTaskTimer(app,this::tickTrails,1,3);
        }
        if (!rules.frames().isEmpty()) Bukkit.getScheduler().runTaskLater(app,()->announce(0),40);
    }
    private void announce(int index) {
        var frame=rules.frames().get(index);
        if (app.ready) for (var p:Bukkit.getOnlinePlayers()) if (!hidden(p)) p.sendActionBar(frame);
        int next=(index+1)%rules.frames().size();
        Bukkit.getScheduler().runTaskLater(app,()->announce(next),rules.frameTicks()+(next==0?rules.pauseTicks():0));
    }
    private boolean hidden(Player p) {return app.staff!=null && app.staff.vanished(p.getUniqueId());}
    Set<String> options() {return rules.effects().keySet();}
    private static String node(String effect) {return "rivecore.cosmetic."+effect.toLowerCase(Locale.ROOT);}
    boolean allowed(Player player,String key) {
        return options().contains(key) && app.routes.available(player,"cosmetics") && app.routes.allowed(player,node(key));
    }
    List<String> choices(Player player) {
        var choices=new ArrayList<>(options());
        choices.removeIf(key->!allowed(player,key));
        choices.add("off");
        return choices;
    }
    private Particle effect(Player p) {
        var view=app.identity.get(p.getUniqueId());
        return view==null || hidden(p)?null:rules.effects().get(view.effect());
    }
    private void emit(Player owner,Particle particle,Location location,int count) {
        double spread=count==1?0:.3;
        for (var viewer:location.getWorld().getNearbyPlayers(location,rules.radius()))
            if (viewer.canSee(owner)) viewer.spawnParticle(particle,location,count,spread,spread,spread,0);
    }
    private void particles() {
        for (var p:Bukkit.getOnlinePlayers()) {
            var effect=effect(p);
            if (effect!=null && !p.isDead()) emit(p,effect,p.getLocation().add(0,1,0),4);
        }
    }
    @EventHandler(priority=EventPriority.MONITOR)
    public void join(PlayerJoinEvent event) {
        Player p=event.getPlayer();
        if (!rules.sound().isEmpty() && !hidden(p) && (app.staff==null || !app.staff.alerts.silent(p.getUniqueId())))
            p.playSound(p.getLocation(),rules.sound(),.6f,1f);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void death(PlayerDeathEvent event) {
        if (rules.killMessage().isEmpty() || event.deathMessage()==null) return;
        var victim=event.getEntity();
        var killer=victim.getKiller();
        if (killer==null || killer==victim || hidden(victim) || hidden(killer)) return;
        var source=app.identity.get(killer.getUniqueId());
        var target=app.identity.get(victim.getUniqueId());
        if (source!=null && target!=null) event.deathMessage(MiniMessage.miniMessage().deserialize(rules.killMessage(),
                Placeholder.component("killer",source.display()),Placeholder.component("victim",target.display())));
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void kill(EntityDeathEvent event) {
        if (!killEffects || event.getEntity() instanceof Player victim && hidden(victim)) return;
        Player p=event.getEntity().getKiller();
        if (p==null) return;
        var particle=effect(p);
        if (particle!=null && kills.claim(p.getUniqueId(),Bukkit.getCurrentTick(),rules.killDelay()))
            emit(p,particle,event.getEntity().getLocation(),20);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void shot(ProjectileLaunchEvent event) {
        if (!projectiles || !(event.getEntity().getShooter() instanceof Player p) || effect(p)==null) return;
        int now=Bukkit.getCurrentTick();
        if (shots.claim(p.getUniqueId(),now,rules.shotDelay()))
            trails.put(p.getUniqueId(),new Trail(p,event.getEntity(),now));
    }
    private void tickTrails() {
        int tick=Bukkit.getCurrentTick();
        trails.values().removeIf(t->{
            var projectile=t.projectile();
            var source=t.owner();
            if (!source.isOnline() || !projectile.isValid() || projectile.isOnGround()
                    || tick-t.started()>=100 || projectile.getWorld()!=source.getWorld()) return true;
            var particle=effect(source);
            if (particle==null) return true;
            emit(source,particle,projectile.getLocation(),1);
            return false;
        });
    }
    @EventHandler public void quit(PlayerQuitEvent event) {
        var id=event.getPlayer().getUniqueId();
        shots.clear(id);
        kills.clear(id);
        trails.remove(id);
    }
}
