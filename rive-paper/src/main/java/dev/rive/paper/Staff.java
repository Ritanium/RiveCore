package dev.rive.paper;

import dev.rive.api.StaffService;
import net.kyori.adventure.text.Component;
import dev.rive.common.Inputs;
import dev.rive.storage.Database.Delta;
import java.util.*;
import java.util.concurrent.*;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.block.*;
import org.bukkit.event.inventory.*;
import io.papermc.paper.event.player.AsyncChatEvent;
import org.bukkit.event.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.*;
import org.bukkit.plugin.ServicePriority;
import com.destroystokyo.paper.event.server.PaperServerListPingEvent;

final class Staff implements Listener, StaffService {
    private final RiveCore app;
    private final Set<UUID> hidden=ConcurrentHashMap.newKeySet(), frozen=ConcurrentHashMap.newKeySet();
    final StaffAlerts alerts;
    private final Set<UUID> connected=new HashSet<>();
    private final Set<String> unsafe;
    private final Map<UUID,Boolean> collision=new HashMap<>();
    private final StaffDuty duty;
    private final Map<String,Material> tools=new LinkedHashMap<>();
    private final boolean indicator;
    Staff(RiveCore app) {
        this.app=app;
        unsafe=Set.copyOf(app.cfg.load("teleportation").getStringList("unsafe"));
        duty=new StaffDuty(app,this::announce,unsafe);
        var cfg=app.cfg.load("staff");
        alerts=new StaffAlerts(cfg);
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
            c.intent(p,()->{visibility(p,hide); c.toggle(hide);});
        },c->List.of());
        for (var label:List.of("freeze","unfreeze"))
            r.add("staff",label,"staff.freeze","<player>",c->{
                var p=c.online(c.arg(0));
                c.intent(p,()->{
                    if (label.equals("freeze")) {
                        frozen.add(p.getUniqueId());
                        app.menus.interrupt(p);
                    } else frozen.remove(p.getUniqueId());
                    p.sendMessage(app.cfg.text(label,""));
                    c.ok(app.identity.name(p));
                });
            },Routes.Call::names);
        for (var label:List.of("staffchat","adminchat","managementchat","builderchat")) {
            String node=label.equals("staffchat")?"staff.chat":"staff."+label;
            r.add("staff",label,node,"<message>",c->{
                var sender=c.sender instanceof Player player?app.identity.name(player):Component.text("Console");
                String text=Inputs.text(c.tail(0));
                var body=app.cfg.fragment("chat-body",sender,text);
                var msg=app.cfg.text("channel-"+label,body);
                for (var p:Bukkit.getOnlinePlayers()) if (r.allowed(p,"rivecore."+node)) p.sendMessage(msg);
                if (label.equals("staffchat")) app.integrations.staffChat(Texts.plain(sender),c.tail(0));
                if (app.network!=null) app.network.chat(label,sender,text);
                if (c.actor().console()) c.sender.sendMessage(msg);
            },c->List.of());
        }
        r.add("staff","stafflist","",c->c.field("Staff on duty",app.identity.list(Bukkit.getOnlinePlayers().stream().filter(p->onDuty(p.getUniqueId()) && c.visible(p))
                .toList())));
        r.add("staff","alerts","",c->c.toggle(alerts.toggle(c.player().getUniqueId())));
        r.add("staff","randomtp","",c->{
            var players=Bukkit.getOnlinePlayers().stream().filter(p->p!=c.sender && c.visible(p) && !onDuty(p.getUniqueId())).toList();
            if (players.isEmpty()) throw new IllegalArgumentException("empty");
            var target=players.get(ThreadLocalRandom.current().nextInt(players.size()));
            var player=c.player();
            c.intent(target,()->{
                if (app.travel!=null) app.travel.toPlayer(c,player,target);
                else inspectLocation(c,player,target);
            });
        });
        r.add("staff","inspect","<player>",c->{
            var p=c.online(c.arg(0));
            c.intent(p,()->c.show(c.details("Player inspection").add("Player",app.identity.name(p)).add("UUID",p.getUniqueId())
                    .add("Health",String.format(Locale.ROOT,"%.1f HP",p.getHealth())).add("Game mode",Details.title(p.getGameMode().name()))
                    .add("Ping",p.getPing()+" ms").add("World",p.getWorld().getName())
                    .add("Location",p.getLocation().toBlockLocation().toVector())));
        });
        for (var label:List.of("notes","staffnotes"))
            r.add("staff",label,"<player> [note]",c->c.await(app.profiles.resolve(c.arg(0)),id->notes(c,id)));
        for (var label:List.of("staffstats","staffinfo"))
            r.add("staff",label,"command."+label,"<player>",c->{
                if (c.args.length!=1) throw new IllegalArgumentException("usage");
                c.await(app.profiles.resolve(c.arg(0)),id->duty.statistics(c,id));
            },c->c.args.length<=1?c.names():List.of());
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
    // A standalone staff module still needs a safe destination when travel is disabled.
    private void inspectLocation(Routes.Call c,Player player,Player target) {
        var at=target.getLocation();
        c.await(Landing.load(at,false),ignored->{
            if (!target.isOnline() || !player.canSee(target) || onDuty(target.getUniqueId())) throw new IllegalArgumentException("unknown");
            if (player.isDead() || frozen(player.getUniqueId())) throw new IllegalArgumentException("denied");
            if (!Landing.safe(at,unsafe)) throw new IllegalArgumentException("unsafe");
            c.await(player.teleportAsync(at),ok->{if (ok) c.say("teleported",app.identity.name(player),app.identity.name(target)); else c.say("unsafe","");});
        });
    }
    private void notes(Routes.Call c,UUID id) {
        if (c.args.length==1) {
            c.sensitive(id,app.db.read(tx->tx.rows("SELECT issuer,body FROM staff_notes WHERE target=? ORDER BY recorded DESC LIMIT 50",
                    rs->Map.entry(rs.getString(1),rs.getString(2)),id)),rows->{
                if (rows.isEmpty()) {c.say("empty","");return;}
                var authors=rows.stream().map(Map.Entry::getKey).filter(key->!key.equals("console")).map(UUID::fromString).toList();
                c.await(app.identity.resolve(authors),names->{
                    for (var row:rows) {
                        var author=row.getKey().equals("console")?null:names.get(UUID.fromString(row.getKey()));
                        c.say("staff-note",author==null?row.getKey():author.display(app.identity),row.getValue());
                    }
                });
            });
            return;
        }
        String note=Inputs.text(c.tail(1));
        var actor=c.actor();
        c.await(app.db.change(actor,id.toString(),"staff.note","",tx->{
            app.access.guard(tx,actor,id,c.entry.node());
            tx.update("INSERT INTO staff_notes VALUES (?,?,?,?,?)",UUID.randomUUID(),id,actor.id(),note,System.currentTimeMillis());
            return new Delta<>(true,"",note);
        }),ok->c.about("note-added",id,c.arg(0),""));
    }
    private boolean canUseTools(Player p) {
        return onDuty(p.getUniqueId()) && app.routes.allowed(p,"rivecore.staff.mode");
    }
    private void menu(Routes.Call c,Player p) {
        if (!canUseTools(p)) throw new IllegalArgumentException("denied");
        var buttons=new ArrayList<Menus.Button>();
        tools.forEach((cmd,icon)->{
            if (app.routes.available(p,cmd)) buttons.add(app.menus.tool(cmd,icon,()->{
                if (!canUseTools(p) || !app.routes.available(p,cmd)) throw new IllegalArgumentException("denied");
                if (List.of("freeze","unfreeze","invsee","inspect","tp").contains(cmd))
                    app.menus.players(c,cmd,()->canUseTools(p) && app.routes.available(p,cmd),target->true,
                            target->p.performCommand("rivecore:"+cmd+" "+target.getName()),()->menu(c,p));
                else p.performCommand("rivecore:"+cmd);
            }));
        });
        app.menus.show(c,"staff",buttons);
    }
    void connected(Player player) {
        if (connected.add(player.getUniqueId())) presence(player,"staffjoin",app.identity.name(player));
    }
    void switched(Player player,String from) {
        if (connected.contains(player.getUniqueId())) presence(player,"staffswitch",app.identity.name(player).append(Component.text(" • "+from+" → "+app.db.server())));
    }
    private void presence(Player player,String key,Component body) {
        announce(player,key,body);
        var id=player.getUniqueId();
        if (app.network!=null && !vanished(id) && !alerts.silent(id)) app.network.chat(key,body,"");
    }
    void remote(String key,Component body) {
        for (var p:Bukkit.getOnlinePlayers())
            if (alerts.enabled(p.getUniqueId()) && app.routes.allowed(p,"rivecore.staff.chat"))
                p.sendMessage(app.cfg.text(key,body));
    }
    private void announce(Player staff,String key) {announce(staff,key,app.identity.name(staff));}
    private void announce(Player staff,String key,Component body) {
        var id=staff.getUniqueId();
        for (var p:Bukkit.getOnlinePlayers())
            if (app.routes.allowed(p,"rivecore.staff.chat") && (p==staff || p.canSee(staff))
                    && alerts.receives(p.getUniqueId(),id,vanished(id),app.routes.allowed(p,"rivecore.staff.vanish.see")))
                p.sendMessage(app.cfg.text(key,body));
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
        app.visibility(p,hide);
        app.profiles.observations().visibility(id,hide);
    }
    @EventHandler(priority=EventPriority.LOWEST) public void join(PlayerJoinEvent e) {
        var player=e.getPlayer();
        if (alerts.silent(player.getUniqueId())) e.joinMessage(null);
        refresh(player);
        if (app.ready) duty.recover(player,false);
        if (app.permissions==null) app.main(()->{
            if (player.isOnline() && app.routes.allowed(player,"rivecore.staff.mode")) app.integrations.staffJoin(player);
        });
    }
    @EventHandler(priority=EventPriority.HIGH,ignoreCancelled=true) public void death(PlayerDeathEvent e) {
        var player=e.getEntity();
        if (vanished(player.getUniqueId())) e.deathMessage(null);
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
        if (alerts.silent(id)) e.quitMessage(null);
        if (connected.remove(id)) presence(p,"staffquit",app.identity.name(p));
        if (app.permissions==null) app.integrations.staffLeave(id);
        duty.interrupt(p);
        if (hidden.remove(id)) {
            app.profiles.observations().visibility(id,false);
            e.quitMessage(null);
            p.setCollidable(collision.getOrDefault(id,true));
            collision.remove(id);
        }
        frozen.remove(id); alerts.leave(id);
    }
    @EventHandler public void move(PlayerMoveEvent e) {
        if (frozen(e.getPlayer().getUniqueId()) && e.hasChangedPosition()) e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void teleport(PlayerTeleportEvent e) {
        if (frozen(e.getPlayer().getUniqueId())) e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void portal(PlayerPortalEvent e) {
        if (frozen(e.getPlayer().getUniqueId())) e.setCancelled(true);
    }
    private boolean restricted(UUID id) {return vanished(id) || frozen(id);}
    @EventHandler public void interact(PlayerInteractEvent e) {
        if (restricted(e.getPlayer().getUniqueId())) e.setCancelled(true);
    }
    @EventHandler public void entity(PlayerInteractEntityEvent e) {
        if (restricted(e.getPlayer().getUniqueId()) || vanished(e.getRightClicked().getUniqueId())) e.setCancelled(true);
    }
    @EventHandler public void entityAt(PlayerInteractAtEntityEvent e) {entity(e);}
    @EventHandler public void pickup(EntityPickupItemEvent e) {
        if (restricted(e.getEntity().getUniqueId())) e.setCancelled(true);
    }
    @EventHandler public void drop(PlayerDropItemEvent e) {
        if (restricted(e.getPlayer().getUniqueId())) e.setCancelled(true);
    }
    @EventHandler public void swap(PlayerSwapHandItemsEvent e) {
        if (frozen(e.getPlayer().getUniqueId())) e.setCancelled(true);
    }
    @EventHandler public void click(InventoryClickEvent e) {
        if (frozen(e.getWhoClicked().getUniqueId())) e.setCancelled(true);
    }
    @EventHandler public void drag(InventoryDragEvent e) {
        if (frozen(e.getWhoClicked().getUniqueId())) e.setCancelled(true);
    }
    @EventHandler public void breakBlock(BlockBreakEvent e) {
        if (restricted(e.getPlayer().getUniqueId())) e.setCancelled(true);
    }
    @EventHandler public void placeBlock(BlockPlaceEvent e) {
        if (restricted(e.getPlayer().getUniqueId())) e.setCancelled(true);
    }
    @EventHandler public void target(EntityTargetLivingEntityEvent e) {
        if (e.getTarget()!=null && vanished(e.getTarget().getUniqueId())) e.setCancelled(true);
    }
    @EventHandler public void launch(ProjectileLaunchEvent e) {
        if (e.getEntity().getShooter() instanceof Player p && restricted(p.getUniqueId())) e.setCancelled(true);
    }
    @EventHandler public void attack(EntityDamageByEntityEvent e) {
        if (restricted(e.getDamager().getUniqueId()) || vanished(e.getEntity().getUniqueId())
                || e.getDamager() instanceof Projectile shot && shot.getShooter() instanceof Player p && restricted(p.getUniqueId()))
            e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.LOW,ignoreCancelled=true) public void chat(AsyncChatEvent e) {
        var player=e.getPlayer();
        if (!vanished(player.getUniqueId())) return;
        e.setCancelled(true);
        app.main(()->{if (player.isOnline()) player.sendMessage(app.cfg.text("hidden-chat",""));});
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
