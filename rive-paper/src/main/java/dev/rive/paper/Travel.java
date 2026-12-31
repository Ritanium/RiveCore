package dev.rive.paper;

import dev.rive.common.Inputs;
import dev.rive.storage.Database.Delta;
import java.util.*;
import java.util.concurrent.*;
import org.bukkit.*;
import org.bukkit.entity.Projectile;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.*;

final class Travel implements Listener {
    private final RiveCore app;
    private final YamlConfiguration config;
    private final Set<String> unsafe;
    private record Request(UUID player,long expiry,UUID token) {
        boolean matches(String[] args) {return args.length==0 || args.length==1 && token.toString().equals(args[0]);}
    }
    private record Spot(UUID world,double x,double y,double z,float yaw,float pitch) {
        Spot(Location loc) { this(loc.getWorld().getUID(),loc.getX(),loc.getY(),loc.getZ(),loc.getYaw(),loc.getPitch()); }
        Location location() {
            var w=Bukkit.getWorld(world);
            if (w==null) throw new IllegalArgumentException("unsafe");
            return new Location(w,x,y,z,yaw,pitch);
        }
    }
    private final Map<UUID,Request> requests=new HashMap<>();
    private final Map<UUID,Long> combat=new HashMap<>(), cooldown=new HashMap<>();
    private final Map<UUID,Location> back=new HashMap<>();
    private final Map<UUID,Location> pending=new HashMap<>();
    private final Set<UUID> departing=new HashSet<>();
    Travel(RiveCore app) {
        this.app=app;
        config=app.cfg.load("teleportation");
        unsafe=Set.copyOf(config.getStringList("unsafe"));
        for (String key:List.of("warmup-seconds","cooldown-seconds","combat-seconds","request-seconds","random-radius","home-limit"))
            if (!config.isInt(key) || config.getInt(key)<0) throw new IllegalArgumentException(key);
        if (config.getInt("random-radius")==0) throw new IllegalArgumentException("random-radius");
        Bukkit.getScheduler().runTaskTimer(app,() -> {
            long now=System.currentTimeMillis();
            combat.values().removeIf(until->until<=now);
            cooldown.values().removeIf(until->until<=now);
            requests.values().removeIf(request->request.expiry()<=now);
        },600,600);
        Bukkit.getPluginManager().registerEvents(this,app);
        for (String label:List.of("tp","tphere","tpall","tppos","back","spawn","setspawn","warp","warps","setwarp",
                "delwarp","home","homes","sethome","delhome","rtp","top","jump","tpa","tpaccept","tpdeny","world"))
            app.routes.add("teleportation",label,switch (label) {
                case "tp","tphere","tpa" -> "<player>";
                case "tppos" -> "<x> <y> <z>";
                case "world" -> "<world>";
                case "warp","setwarp","delwarp","delhome" -> "<name>";
                case "home","sethome" -> "[name]";
                default -> "";
            },this::run);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void damage(EntityDamageByEntityEvent e) {
        long end=System.currentTimeMillis()+config.getInt("combat-seconds")*1000L;
        if (e.getEntity() instanceof Player p) combat.put(p.getUniqueId(),end);
        if (e.getDamager() instanceof Player p) combat.put(p.getUniqueId(),end);
        else if (e.getDamager() instanceof Projectile shot && shot.getShooter() instanceof Player shooter)
            combat.put(shooter.getUniqueId(),end);
    }
    @EventHandler public void death(PlayerDeathEvent e) {
        var p=e.getEntity();
        pending.remove(p.getUniqueId());
        back.put(p.getUniqueId(),p.getLocation());
    }
    @EventHandler public void quit(PlayerQuitEvent e) {
        UUID id=e.getPlayer().getUniqueId();
        pending.remove(id);
        requests.remove(id);
        requests.values().removeIf(request->request.player().equals(id));
        back.remove(id);
    }
    static boolean moved(Location start,Location to) {
        return to==null || start.getWorld()!=to.getWorld() || start.distanceSquared(to)>0.04;
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true) public void move(PlayerMoveEvent e) {
        UUID id=e.getPlayer().getUniqueId();
        var start=pending.get(id);
        if (start!=null && moved(start,e.getTo())) {
            pending.remove(id);
            e.getPlayer().sendMessage(app.cfg.text("travel-cancelled",""));
        }
    }

    private void check(Routes.Call c,Player p,Player destination,boolean bypass) {
        if (!app.ready || !p.isOnline() || p.isDead() || Bukkit.getPlayer(p.getUniqueId())!=p
                || !c.player().isOnline() || !c.visible(p)) throw new IllegalArgumentException("unknown");
        c.require(c.entry.node());
        if (destination!=null && (!destination.isOnline() || !p.canSee(destination)))
            throw new IllegalArgumentException("unknown");
        if (c.label().equals("randomtp") && destination!=null && app.staff!=null && app.staff.onDuty(destination.getUniqueId()))
            throw new IllegalArgumentException("unknown");
        if (c.label().equals("tpaccept") && !app.routes.available(p,"tpa")) throw new IllegalArgumentException("denied");
        UUID id=p.getUniqueId();
        if (app.staff!=null && app.staff.frozen(id)) throw new IllegalArgumentException("denied");
        if (departing.contains(id)) throw new IllegalArgumentException("limit");
        if (bypass) {
            if (!app.routes.allowed(p,"rivecore.bypass.teleport")) throw new IllegalArgumentException("denied");
        } else if (Math.max(cooldown.getOrDefault(id,0L),combat.getOrDefault(id,0L))>System.currentTimeMillis())
            throw new IllegalArgumentException("limit");
    }

    private void teleport(Routes.Call c,Player p,Location loc,boolean top) {
        teleport(c,p,loc,top,null);
    }

    void toPlayer(Routes.Call c,Player traveler,Player destination) {
        teleport(c,traveler,destination.getLocation(),false,destination);
    }

    private void teleport(Routes.Call c,Player p,Location loc,boolean top,Player destination) {
        loc.checkFinite();
        UUID id=p.getUniqueId();
        boolean bypass=app.routes.allowed(p,"rivecore.bypass.teleport");
        check(c,p,destination,bypass);
        int delay=bypass?0:config.getInt("warmup-seconds");
        var start=p.getLocation();
        if (pending.putIfAbsent(id,start)!=null) throw new IllegalArgumentException("limit");
        if (delay>0) p.sendMessage(app.cfg.text("warmup",delay));
        Bukkit.getScheduler().runTaskLater(app,() -> {
            if (pending.get(id)!=start) return;
            if (!c.player().isOnline() || !p.isOnline()) { pending.remove(id); return; }
            CompletableFuture<Void> ready;
            try {
                check(c,p,destination,bypass);
                ready=Landing.load(loc,true);
            } catch (RuntimeException failure) {
                pending.remove(id);
                c.error(failure);
                return;
            }
            ready.whenComplete((unused,error)->app.main(()->{
                if (pending.get(id)!=start) return;
                pending.remove(id);
                if (!c.player().isOnline() || !p.isOnline()) return;
                if (error!=null) { c.error(error); return; }
                c.safe(()->{
                    check(c,p,destination,bypass);
                    if (moved(start,p.getLocation()) || !Landing.loaded(loc)) throw new IllegalArgumentException("unsafe");
                    if (top) loc.setY(loc.getWorld().getHighestBlockYAt(loc)+1);
                    if (!Landing.safe(loc,unsafe)) throw new IllegalArgumentException("unsafe");
                    depart(c,p,start,loc);
                });
            }));
        },delay*20L+1);
    }

    private void depart(Routes.Call c,Player p,Location start,Location destination) {
        UUID id=p.getUniqueId();
        departing.add(id);
        try {
            p.teleportAsync(destination).whenComplete((ok,error) -> app.main(() -> {
                departing.remove(id);
                boolean success=error==null && Boolean.TRUE.equals(ok);
                if (success) {
                    cooldown.put(id,System.currentTimeMillis()+config.getInt("cooldown-seconds")*1000L);
                    if (p.isOnline() && !p.isDead() && Bukkit.getPlayer(id)==p) back.put(id,start);
                }
                if (!c.player().isOnline()) return;
                if (error!=null) c.error(error);
                else if (!success) c.say("unsafe","");
                else {
                    c.say("teleported",app.identity.name(p),destination.getWorld().getName()+" "+
                            destination.getBlockX()+" "+destination.getBlockY()+" "+destination.getBlockZ());
                    if (p!=c.sender && p.isOnline()) p.sendMessage(app.cfg.text("travel-arrived",""));
                }
            }));
        } catch (RuntimeException failure) {
            departing.remove(id);
            throw failure;
        }
    }
    private void summon(Routes.Call c,Player target) {
        c.intent(target,()->teleport(c,target,c.player().getLocation(),false));
    }
    private void run(Routes.Call c) {
        Player p=c.player();
        UUID id=p.getUniqueId();
        var w=p.getWorld();
        switch(c.label()) {
            case "tp" -> toPlayer(c,p,c.online(c.arg(0)));
            case "tphere" -> summon(c,c.online(c.arg(0)));
            case "tpall" -> {
                var targets=Bukkit.getOnlinePlayers().stream().filter(t->t!=p && c.visible(t)).toList();
                if (targets.isEmpty()) throw new IllegalArgumentException("no-players");
                targets.forEach(t->c.safe(()->summon(c,t)));
            }
            case "tppos" -> teleport(c,p,new Location(w,Double.parseDouble(c.arg(0)),Double.parseDouble(c.arg(1)),
                    Double.parseDouble(c.arg(2))),false);
            case "back" -> teleport(c,p,Optional.ofNullable(back.get(id)).orElseThrow(()->new IllegalArgumentException("no-destination")).clone(),false);
            case "top" -> teleport(c,p,p.getLocation(),true);
            case "world" -> teleport(c,p,Optional.ofNullable(Bukkit.getWorld(c.arg(0))).orElseThrow().getSpawnLocation(),false);
            case "jump" -> teleport(c,p,Optional.ofNullable(p.getTargetBlockExact(80)).orElseThrow().getLocation().add(.5,1,.5),false);
            case "rtp" -> {
                int r=config.getInt("random-radius");
                var rand=ThreadLocalRandom.current();
                teleport(c,p,w.getSpawnLocation().add(rand.nextInt(-r,r)+.5,0,rand.nextInt(-r,r)+.5),true);
            }
            case "tpa" -> {
                var other=c.online(c.arg(0));
                if (other==p) throw new IllegalArgumentException("invalid");
                if (!app.routes.visible(other,p)) throw new IllegalArgumentException("unknown");
                var req=new Request(id,System.currentTimeMillis()+config.getInt("request-seconds")*1000L,UUID.randomUUID());
                requests.put(other.getUniqueId(),req);
                var message=app.cfg.text("request",app.identity.name(p));
                if (app.routes.available(other,"tpaccept"))
                    message=message.appendSpace().append(app.cfg.action("accept","tpaccept "+req.token()));
                if (app.routes.available(other,"tpdeny"))
                    message=message.appendSpace().append(app.cfg.action("deny","tpdeny "+req.token()));
                other.sendMessage(message);
                c.ok(app.identity.name(other));
            }
            case "tpaccept","tpdeny" -> {
                var req=requests.get(id);
                if (req==null || !req.matches(c.args)) throw new IllegalArgumentException("request-expired");
                requests.remove(id);
                if (req.expiry()<=System.currentTimeMillis()) throw new IllegalArgumentException("request-expired");
                var requester=Bukkit.getPlayer(req.player());
                if (requester==null || !app.routes.visible(requester,p) || !c.visible(requester)) throw new IllegalArgumentException("unknown");
                if (c.label().equals("tpaccept")) toPlayer(c,requester,p);
                else {
                    c.ok(app.identity.name(requester));
                    requester.sendMessage(app.cfg.text("request-denied",app.identity.name(p)));
                }
            }
            default -> location(c,p);
        }
    }
    private void location(Routes.Call c,Player p) {
        String key=c.label();
        boolean home=key.contains("home");
        String owner=home?p.getUniqueId().toString():key.contains("spawn")?"spawn":"warp";
        String server=app.db.server();
        if (key.equals("warps") || key.equals("homes")) {
            app.menus.browse(c,app.db.read(tx->tx.rows("SELECT label FROM locations WHERE server_name=? AND owner_id=? ORDER BY label",
                    r->r.getString(1),server,owner)),home?"home":"warp",name->true);
            return;
        }
        String label=owner.equals("spawn")?"spawn":Inputs.name(home?c.opt(0,"home"):c.arg(0));
        if (!key.startsWith("set") && !key.startsWith("del")) {
            c.await(app.db.read(tx->tx.first("SELECT * FROM locations WHERE server_name=? AND owner_id=? AND label=?",
                    r->new Spot(UUID.fromString(r.getString(4)),r.getDouble(5),r.getDouble(6),r.getDouble(7),r.getFloat(8),r.getFloat(9)),
                    server,owner,label)),opt -> {
                if (opt.isEmpty() && !owner.equals("spawn")) throw new IllegalArgumentException("location-missing");
                teleport(c,p,opt.map(Spot::location).orElseGet(()->p.getWorld().getSpawnLocation()),false);
            });
            return;
        }
        var s=new Spot(p.getLocation());
        int limit=config.getIntegerList("home-tiers").stream().filter(n->c.can("rivecore.home.limit."+n))
                .mapToInt(Integer::intValue).max().orElse(config.getInt("home-limit"));
        c.await(app.db.change(c.actor(),owner,key,label,tx->{
            int existed=tx.update("DELETE FROM locations WHERE server_name=? AND owner_id=? AND label=?",server,owner,label);
            if (key.startsWith("set")) {
                if (home && tx.first("SELECT COUNT(*) FROM locations WHERE server_name=? AND owner_id=?",r->r.getInt(1),server,owner)
                        .orElseThrow()>=limit) throw new IllegalArgumentException("home-limit");
                tx.update("INSERT INTO locations VALUES (?,?,?,?,?,?,?,?,?)",server,owner,label,s.world,s.x,s.y,s.z,s.yaw,s.pitch);
            } else if (existed==0) throw new IllegalArgumentException("location-missing");
            return new Delta<>(true,""+existed,key.startsWith("set")?s.toString():"");
        }),ok->{
            if (!owner.equals("spawn")) app.routes.suggestions.refresh(owner);
            c.ok(label);
        });
    }
}
