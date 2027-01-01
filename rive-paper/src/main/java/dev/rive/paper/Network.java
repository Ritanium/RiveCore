package dev.rive.paper;

import dev.rive.api.NetworkService;
import dev.rive.common.*;
import dev.rive.storage.Database.Delta;
import dev.rive.storage.NetworkPresence;
import java.time.Clock;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.plugin.ServicePriority;

final class Network implements Listener,NetworkService {
    private static final String CHANNEL="rivecore:transfer";
    private final RiveCore app;
    private final String server;
    private final RedisBus redis;
    private final RemoteActions remote;
    private final Envelope channel;
    private final ServerGroups destinations;
    final NetworkPresence presence;
    private final int interval;
    private volatile int total;
    private CompletableFuture<Void> publishing=CompletableFuture.completedFuture(null);
    Network(RiveCore app) {
        this.app=app;
        server=app.db.server();
        var cfg=app.cfg.load("network");
        var sync=app.cfg.load("redis");
        interval=cfg.getInt("heartbeat-seconds");
        presence=new NetworkPresence(app.db,Clock.systemUTC(),interval);
        destinations=new ServerGroups(cfg);
        channel=cfg.getBoolean("velocity")?new Envelope(System.getenv("RIVE_TRANSFER_KEY")):null;
        redis=sync.getBoolean("enabled")?new RedisBus(server,sync.getString("channel"),app.getLogger(),
                msg->app.main(()->receive(msg))):null;
        try {remote=RemoteActions.configure(app,cfg,redis);}
        catch (RuntimeException error) {
            if (redis!=null) redis.close();
            throw error;
        }
        app.db.subscribe(event->{
            if (redis==null) return;
            var action=event.action();
            redis.sendPolicy(action,event.subject());
            if (action.startsWith("punish.") && !action.equals("punish.evidence")) redis.send("sanction",event.subject());
            if (action.equals("report.create")) redis.send("ticket",event.subject());
        });
        Bukkit.getPluginManager().registerEvents(this,app);
        Bukkit.getServicesManager().register(NetworkService.class,this,app,ServicePriority.Normal);
        var routes=app.routes;
        if (channel!=null) {
            Bukkit.getMessenger().registerOutgoingPluginChannel(app,CHANNEL);
            for (String label:List.of("server","send"))
                routes.add("network",label,"command."+label,label.equals("send")?"<player> <server|#group>":"[server|#group|--menu]",
                        this::transfer,c->{
                            if (label.equals("send")) return c.args.length<=1?c.names():destinations.choices(server);
                            if (c.args.length>1) return List.of();
                            var choices=new ArrayList<>(destinations.choices(server));
                            if (c.sender instanceof Player) choices.add("--menu");
                            return choices;
                        });
        }
        for (String label:List.of("network","servers","serverstatus"))
            routes.add("network",label,"command."+label,"[server|#group]",c->{
                var selected=c.args.length==0?null:destinations.members(c.arg(0));
                c.await(servers(),rows->{
                    var matches=rows.stream().filter(s->selected==null || selected.contains(s.id())).toList();
                    if (matches.isEmpty()) c.say("server-unavailable","");
                    else for (var host:matches) c.show(c.details("Server status").add("Server",host.id())
                            .add("Online",host.online()+"/"+host.capacity()).add("TPS",String.format(Locale.ROOT,"%.1f",host.tps())));
                });
            },c->destinations.choices(""));
        if (redis!=null) routes.add("network","globalbroadcast","<message>",c->{
            var msg=Inputs.text(c.tail(0));
            c.intent(null,()->{
                redis.send("broadcast",msg);
                Bukkit.getOnlinePlayers().forEach(p->p.sendMessage(app.cfg.text("broadcast",msg)));
            });
        });
        for (String label:List.of("glist","find")) routes.add("network",label,label.equals("find")?"<name>":"[page]",c->{
            boolean find=label.equals("find");
            var target=find?c.arg(0):"";
            int offset=find?0:100*(Utilities.number(c.opt(0,"1"),1,10000)-1);
            c.await(presence.online(target,offset),rows->c.await(app.identity.resolve(rows.stream().map(row->row.id()).toList()),names->{
                var online=rows.stream().filter(row->app.staff==null || !app.staff.vanished(row.id()))
                        .map(row->{
                            var entry=names.get(row.id());
                            var name=entry==null?app.identity.name(row.id(),row.username()):entry.display(app.identity);
                            return name.append(net.kyori.adventure.text.Component.text(" @ "+row.server()));
                        }).toList();
                if (online.isEmpty()) c.say("empty",""); else c.field(find?"Player location":"Network players",Texts.list(online));
            }));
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
            }),ok->{
                if (op.equals("add") || op.equals("remove")) c.about("network-access-"+op,UUID.fromString(c.arg(1)),c.arg(1),"");
                else c.say("network-"+label+"-"+op,"");
            });
        });
    }
    private void transfer(Routes.Call c) {
        boolean send=c.label().equals("send");
        if (!send && c.args.length==0) {
            var choices=destinations.choices(server);
            if (choices.isEmpty()) c.say("server-unavailable","");
            else c.say("servers-available",Texts.highlight(choices));
            return;
        }
        var player=send?c.online(c.arg(0)):c.player();
        String selector=c.arg(send?1:0);
        if (!send && selector.equals("--menu")) {
            if (c.args.length!=1) throw new IllegalArgumentException("usage");
            selectorMenu(c,player);
            return;
        }
        if (selector.startsWith("#")) {
            destinations.members(selector);
            c.await(servers(),rows->transfer(c,player,destinations.select(selector,server,rows)));
        } else transfer(c,player,destinations.select(selector,server,List.of()));
    }
    private boolean statusAllowed(Player player) {
        return app.routes.available(player,"serverstatus") || app.routes.available(player,"servers")
                || app.routes.available(player,"network");
    }
    private void selectorMenu(Routes.Call c,Player player) {
        app.menus.load(c,"servers",servers(),live->{
            boolean showStatus=statusAllowed(player);
            app.menus.cards(c,"servers",destinations.options(server,live),ServerGroups.Option::selector,()->{
                if (showStatus && !statusAllowed(player)) throw new IllegalArgumentException("denied");
            },option->{
                String name=option.selector();
                var label=Placeholder.unparsed("name",name);
                var host=option.destination();
                if (host==null) return new Menus.Card("server-card.unavailable","unavailable",label,null);
                boolean group=name.startsWith("#");
                boolean details=showStatus && !group;
                var values=details?TagResolver.resolver(label,
                        Placeholder.unparsed("online",String.valueOf(host.online())),
                        Placeholder.unparsed("capacity",String.valueOf(host.capacity())),
                        Placeholder.unparsed("tps",String.format(Locale.ROOT,"%.1f",host.tps()))):label;
                return new Menus.Card("server-card."+(group?"group":details?"status":"direct"),
                        group?"pool":"server",values,back->app.menus.load(c,"servers",servers(),fresh->
                                transfer(c,player,destinations.selectLive(name,server,fresh))));
            },null);
        });
    }
    private void transfer(Routes.Call c,Player player,String destination) {
        c.intent(player,()->{
            if (app.staff!=null && app.staff.frozen(player.getUniqueId())) throw new IllegalArgumentException("denied");
            var frame=new Envelope.Message(UUID.randomUUID(),System.currentTimeMillis(),server,
                    "transfer",player.getUniqueId()+" "+destination);
            player.sendPluginMessage(app,CHANNEL,channel.sign(frame).getBytes(StandardCharsets.UTF_8));
            c.say("transfer-requested",destination);
        });
    }
    CompletableFuture<Void> initialize() {return presence.reset();}
    void start() {Bukkit.getScheduler().runTaskTimer(app,this::heartbeat,1L,interval*20L);}
    @Override public CompletableFuture<List<Server>> servers() {return presence.servers();}
    int count() {return total;}
    void chat(String kind,net.kyori.adventure.text.Component sender,String text) {
        if (redis==null) return;
        String frame=Texts.chatFrame(sender,text);
        if (frame.getBytes(StandardCharsets.UTF_8).length>2960) frame=Texts.plain(sender)+" › "+text;
        if (frame.getBytes(StandardCharsets.UTF_8).length>2960) {
            app.getLogger().warning("Message exceeds the signed chat payload limit");
            return;
        }
        redis.send(kind,frame);
    }
    private void receive(Envelope.Message msg) {
        if (!app.ready) return;
        switch(msg.type()) {
            case "operation","operation-result" -> {if (remote!=null) remote.receive(msg);}
            case "policy" -> {
                if (app.permissions!=null)
                    RedisBus.receivePolicy(msg.body(),app.permissions::refreshAccounts,app.permissions::refreshAll);
            }
            case "sanction" -> {if(app.discipline!=null) app.discipline.refresh(UUID.fromString(msg.body()));}
            case "staffjoin","staffquit","staffswitch" -> {
                if (app.staff!=null) app.staff.remote(msg.type(),app.cfg.fragment("network-source",msg.source(),Texts.presence(msg.body())));
            }
            case "ticket" -> Reports.alert(app,msg.source()+" • "+msg.body());
            case "broadcast","staffchat","adminchat","managementchat","builderchat","global" -> {
                String node=switch(msg.type()) {
                    case "staffchat" -> "rivecore.staff.chat";
                    case "global","broadcast" -> "";
                    default -> "rivecore.staff."+msg.type();
                };
                String key=msg.type().endsWith("chat")?"channel-"+msg.type():msg.type();
                var body=msg.type().equals("broadcast")?Texts.component(msg.body()):Texts.chatBody(msg.body(),
                        (sender,text)->app.cfg.fragment("chat-body",sender,text));
                var message=app.cfg.text(key,app.cfg.fragment("network-source",msg.source(),body));
                for(var p:Bukkit.getOnlinePlayers()) if(app.routes.allowed(p,node)) p.sendMessage(message);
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
        if (!app.ready || !publishing.isDone()) return;
        var connected=new HashSet<UUID>();
        for (var player:Bukkit.getOnlinePlayers()) connected.add(player.getUniqueId());
        publishing=presence.heartbeat(Bukkit.getMaxPlayers(),Bukkit.getTPS()[0],connected).thenAccept(rows->{
            total=rows.stream().mapToInt(Server::online).sum();
            var ids=new HashSet<String>();
            rows.forEach(row->ids.add(row.id()));
            app.profiles.observations().servers(ids);
        }).exceptionally(failure->{
            app.getLogger().warning("Network heartbeat unavailable");
            return null;
        });
    }
    CompletableFuture<Void> stop() {
        if (redis!=null) redis.close();
        return publishing.thenCompose(ignored->presence.reset());
    }
}
