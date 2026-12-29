package dev.rive.paper;

import dev.rive.api.NetworkService;
import dev.rive.common.*;
import dev.rive.storage.Database.Delta;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.plugin.ServicePriority;

final class Network implements Listener,NetworkService,AutoCloseable {
    private static final String CHANNEL="rivecore:transfer";
    private final RiveCore app;
    private final String server;
    private final RedisBus redis;
    private final Envelope channel;
    private final List<String> destinations;
    private final int interval;
    private volatile int total;
    private final java.util.concurrent.atomic.AtomicBoolean publishing=new java.util.concurrent.atomic.AtomicBoolean();
    Network(RiveCore app) {
        this.app=app;
        server=app.db.server();
        var cfg=app.cfg.load("network");
        var sync=app.cfg.load("redis");
        interval=cfg.getInt("heartbeat-seconds");
        if (interval<5 || interval>300) throw new IllegalArgumentException("heartbeat");
        destinations=cfg.getStringList("servers").stream().map(Inputs::name).toList();
        channel=cfg.getBoolean("velocity")?new Envelope(System.getenv("RIVE_TRANSFER_KEY")):null;
        redis=sync.getBoolean("enabled")?new RedisBus(server,sync.getString("channel"),app.getLogger(),
                msg->app.main(()->receive(msg))):null;
        app.db.subscribe(event->{
            if (redis==null) return;
            var action=event.action();
            if (action.startsWith("rank.") || action.startsWith("permission.") || action.startsWith("grant.")) redis.send("policy",event.subject());
            if (action.startsWith("punish.") && !action.equals("punish.evidence")) redis.send("sanction",event.subject());
            if (action.equals("report.create")) redis.send("ticket",event.subject());
        });
        Bukkit.getPluginManager().registerEvents(this,app);
        Bukkit.getServicesManager().register(NetworkService.class,this,app,ServicePriority.Normal);
        Bukkit.getScheduler().runTaskTimer(app,this::heartbeat,20L,interval*20L);
        var routes=app.routes;
        if (channel!=null) {
            Bukkit.getMessenger().registerOutgoingPluginChannel(app,CHANNEL);
            for (String label:List.of("server","send"))
                routes.add("network",label,"command."+label,label.equals("send")?"<player> <server>":"<server>",c->{
                    boolean send=label.equals("send");
                    Player p=send ? c.online(c.arg(0)):c.player();
                    String dest=Inputs.name(c.arg(send?1:0));
                    if (!destinations.contains(dest)) throw new IllegalArgumentException("unknown");
                    c.intent(p,()->{
                        if (app.staff!=null && app.staff.frozen(p.getUniqueId())) throw new IllegalArgumentException("denied");
                        String data=channel.sign(new Envelope.Message(UUID.randomUUID(),System.currentTimeMillis(),server,
                                "transfer",p.getUniqueId()+" "+dest));
                        p.sendPluginMessage(app,CHANNEL,data.getBytes(StandardCharsets.UTF_8));
                    });
                },c->label.equals("send") && c.args.length<=1?c.names():destinations);
        }
        for (String label:List.of("network","servers","serverstatus"))
            routes.add("network",label,"",c->c.await(servers(),rows->rows.forEach(c::line)));
        if (redis!=null) routes.add("network","globalbroadcast","<message>",c->{
            var msg=Inputs.text(c.tail(0));
            c.intent(null,()->{
                redis.send("broadcast",msg);
                Bukkit.getOnlinePlayers().forEach(p->p.sendMessage(app.cfg.text("broadcast",msg)));
            });
        });
        for (String label:List.of("glist","find")) routes.add("network",label,label.equals("find")?"<name>":"",c->{
            String target=label.equals("find")?c.arg(0):"";
            c.await(app.db.read(tx->tx.rows("SELECT p.username,p.server_name FROM presence p JOIN servers s ON p.server_name=s.id "
                    +"WHERE s.heartbeat>? AND (p.username=? OR ?='') ORDER BY p.username LIMIT 100",
                    r->r.getString(1)+" @ "+r.getString(2),cutoff(),target,target)),c::line);
        });
        for (String label:List.of("maintenance","networkwhitelist")) routes.add("network",label,"<on|off|add|remove> [uuid]",c->{
            String op=c.arg(0);
            String flag=switch (op) {
                case "on","off" -> label;
                case "add","remove" -> "allow."+UUID.fromString(c.arg(1));
                default -> throw new IllegalArgumentException("usage");
            };
            c.await(app.db.change(c.actor(),flag,label,op,tx->{
                tx.update("DELETE FROM network_flags WHERE flag_id=?",flag);
                if (op.equals("on") || op.equals("add")) tx.update("INSERT INTO network_flags VALUES (?,'true')",flag);
                return new Delta<>(true,"",op);
            }),ok->c.done());
        });
    }
    private long cutoff() {return System.currentTimeMillis()-interval*3000L;}
    @Override public CompletableFuture<List<Server>> servers() {
        return app.db.read(tx->tx.rows("SELECT * FROM servers WHERE heartbeat>? ORDER BY id",
                r->new Server(r.getString(1),r.getLong(2),r.getInt(3),r.getInt(4),r.getDouble(5)),cutoff()));
    }
    int count() {return total;}
    void chat(String kind,String message) {if (redis!=null) redis.send(kind,message);}
    private void receive(Envelope.Message msg) {
        if (!app.ready) return;
        switch(msg.type()) {
            case "policy" -> {if(app.permissions!=null) app.permissions.refreshAll();}
            case "sanction" -> {if(app.discipline!=null) app.discipline.refresh(UUID.fromString(msg.body()));}
            case "staffjoin","staffquit","staffswitch" -> {
                if (app.staff!=null) app.staff.remote(msg.type(),msg.source()+" • "+msg.body());
            }
            case "ticket","broadcast","staffchat","adminchat","managementchat","builderchat","global" -> {
                String node=switch(msg.type()) {
                    case "ticket" -> "rivecore.command.reports";
                    case "staffchat" -> "rivecore.staff.chat";
                    case "global","broadcast" -> "";
                    default -> "rivecore.staff."+msg.type();
                };
                String key=msg.type().endsWith("chat")?"staffchat":msg.type();
                for(var p:Bukkit.getOnlinePlayers()) if(app.routes.allowed(p,node)
                        && (!key.equals("ticket") || app.staff==null || app.staff.alerts.enabled(p.getUniqueId())))
                    p.sendMessage(app.cfg.text(key,msg.source()+" • "+msg.body()));
            }
            default -> app.getLogger().warning("Unknown signed network event");
        }
    }
    @EventHandler(priority=EventPriority.HIGH) public void login(AsyncPlayerPreLoginEvent e) {
        if (!app.ready) return;
        var id=e.getUniqueId();
        try {
            boolean locked=app.db.read(tx->tx.rows("SELECT flag_id FROM network_flags WHERE flag_id IN ('networkwhitelist','maintenance',?)",
                    r->r.getString(1),"allow."+id)).thenApply(flags->!flags.isEmpty() && !flags.contains("allow."+id)).get(5,TimeUnit.SECONDS);
            if (locked) e.disallow(AsyncPlayerPreLoginEvent.Result.KICK_WHITELIST,app.cfg.text("maintenance",""));
        } catch (Exception ex) {
            if (ex instanceof InterruptedException) Thread.currentThread().interrupt();
            e.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER,app.cfg.text("unavailable",""));
        }
    }
    private void heartbeat() {
        if (!app.ready || !publishing.compareAndSet(false,true)) return;
        var users=new HashMap<UUID,String>();
        for (var p:Bukkit.getOnlinePlayers()) if (app.staff==null || !app.staff.vanished(p.getUniqueId()))
            users.put(p.getUniqueId(),p.getName());
        double tps=Bukkit.getTPS()[0];
        int max=Bukkit.getMaxPlayers();
        app.db.write(tx->{
            tx.update("DELETE FROM presence WHERE server_name=?",server);
            tx.update("DELETE FROM servers WHERE id=?",server);
            tx.update("INSERT INTO servers VALUES (?,?,?,?,?)",server,System.currentTimeMillis(),users.size(),max,tps);
            for(var user:users.entrySet()) tx.update("INSERT INTO presence VALUES (?,?,?)",user.getKey(),server,user.getValue());
            return tx.rows("SELECT id,online_count FROM servers WHERE heartbeat>?",r->Map.entry(r.getString(1),r.getInt(2)),cutoff());
        }).thenAccept(rows->{
            total=rows.stream().mapToInt(Map.Entry::getValue).sum();
            var ids=new HashSet<String>();
            rows.forEach(row->ids.add(row.getKey()));
            app.profiles.observations().servers(ids);
        }).whenComplete((ok,failure)->{
            publishing.set(false);
            if (failure!=null) app.getLogger().warning("Network heartbeat unavailable");
        });
    }
    @Override public void close() {
        if (redis!=null) redis.close();
        if (app.db!=null) app.db.write(tx->{
            tx.update("DELETE FROM presence WHERE server_name=?",server);
            return tx.update("DELETE FROM servers WHERE id=?",server);
        });
    }
}
