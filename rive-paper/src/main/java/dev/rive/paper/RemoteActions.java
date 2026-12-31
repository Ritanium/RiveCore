package dev.rive.paper;

import dev.rive.common.Envelope;
import dev.rive.common.Inputs;
import dev.rive.storage.RemoteRequests;
import dev.rive.storage.RemoteRequests.Action;
import dev.rive.storage.RemoteRequests.Request;
import java.time.Clock;
import java.util.*;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;

/** Messages select an audited SQL request. No text is sent to a command dispatcher. */
final class RemoteActions {
    private record Pending(Routes.Call call,Request request) {}
    private final Map<UUID,Pending> pending=new HashMap<>();
    private final RiveCore app;
    private final RedisBus bus;
    private final RemoteRequests store;
    private final Set<String> peers;
    private final Set<Action> actions;

    static RemoteActions configure(RiveCore app,ConfigurationSection cfg,RedisBus bus) {
        if (!cfg.contains("remote")) return null;
        var remote=cfg.getConfigurationSection("remote");
        if (remote==null || !remote.isBoolean("enabled")) throw new IllegalArgumentException("remote");
        if (!remote.getBoolean("enabled")) return null;
        if (bus==null || app.permissions==null) throw new IllegalArgumentException("remote");
        return new RemoteActions(app,bus,remote);
    }
    private static Set<String> names(ConfigurationSection config,String path) {
        var raw=config.getList(path);
        if (raw==null || raw.isEmpty()) throw new IllegalArgumentException(path);
        var values=new TreeSet<String>();
        for (var value:raw) if (!(value instanceof String text) || !values.add(Inputs.name(text)))
            throw new IllegalArgumentException(path);
        return Collections.unmodifiableSet(values);
    }
    private RemoteActions(RiveCore app,RedisBus bus,ConfigurationSection config) {
        this.app=app;
        this.bus=bus;
        store=new RemoteRequests(app.db,Clock.systemUTC(),app.cfg.permissions);
        peers=names(config,"peers");
        if (peers.contains(app.db.server())) throw new IllegalArgumentException("peers");
        var labels=names(config,"actions");
        var allowed=EnumSet.noneOf(Action.class);
        for (var label:labels) {
            var action=Action.parse(label);
            allowed.add(action);
            app.routes.secondary(action.permission(),"Remote "+label+" on an allowed peer");
        }
        actions=Set.copyOf(allowed);
        app.routes.add("network","remote","command.remote","<peer> <action>",this::run,
                call->{
                    if (!(call.sender instanceof org.bukkit.entity.Player)) return List.of();
                    var available=actions.stream().filter(action->permitted(call,action)).map(Action::label).toList();
                    if (available.isEmpty()) return List.of();
                    return call.args.length<=1?peers:call.args.length==2?available:List.of();
                });
    }

    private boolean permitted(Routes.Call c,Action action) {
        return c.player().isOnline() && app.routes.available(c.player(),"remote")
                && app.routes.available(c.player(),action.label()) && c.can(action.permission());
    }
    private void run(Routes.Call c) {
        var player=c.player();
        if (c.args.length!=2) throw new IllegalArgumentException("usage");
        String peer=Inputs.name(c.arg(0));
        var action=Action.parse(c.arg(1));
        if (!peers.contains(peer) || !actions.contains(action) || !permitted(c,action))
            throw new IllegalArgumentException("denied");
        c.await(app.session(player.getUniqueId()),session->c.await(store.issue(c.actor(),session,peer,action),request->{
            if (!permitted(c,action) || request.expires()<=System.currentTimeMillis()) throw new IllegalArgumentException("denied");
            var id=request.id();
            pending.put(id,new Pending(c,request));
            Bukkit.getScheduler().runTaskLater(app,()->answer(peer,id),340);
            bus.send("operation",peer+" "+id);
            c.say("remote-request",id);
        }));
    }
    void receive(Envelope.Message message) {
        if (!peers.contains(message.source()) || !app.routes.enabled("remote")) return;
        String[] parts=message.body().split(" ",-1);
        if (parts.length!=2 || !app.db.server().equals(parts[0])) return;
        UUID id;
        try {id=UUID.fromString(Inputs.accountId(parts[1]));}
        catch (IllegalArgumentException invalid) {return;}
        if (message.type().equals("operation-result")) {
            answer(message.source(),id);
            return;
        }
        var enabled=EnumSet.noneOf(Action.class);
        for (var action:actions) if (app.routes.enabled(action.label())) enabled.add(action);
        store.claim(message.source(),id,enabled).whenComplete((request,error)->{
            if (error==null) app.main(()->perform(request));
            else app.getLogger().fine("Remote request rejected "+id);
        });
    }
    private void perform(Request request) {
        if (!app.ready || request.expires()<=System.currentTimeMillis()) {finish(request,"expired",false);return;}
        String result;
        try {
            result=switch(request.action()) {
                case TPS -> Arrays.stream(Bukkit.getTPS()).mapToObj(tps->String.format(Locale.ROOT,"%.2f",tps))
                        .collect(java.util.stream.Collectors.joining(" / "));
                case MSPT -> String.format(Locale.ROOT,"%.2f",Bukkit.getAverageTickTime());
                case SERVERINFO -> Bukkit.getVersion();
                case CLEARCHAT -> {Chat.clear();yield Integer.toString(Bukkit.getOnlinePlayers().size());}
            };
        } catch (RuntimeException failure) {
            finish(request,"failed",false);
            return;
        }
        finish(request,result,true);
    }
    private void finish(Request request,String result,boolean ok) {
        store.finish(request,result,ok).whenComplete((ignored,error)->{
            if (error==null) bus.send("operation-result",request.origin()+" "+request.id());
            else app.getLogger().warning("Unconfirmed remote request "+request.id());
        });
    }
    private void answer(String peer,UUID id) {
        var entry=pending.get(id);
        if (entry==null || !entry.request.destination().equals(peer)) return;
        pending.remove(id);
        var c=entry.call;
        var action=entry.request.action();
        if (!permitted(c,action)) return;
        c.await(store.result(entry.request),result->{
            if (!permitted(c,action)) return;
            if (result.isEmpty()) c.say("remote-no-result",id);
            else if (action==Action.CLEARCHAT) c.say("remote-chat-cleared",peer,result.get());
            else c.show(c.details("Remote server").add("Server",peer).add(switch(action) {
                case TPS -> "TPS (1, 5, 15 minutes)";
                case MSPT -> "Average tick time (ms)";
                default -> "Server version";
            },result.get()));
        });
    }
}
