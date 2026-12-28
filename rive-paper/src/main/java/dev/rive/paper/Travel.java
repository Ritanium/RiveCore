package dev.rive.paper;

import dev.rive.common.Inputs;
import dev.rive.storage.Database.Delta;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.*;

final class Travel implements Listener {
    private final RiveCore app;
    private final YamlConfiguration config;
    private final Set<String> unsafe;
    private record Request(UUID player,long expiry) {}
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
    private final Map<UUID,UUID> pending=new HashMap<>();
    Travel(RiveCore app) {
        this.app=app;
        config=app.cfg.load("teleportation");
        unsafe=Set.copyOf(config.getStringList("unsafe"));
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
    @EventHandler(ignoreCancelled=true) public void damage(EntityDamageByEntityEvent e) {
        long end=System.currentTimeMillis()+config.getInt("combat-seconds")*1000L;
        if (e.getEntity() instanceof Player p) combat.put(p.getUniqueId(),end);
        if (e.getDamager() instanceof Player p) combat.put(p.getUniqueId(),end);
    }
    @EventHandler public void death(PlayerDeathEvent e) {
        var p=e.getEntity();
        pending.remove(p.getUniqueId());
        back.put(p.getUniqueId(),p.getLocation());
    }
    @EventHandler public void quit(PlayerQuitEvent e) {
        UUID id=e.getPlayer().getUniqueId();
        pending.remove(id); requests.remove(id); requests.values().removeIf(request->request.player().equals(id)); combat.remove(id); cooldown.remove(id); back.remove(id);
    }
    @EventHandler(ignoreCancelled=true) public void move(PlayerMoveEvent e) {
        if (e.hasChangedBlock()) pending.remove(e.getPlayer().getUniqueId());
    }
    static boolean safe(Location to,Set<String> unsafe) {
        var world=to.getWorld();
        if (!world.getWorldBorder().isInside(to) || to.getBlockY()<=world.getMinHeight()
                || to.getBlockY()+1>=world.getMaxHeight()) return false;
        for (double dx:new double[]{-0.31,0.31}) for (double dz:new double[]{-0.31,0.31}) {
            Block block=to.clone().add(dx,0,dz).getBlock();
            for(int y= -1;y<=1;y++) {
                var b=block.getRelative(0,y,0);
                if (unsafe.contains(b.getType().name()) || b.isLiquid() ||
                        (y<0 ? !b.getType().isSolid() : !b.isPassable())) return false;
            }
        }
        return true;
    }
    void teleport(Routes.Call c,Player p,Location loc,boolean top) {
        loc.checkFinite();
        if (Math.abs(loc.getX())>29999980 || Math.abs(loc.getZ())>29999980 || !loc.getWorld().getWorldBorder().isInside(loc))
            throw new IllegalArgumentException("unsafe");
        UUID id=p.getUniqueId(), token=UUID.randomUUID();
        boolean bypass=c.can("rivecore.bypass.teleport");
        if (!bypass && Math.max(cooldown.getOrDefault(id,0L),combat.getOrDefault(id,0L))>System.currentTimeMillis())
            throw new IllegalArgumentException("limit");
        int delay=bypass?0:config.getInt("warmup-seconds");
        pending.put(id,token);
        if (delay>0) p.sendMessage(app.cfg.text("warmup",delay));
        var start=p.getLocation();
        Bukkit.getScheduler().runTaskLater(app,()->{
            if (!token.equals(pending.get(id)) || !p.isOnline()) return;
            c.await(loc.getWorld().getChunkAtAsync(loc),chunk -> {
                if (!pending.remove(id,token) || !p.isOnline() || !c.visible(p) || !p.getWorld().equals(start.getWorld())
                        || p.getLocation().distanceSquared(start)>0.04) return;
                if (!bypass && combat.getOrDefault(id,0L)>System.currentTimeMillis()) throw new IllegalArgumentException("limit");
                if (top) loc.setY(loc.getWorld().getHighestBlockYAt(loc)+1);
                if (!safe(loc,unsafe)) throw new IllegalArgumentException("unsafe");
                c.await(p.teleportAsync(loc),ok -> {
                    if (!ok) throw new IllegalArgumentException("unsafe");
                    back.put(id,start);
                    cooldown.put(id,System.currentTimeMillis()+config.getInt("cooldown-seconds")*1000L);
                    c.done();
                });
            });
        },delay*20L+1);
    }
    private void summon(Routes.Call c,Player target) {
        c.intent(target,()->teleport(c,target,c.player().getLocation(),false));
    }
    private void run(Routes.Call c) {
        Player p=c.player();
        UUID id=p.getUniqueId();
        var w=p.getWorld();
        switch(c.label()) {
            case "tp" -> teleport(c,p,c.online(c.arg(0)).getLocation(),false);
            case "tphere" -> summon(c,c.online(c.arg(0)));
            case "tpall" -> Bukkit.getOnlinePlayers().stream().filter(t->t!=p && c.visible(t))
                    .forEach(t->c.safe(()->summon(c,t)));
            case "tppos" -> teleport(c,p,new Location(w,Double.parseDouble(c.arg(0)),Double.parseDouble(c.arg(1)),
                    Double.parseDouble(c.arg(2))),false);
            case "back" -> teleport(c,p,Optional.ofNullable(back.get(id)).orElseThrow().clone(),false);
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
                requests.put(other.getUniqueId(),new Request(id,System.currentTimeMillis()+config.getInt("request-seconds")*1000L));
                other.sendMessage(app.cfg.text("request",p.getName()));
                c.done();
            }
            case "tpaccept","tpdeny" -> {
                var req=Optional.ofNullable(requests.remove(id)).orElseThrow();
                var requester=Bukkit.getPlayer(req.player());
                if (req.expiry()<=System.currentTimeMillis() || requester==null || !requester.canSee(p) || !p.canSee(requester)) throw new IllegalArgumentException("unknown");
                if (c.label().equals("tpaccept")) teleport(c,requester,p.getLocation(),false);
                else c.done();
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
            c.await(app.db.read(tx->tx.rows("SELECT label FROM locations WHERE server_name=? AND owner_id=? ORDER BY label",
                    r->r.getString(1),server,owner)),rows->app.menus.select(p,key,rows,v->p.performCommand((home?"home ":"warp ")+v)));
            return;
        }
        String label=owner.equals("spawn")?"spawn":Inputs.name(home?c.opt(0,"home"):c.arg(0));
        if (!key.startsWith("set") && !key.startsWith("del")) {
            c.await(app.db.read(tx->tx.first("SELECT * FROM locations WHERE server_name=? AND owner_id=? AND label=?",
                    r->new Spot(UUID.fromString(r.getString(4)),r.getDouble(5),r.getDouble(6),r.getDouble(7),r.getFloat(8),r.getFloat(9)),
                    server,owner,label)),opt -> {
                if (opt.isEmpty() && !owner.equals("spawn")) throw new IllegalArgumentException("unknown");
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
                        .orElseThrow()>=limit) throw new IllegalArgumentException("limit");
                tx.update("INSERT INTO locations VALUES (?,?,?,?,?,?,?,?,?)",server,owner,label,s.world,s.x,s.y,s.z,s.yaw,s.pitch);
            } else if (existed==0) throw new IllegalArgumentException("unknown");
            return new Delta<>(true,""+existed,key.startsWith("set")?s.toString():"");
        }),ok->c.done());
    }
}
