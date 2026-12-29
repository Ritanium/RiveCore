package dev.rive.paper;

import java.util.*;
import org.bukkit.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.entity.*;
import org.bukkit.scoreboard.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;

final class Displays implements Listener {
    private final RiveCore app;
    private final Map<UUID,Scoreboard> boards=new HashMap<>();
    private final Map<UUID,Scoreboard> original=new HashMap<>();
    private final YamlConfiguration cfg;
    private int frame;
    Displays(RiveCore app) {
        this.app=app;
        cfg=app.cfg.load("scoreboard");
        Bukkit.getPluginManager().registerEvents(this,app);
        if (app.cfg.enabled("display")) Bukkit.getScheduler().runTaskTimer(app,this::refresh,40,Math.max(10,cfg.getInt("refresh-ticks")));
        if (app.cfg.enabled("tags") && app.identity.cosmetics.getBoolean("enabled")) {
            var settings=app.identity.cosmetics;
            settings.getStringList("effects").forEach(Particle::valueOf);
            Bukkit.getScheduler().runTaskTimer(app,()->{
                for (var p:Bukkit.getOnlinePlayers()) {
                    var effect=effect(p);
                    if (effect!=null) p.getWorld().spawnParticle(effect,p.getLocation().add(0,1,0),4,.3,.4,.3,0);
                }
            },40,Math.max(10,settings.getInt("cooldown-ticks")));
        }
    }
    private Particle effect(Player p) {
        var view=app.identity.get(p.getUniqueId());
        if (!app.cfg.enabled("tags") || !app.identity.cosmetics.getBoolean("enabled") || view==null || view.effect().equals("off")
                || app.staff!=null && app.staff.vanished(p.getUniqueId())) return null;
        return Particle.valueOf(view.effect());
    }
    @EventHandler public void kill(EntityDeathEvent e) {
        var p=e.getEntity().getKiller();
        if (p==null || !app.identity.cosmetics.getBoolean("kills")) return;
        var particle=effect(p);
        if (particle!=null) e.getEntity().getWorld().spawnParticle(particle,e.getEntity().getLocation(),20,.4,.6,.4,0);
    }
    @EventHandler(ignoreCancelled=true) public void shot(ProjectileLaunchEvent e) {
        if (!app.identity.cosmetics.getBoolean("projectiles") || !(e.getEntity().getShooter() instanceof Player p)) return;
        var particle=effect(p);
        if (particle==null) return;
        var projectile=e.getEntity();
        Bukkit.getScheduler().runTaskTimer(app,task->{
            if (!projectile.isValid() || projectile.isOnGround() || projectile.getTicksLived()>100 || effect(p)==null) task.cancel();
            else projectile.getWorld().spawnParticle(particle,projectile.getLocation(),1,0,0,0,0);
        },1,3);
    }
    private Component render(String s,Identity.View v,int count) {
        String[] frames=s.split("\\|",-1);
        return MiniMessage.miniMessage().deserialize(frames[Math.floorMod(frame,frames.length)],
                Placeholder.unparsed("server",app.db.server()),Placeholder.unparsed("rank",v.rank().displayName()),
                Placeholder.unparsed("online",Integer.toString(count)),Placeholder.component("name",v.display()));
    }
    private void refresh() {
        if (!app.ready) return;
        frame++;
        int count=(int)Bukkit.getOnlinePlayers().stream().filter(p->app.staff==null || !app.staff.vanished(p.getUniqueId())).count();
        for (var p:Bukkit.getOnlinePlayers()) {
            UUID id=p.getUniqueId();
            var view=app.identity.get(id);
            if (view==null) continue;
            if (cfg.getBoolean("tablist")) {
                p.sendPlayerListHeaderAndFooter(render(cfg.getString("header",""),view,count),render(cfg.getString("footer",""),view,count));
                p.playerListName(view.prefix().append(view.display()).append(view.suffix()));
                p.setPlayerListOrder(Math.max(1,view.rank().weight()+1));
            }
            if (!view.sidebar()) {restore(p);continue;}
            var board=boards.computeIfAbsent(id,key->{
                original.put(key,p.getScoreboard());
                var created=Bukkit.getScoreboardManager().getNewScoreboard();
                created.registerNewObjective("rive",Criteria.DUMMY,render(cfg.getString("title",""),view,count)).setDisplaySlot(DisplaySlot.SIDEBAR);
                p.setScoreboard(created);
                return created;
            });
            var objective=Objects.requireNonNull(board.getObjective("rive"));
            var path="worlds."+p.getWorld().getName();
            var lines=cfg.getStringList(cfg.isList(path)?path:"lines");
            objective.displayName(render(cfg.getString("title",""),view,count));
            for(int i=0;i<15;i++) {
                String entry="line"+i;
                if (i>=lines.size()) {
                    if (objective.getScore(entry).isScoreSet()) board.resetScores(entry);
                } else {
                    var score=objective.getScore(entry);
                    var text=render(lines.get(i),view,count);
                    if (!text.equals(score.customName())) {score.setScore(15-i);score.customName(text);}
                }
            }
            if (cfg.getBoolean("nametags")) {
                var members=new HashSet<String>();
                for (var other:Bukkit.getOnlinePlayers()) {
                    var member=app.identity.get(other.getUniqueId());
                    if (member==null || !p.canSee(other)) continue;
                    String key=other.getName();
                    members.add(key);
                    var team=board.getTeam(key);
                    if (team==null) {team=board.registerNewTeam(key);team.addEntry(key);}
                    if (!team.prefix().equals(member.prefix())) team.prefix(member.prefix());
                    if (!team.suffix().equals(member.suffix())) team.suffix(member.suffix());
                }
                for (var team:board.getTeams()) if (!members.contains(team.getName())) team.unregister();
            }
        }
    }
    private void restore(Player p) {
        var board=boards.remove(p.getUniqueId());
        var previous=original.remove(p.getUniqueId());
        if (board!=null && p.getScoreboard()==board) p.setScoreboard(previous);
    }
    @EventHandler public void quit(PlayerQuitEvent e) {restore(e.getPlayer());}
    void close() {Bukkit.getOnlinePlayers().forEach(this::restore);}
}
