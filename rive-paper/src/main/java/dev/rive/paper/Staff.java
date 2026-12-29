package dev.rive.paper;

import dev.rive.api.StaffService;
import dev.rive.common.Inputs;
import dev.rive.storage.Database.Delta;
import java.util.*;
import java.util.concurrent.*;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.*;
import org.bukkit.plugin.ServicePriority;
import com.destroystokyo.paper.event.server.PaperServerListPingEvent;

final class Staff implements Listener, StaffService {
    private final RiveCore app;
    private final Set<UUID> hidden=ConcurrentHashMap.newKeySet(), frozen=ConcurrentHashMap.newKeySet();
    private final Set<UUID> mutedAlerts=new HashSet<>();
    private final Map<UUID,Boolean> collision=new HashMap<>();
    private final StaffDuty duty;
    private final Map<String,Material> tools=new LinkedHashMap<>();
    private final boolean indicator;
    Staff(RiveCore app) {
        this.app=app;
        duty=new StaffDuty(app,this::announce);
        var cfg=app.cfg.load("staff");
        indicator=cfg.getBoolean("indicator");
        var items=Objects.requireNonNull(cfg.getConfigurationSection("tools"));
        for (var key:items.getKeys(false)) tools.put(key,Material.valueOf(items.getString(key,"")));
        Bukkit.getPluginManager().registerEvents(this,app);
        Bukkit.getServicesManager().register(StaffService.class,this,app,ServicePriority.Normal);
        var r=app.routes;
        for (var label:List.of("staff","staffmode","staffduty")) r.add("staff",label,"staff.mode","",c->{
            var p=c.player();
            if (label.equals("staff") && onDuty(p.getUniqueId())) menu(c,p);
            else if (onDuty(p.getUniqueId())) duty.finish(p);
            else duty.enter(c,p,()->menu(c,p));
        },c->List.of());
        r.add("staff","staffreturn","","",c->duty.recover(c.player(),true),c->List.of());
        r.add("staff","vanish","staff.vanish","",c->{
            var p=c.player();
            boolean hide=!vanished(p.getUniqueId());
            c.intent(p,()->{visibility(p,hide); c.line(hide);});
        },c->List.of());
        for (var label:List.of("freeze","unfreeze"))
            r.add("staff",label,"staff.freeze","<player>",c->{
                var p=c.online(c.arg(0));
                c.intent(p,()->{
                    if (label.equals("freeze")) frozen.add(p.getUniqueId()); else frozen.remove(p.getUniqueId());
                    p.sendMessage(app.cfg.text(label,""));
                    c.done();
                });
            },Routes.Call::names);
        for (var label:List.of("staffchat","adminchat","managementchat","builderchat")) {
            String node=label.equals("staffchat")?"staff.chat":"staff."+label;
            r.add("staff",label,node,"<message>",c->{
                var msg=app.cfg.text("staffchat",label+" • "+c.actor().name()+" • "+Inputs.text(c.tail(0)));
                for (var p:Bukkit.getOnlinePlayers()) if (r.allowed(p,"rivecore."+node)) p.sendMessage(msg);
                if (label.equals("staffchat")) app.integrations.staffChat(c.actor().name(),c.tail(0));
                if (app.network!=null) app.network.chat(label,label+" • "+c.actor().name()+" • "+c.tail(0));
                if (c.actor().console()) c.sender.sendMessage(msg);
            },c->List.of());
        }
        r.add("staff","stafflist","",c->c.line(Bukkit.getOnlinePlayers().stream().filter(p->onDuty(p.getUniqueId()) && c.visible(p))
                .map(Player::getName).toList()));
        r.add("staff","alerts","",c->{
            var id=c.player().getUniqueId();
            if (!mutedAlerts.add(id)) mutedAlerts.remove(id);
            c.line(!mutedAlerts.contains(id));
        });
        r.add("staff","randomtp","",c->{
            var players=Bukkit.getOnlinePlayers().stream().filter(p->p!=c.sender && c.visible(p) && !onDuty(p.getUniqueId())).toList();
            if (players.isEmpty()) throw new IllegalArgumentException("empty");
            var target=players.get(ThreadLocalRandom.current().nextInt(players.size()));
            c.intent(c.player(),()->c.await(c.player().teleportAsync(target.getLocation()),c::line));
        });
        r.add("staff","inspect","<player>",c->{
            var p=c.online(c.arg(0));
            c.intent(p,()->c.line(List.of(p.getName(),p.getUniqueId(),p.getHealth(),p.getGameMode(),p.getPing(),p.getLocation())));
        });
        for (var label:List.of("notes","staffnotes","staffstats","staffinfo"))
            r.add("staff",label,"<player> [note]",c->c.await(app.profiles.resolve(c.arg(0)),id->info(c,id)));
        Bukkit.getScheduler().runTaskTimer(app,()->{
            for (var p:Bukkit.getOnlinePlayers()) {
                if (vanished(p.getUniqueId())) {
                    if (!r.allowed(p,"rivecore.staff.vanish")) visibility(p,false);
                    else if (indicator) p.sendActionBar(app.cfg.text("vanished",""));
                }
                if (onDuty(p.getUniqueId()) && !r.allowed(p,"rivecore.staff.mode")) duty.finish(p);
            }
        },20,20);
    }
    @Override public boolean onDuty(UUID id) {return duty.active(id);}
    @Override public boolean vanished(UUID id) {return hidden.contains(id);}
    @Override public boolean frozen(UUID id) {return frozen.contains(id);}
    private void info(Routes.Call c,UUID id) {
        if (c.label().endsWith("notes")) {
            if (c.args.length==1) c.sensitive(id,app.db.read(tx->tx.rows("SELECT issuer,body FROM staff_notes WHERE target=? ORDER BY recorded DESC LIMIT 50",
                    rs->rs.getString(1)+" "+rs.getString(2),id)),rows->rows.forEach(c::line));
            else {
                String note=Inputs.text(c.tail(1));
                var actor=c.actor();
                c.await(app.db.change(actor,id.toString(),"staff.note","",tx->{
                    app.access.guard(tx,actor,id,c.entry.node());
                    tx.update("INSERT INTO staff_notes VALUES (?,?,?,?,?)",UUID.randomUUID(),id,actor.id(),note,System.currentTimeMillis());
                    return new Delta<>(true,"",note);
                }),ok->c.done());
            }
        } else c.sensitive(id,app.db.read(tx->Map.of(
                "duty_ms",tx.first("SELECT COALESCE(SUM(ended-started),0) FROM staff_sessions WHERE player=? AND ended>0",r->r.getLong(1),id).orElse(0L),
                "reports",tx.first("SELECT COUNT(*) FROM reports WHERE assignee=? AND resolved>0",r->r.getLong(1),id).orElse(0L),
                "punishments",tx.first("SELECT COUNT(*) FROM punishments WHERE issuer=?",r->r.getLong(1),id).orElse(0L))),c::line);
    }
    private void menu(Routes.Call c,Player p) {
        var buttons=new ArrayList<Menus.Button>();
        tools.forEach((cmd,icon)->{
            String node=switch(cmd) {
                case "staffmode"->"rivecore.staff.mode";
                case "freeze","vanish"->"rivecore.staff."+cmd;
                default->"rivecore.command."+cmd;
            };
            if (c.can(node)) buttons.add(new Menus.Button(cmd,icon,()->{
                if (List.of("freeze","invsee","inspect","tp").contains(cmd))
                    app.menus.select(p,cmd,c.names(),name->p.performCommand("rivecore:"+cmd+" "+name));
                else p.performCommand("rivecore:"+cmd);
            }));
        });
        app.menus.show(p,"staff",buttons,0);
    }
    private void announce(Player staff,String key) {
        for (var p:Bukkit.getOnlinePlayers()) if (app.routes.allowed(p,"rivecore.staff.chat") && !mutedAlerts.contains(p.getUniqueId()))
            p.sendMessage(app.cfg.text(key,staff.getName()));
    }
    void refresh(Player viewer) {
        for (UUID id:hidden) {
            var p=Bukkit.getPlayer(id);
            if (p==null || p==viewer) continue;
            if (app.routes.allowed(viewer,"rivecore.staff.vanish.see")) viewer.showPlayer(app,p); else viewer.hidePlayer(app,p);
        }
    }
    private void visibility(Player p,boolean hide) {
        var id=p.getUniqueId();
        if (hide==hidden.contains(id)) return;
        if (hide) {
            hidden.add(id);
            collision.putIfAbsent(id,p.isCollidable());
            p.setCollidable(false);
            Bukkit.getOnlinePlayers().forEach(this::refresh);
        } else {
            hidden.remove(id);
            p.setCollidable(collision.getOrDefault(id,true));
            collision.remove(id);
            for (var viewer:Bukkit.getOnlinePlayers()) if (viewer!=p) viewer.showPlayer(app,p);
        }
        app.profiles.observations().visibility(id,hide);
    }
    @EventHandler(priority=EventPriority.LOWEST) public void join(PlayerJoinEvent e) {
        refresh(e.getPlayer());
        if (app.ready) duty.recover(e.getPlayer(),false);
    }
    @EventHandler(priority=EventPriority.HIGH,ignoreCancelled=true) public void death(PlayerDeathEvent e) {
        var player=e.getEntity();
        if (onDuty(player.getUniqueId())) {
            e.setKeepInventory(true);
            e.getDrops().clear();
        }
        duty.interrupt(player);
    }
    @EventHandler public void respawn(PlayerRespawnEvent e) {
        var p=e.getPlayer();
        app.main(()->{if (app.ready && p.isOnline()) duty.recover(p,false);});
    }
    @EventHandler public void quit(PlayerQuitEvent e) {
        var p=e.getPlayer();
        var id=p.getUniqueId();
        if (hidden.remove(id)) {
            app.profiles.observations().visibility(id,false);
            e.quitMessage(null);
            p.setCollidable(collision.getOrDefault(id,true));
            collision.remove(id);
        }
        duty.interrupt(p);
        frozen.remove(id); mutedAlerts.remove(id);
    }
    @EventHandler public void move(PlayerMoveEvent e) {
        if (frozen(e.getPlayer().getUniqueId()) && e.hasChangedPosition()) e.setCancelled(true);
    }
    @EventHandler public void interact(PlayerInteractEvent e) {
        if (vanished(e.getPlayer().getUniqueId()) || frozen(e.getPlayer().getUniqueId())) e.setCancelled(true);
    }
    @EventHandler public void entity(PlayerInteractEntityEvent e) {
        if (vanished(e.getPlayer().getUniqueId()) || frozen(e.getPlayer().getUniqueId())) e.setCancelled(true);
    }
    @EventHandler public void pickup(EntityPickupItemEvent e) { if (vanished(e.getEntity().getUniqueId())) e.setCancelled(true); }
    @EventHandler public void target(EntityTargetLivingEntityEvent e) {
        if (e.getTarget()!=null && vanished(e.getTarget().getUniqueId())) e.setCancelled(true);
    }
    @EventHandler public void attack(EntityDamageByEntityEvent e) {
        if (vanished(e.getDamager().getUniqueId()) || frozen(e.getDamager().getUniqueId()) || vanished(e.getEntity().getUniqueId())) e.setCancelled(true);
    }
    @EventHandler public void ping(PaperServerListPingEvent e) {
        e.getListedPlayers().removeIf(info->vanished(info.id()));
        if (!hidden.isEmpty() && !e.shouldHidePlayers()) e.setNumPlayers(Math.max(0,e.getNumPlayers()-hidden.size()));
    }
    void close() {
        for (var p:Bukkit.getOnlinePlayers()) {
            if (vanished(p.getUniqueId())) visibility(p,false);
            duty.interrupt(p);
        }
    }
}
