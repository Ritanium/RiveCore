package dev.rive.paper;

import dev.rive.common.*;
import dev.rive.common.Policy.*;
import dev.rive.api.*;
import dev.rive.storage.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.Stream;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.*;
import org.bukkit.permissions.Permission;
import org.bukkit.permissions.PermissionAttachment;
import org.bukkit.plugin.ServicePriority;
import static dev.rive.common.Inputs.*;

final class AccessModule implements Listener {
    private final RiveCore app;
    private final Access store;
    private final Map<UUID,Account> cache = new HashMap<>();
    private final Map<UUID,Policy> active = new HashMap<>();
    private final Map<UUID,PermissionAttachment> attachments = new HashMap<>();
    private final Map<UUID,UUID> requests = new HashMap<>();
    private final Set<UUID> verbose = new HashSet<>();
    private final Map<String,Integer> weights = new TreeMap<>();
    private final List<String> defaults;
    private final Map<String,RankTrack> tracks=new TreeMap<>();
    private volatile Graph graph;
    private final java.util.concurrent.atomic.AtomicLong graphLoads=new java.util.concurrent.atomic.AtomicLong();
    private static final List<String> OPERATIONS = List.of("create","delete","rename","list","info","editor","setprefix",
            "setsuffix","setcolor","setweight","inherit","uninherit","setdisplay","sethidden","setstaff","setdonor","setmeta","unsetmeta");
    AccessModule(RiveCore app) {
        this.app = app;
        store = app.access;
        var ranks = app.cfg.load("ranks");
        var section = Objects.requireNonNull(ranks.getConfigurationSection("weights"));
        section.getKeys(false).forEach(k -> weights.put(k,section.getInt(k)));
        defaults = ranks.getStringList("default-nodes");
        var r = app.routes;
        if (ranks.contains("tracks")) {
            var listed=Objects.requireNonNull(ranks.getConfigurationSection("tracks"));
            for (String key:listed.getKeys(false)) {
                var values=listed.getList(key);
                if (values==null || values.stream().anyMatch(v->!(v instanceof String))) throw new IllegalArgumentException("track");
                var track=new RankTrack(key,listed.getStringList(key));
                if (tracks.putIfAbsent(track.id(),track)!=null) throw new IllegalArgumentException("track");
                r.secondary(track.permission(),"Promote or demote on "+track.id());
            }
        }
        for (String label:List.of("promote","demote"))
            r.add("permissions",label,"grant.manage","<player> <track> [reason]",this::move,c->
                    c.args.length<=1?c.names():c.args.length==2?tracks.values().stream()
                            .filter(track->c.can(track.permission())).map(RankTrack::id).toList():List.of());
        r.add("permissions","rank","rank.manage","<action> [name] [value]",this::rank,
                c -> c.args.length<=1 ? OPERATIONS : ranks());
        r.add("permissions","permission","permission.manage","<user|group|search|verbose|tree|editor|import|export|menu> [target] [operation] [node] [value] [duration] [key=value...]",
                this::permission,c -> switch (c.args.length) {
                    case 0,1 -> List.of("user","group","search","tree","verbose","menu");
                    case 2 -> c.args[0].equals("menu") ? List.of("user","group") : c.args[0].equals("group") ? ranks() : c.names();
                    case 3 -> c.args[0].equals("menu") ? (c.args[1].equals("group") ? ranks() : c.names())
                            : List.of("info","check","set","settemp","unset");
                    case 4 -> app.routes.nodes();
                    case 5 -> List.of("true","false");
                    case 6 -> List.of("30m","1d","7d","permanent");
                    default -> List.of("world=","server=");
                });
        for (var label : List.of("ogrant","grant","grants","ungrant","grantinfo"))
            r.add("permissions",label,"grant.manage",switch (label) {
                case "grants" -> "<player>";
                case "grantinfo" -> "<id>";
                case "ungrant" -> "<player> <id> [reason]";
                default -> "<player> <rank> <duration> [scope=server] [delay=duration] <reason>";
            },this::grant,c -> c.args.length==1 ? c.names() : c.args.length==2 ? ranks() : List.of("30m","1d","7d","permanent"));
        Bukkit.getPluginManager().registerEvents(this,app);
        Bukkit.getServicesManager().register(PermissionService.class,store,app,ServicePriority.Normal);
        Bukkit.getScheduler().runTaskTimer(app,() -> {
            long now = System.currentTimeMillis();
            for (var p : Bukkit.getOnlinePlayers()) {
                var policy = active.get(p.getUniqueId());
                if (policy!=null && policy.expires()<=now) apply(p);
            }
        },10,10);
        app.db.subscribe(event -> {
            if (event.action().startsWith("grant.") || event.action().equals("permission.user")) {
                app.main(() -> refresh(UUID.fromString(event.subject())));
            } else if (event.action().startsWith("rank.") || event.action().startsWith("permission.")) refreshAll();
        });
    }
    Set<String> ranks() { return graph==null ? Set.of() : graph.ranks().keySet(); }
    CompletableFuture<Void> init() { return store.seed(weights,defaults).thenAccept(g -> graph=g); }
    void refreshAll() {
        long request=graphLoads.incrementAndGet();
        app.db.read(Access::graph).whenComplete((g,ex) -> app.main(() -> {
            if (request!=graphLoads.get()) return;
            if (ex!=null) { app.failed(ex); close(); return; }
            graph = g;
            refreshPlayers(List.copyOf(Bukkit.getOnlinePlayers()));
        }));
    }
    void refresh(UUID id) {
        var p = Bukkit.getPlayer(id);
        if (p!=null) refreshPlayers(List.of(p));
    }
    void refreshAccounts(Set<UUID> ids) {
        refreshPlayers(ids.stream().map(Bukkit::getPlayer).filter(Objects::nonNull).toList());
    }
    private void refreshPlayers(List<? extends Player> players) {
        Graph snapshot=graph;
        for (int start=0;start<players.size();start+=Access.ACCOUNT_BATCH_SIZE) {
            var batch=players.subList(start,Math.min(start+Access.ACCOUNT_BATCH_SIZE,players.size()));
            var ids=batch.stream().map(Player::getUniqueId).toList();
            var token=UUID.randomUUID();
            ids.forEach(id->requests.put(id,token));
            app.db.read(tx->Access.loadBatch(tx,ids,snapshot)).whenComplete((accounts,error)->{
                // One newer refresh or disconnect must only supersede that player's result.
                for (var player:batch) app.main(()->{
                    var id=player.getUniqueId();
                    if (!player.isOnline() || !requests.remove(id,token)) return;
                    var account=error==null?accounts.get(id):null;
                    if (account==null) {remove(id);player.kick(app.cfg.text("unavailable",""));return;}
                    cache.put(id,account);
                    apply(player);
                });
            });
        }
    }
    Map<String,String> context(Player p) {
        return Map.of("world",p.getWorld().getName().toLowerCase(Locale.ROOT),"server",app.db.server());
    }
    Map<String,Rank> visualRanks() {return graph.ranks();}
    Rank presentation(UUID player) {
        var policy = active.get(player);
        return policy == null ? graph.get("default") : policy.presentation();
    }
    boolean allowed(Player p,String node) {
        var id = p.getUniqueId();
        var policy = active.get(id);
        if (policy==null) return false;
        if (policy.expires()<=System.currentTimeMillis()) policy=cache.get(id).at(context(p),System.currentTimeMillis());
        var result = policy.check(node);
        if (verbose.contains(id)) p.sendMessage(app.cfg.text("line",node+" "+result));
        return result.allowed();
    }
    private void apply(Player p) {
        var id = p.getUniqueId();
        var account = cache.get(id);
        if (account==null) return;
        var policy = account.at(context(p),System.currentTimeMillis());
        boolean joined=active.put(id,policy)==null;
        if (joined && policy.check("rivecore.staff.mode").allowed()) app.integrations.staffJoin(p);
        var desired=policy.expandPermissions(()->Stream.concat(app.routes.nodes().stream(),
                Bukkit.getPluginManager().getPermissions().stream().map(Permission::getName)));
        var attachment=attachments.get(id);
        var prior=attachment==null?Map.<String,Boolean>of():attachment.getPermissions();
        boolean changed=attachment==null || !prior.equals(desired);
        if (changed) {
            // Paper recalculates permissions after every mutation. Preserve insertion order when keys change.
            if (attachment==null || !prior.keySet().equals(desired.keySet())) {
                if (attachment!=null) attachment.remove();
                attachment=p.addAttachment(app);
                attachments.put(id,attachment);
                prior=Map.of();
            }
            for (var entry:desired.entrySet()) {
                if (!entry.getValue().equals(prior.get(entry.getKey())))
                    attachment.setPermission(entry.getKey(),entry.getValue());
            }
            p.updateCommands();
        }
        if (app.staff!=null) app.staff.refresh(p);
        if (app.identity!=null) app.identity.refresh(p);
    }
    @EventHandler(priority=EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent e) { refresh(e.getPlayer().getUniqueId()); }
    @EventHandler public void onWorld(PlayerChangedWorldEvent e) { apply(e.getPlayer()); }
    @EventHandler public void onQuit(PlayerQuitEvent e) { remove(e.getPlayer().getUniqueId()); }
    void close() { List.copyOf(cache.keySet()).forEach(this::remove); requests.clear(); }
    private void remove(UUID id) {
        requests.remove(id);
        cache.remove(id);
        app.integrations.staffLeave(id);
        active.remove(id);
        verbose.remove(id);
        var old = attachments.remove(id);
        if (old!=null) old.remove();
    }
    private void rank(Routes.Call c) {
        String op = c.arg(0);
        if (op.equals("editor")) {
            var m=app.menus;
            var choices=new ArrayList<Menus.Button>();
            choices.add(new Menus.Button(m.label("create"),org.bukkit.Material.ANVIL,
                    () -> m.input(c,"input",v -> {
                        String rank=name(v);
                        m.confirm(c,m.label("create")+" "+rank,()->
                                c.await(store.edit(c.actor(),"create",rank,""),g->c.done()));
                    })));
            for (String id : new TreeSet<>(ranks()))
                choices.add(new Menus.Button(id,org.bukkit.Material.valueOf(m.label("rank")),
                    () -> m.select(c,"ranks",List.of("setprefix","setsuffix","setcolor","setweight","inherit","rename","setdisplay","sethidden",
                            "setstaff","setdonor","setmeta","unsetmeta"),
                        action -> m.input(c,"input",v -> {
                            String value=text(v);
                            m.confirm(c,action+" "+id+" "+value,()->
                                    c.await(store.edit(c.actor(),action,id,value),g->c.done()));
                        }))));
            m.show(c,"ranks",choices);
            return;
        }
        if (op.equals("list")) { c.line(new TreeSet<>(ranks())); return; }
        String name = name(c.arg(1));
        if (op.equals("info")) { c.line(graph.get(name)+" "+graph.parents().get(name)); return; }
        String input = List.of("create","delete").contains(op) ? "" : c.tail(2);
        c.await(store.edit(c.actor(),op,name,input),g -> c.done());
    }
    private void permission(Routes.Call c) {
        switch (c.arg(0)) {
            case "menu" -> new PermissionMenus(app,c).open();
            case "editor" -> app.integrations.editor(c);
            case "import","export" -> app.transfers.run(c);
            case "tree" -> c.line(graph.parents());
            case "search" -> c.sensitive(null,store.search(node(c.arg(1))),c::line);
            case "verbose" -> {
                var id = c.player().getUniqueId();
                if (!verbose.add(id)) verbose.remove(id);
                c.line(verbose.contains(id));
            }
            case "user" -> c.await(app.profiles.resolve(c.arg(1)),id -> edit(c,"user",id.toString()));
            case "group" -> edit(c,"rank",name(c.arg(1)));
            default -> throw new IllegalArgumentException("usage");
        }
    }
    private void edit(Routes.Call c,String kind,String id) {
        String op = c.arg(2);
        if (op.equals("info")) {
            if (kind.equals("rank")) c.line(graph.rules().stream().filter(r -> r.owner().equals(id)).toList());
            else {
                var uid=UUID.fromString(id);
                c.sensitive(uid,store.account(uid),a->c.line(a.direct()+" "+a.grants()));
            }
            return;
        }
        String key = node(c.arg(3));
        if (op.equals("check") && kind.equals("user")) {
            var uid = UUID.fromString(id);
            var p = Bukkit.getPlayer(uid);
            var ctx = new HashMap<>(p==null ? Map.of("server",app.db.server()) : context(p));
            ctx.putAll(contexts(Arrays.copyOfRange(c.args,4,c.args.length)));
            c.sensitive(uid,store.check(uid,key,ctx),c::line);
            return;
        }
        Boolean value = switch (op) {
            case "set","settemp" -> bool(c.arg(4));
            case "unset" -> null;
            default -> throw new IllegalArgumentException("usage");
        };
        long expiry = op.equals("settemp") ? until(c.arg(5),System.currentTimeMillis()) : Long.MAX_VALUE;
        int start = value==null ? 4 : op.equals("settemp") ? 6 : 5;
        c.await(store.set(c.actor(),kind,id,key,value,contexts(Arrays.copyOfRange(c.args,start,c.args.length)),expiry),
                result -> c.say("done",result));
    }
    private void move(Routes.Call c) {
        var track=tracks.get(name(c.arg(1)));
        if (track==null) throw new IllegalArgumentException("track");
        c.require(track.permission());
        String reason=c.args.length>2?text(c.tail(2)):c.label()+" "+track.id();
        c.await(app.profiles.resolve(c.arg(0)),id->{
            c.require(track.permission());
            c.await(store.move(c.actor(),id,track,c.label().equals("promote"),reason),grant->{
                if (grant.isPresent()) c.say("track-rank",grant.get().rank());
                else c.say("track-removed",track.id());
            });
        });
    }
    private void requireGrant(Routes.Call c,String rank) {
        if (!app.routes.available(c.player(),"ogrant") || !ranks().contains(rank))
            throw new IllegalArgumentException("denied");
        c.require("rivecore.grant.assign."+rank);
    }
    private void grantMenu(Routes.Call c,UUID id) {
        if (!app.routes.available(c.player(),"ogrant")) throw new IllegalArgumentException("denied");
        var allowed=ranks().stream().filter(rank->c.can("rivecore.grant.assign."+rank)).sorted().toList();
        if (allowed.isEmpty()) throw new IllegalArgumentException("denied");
        var menu=app.menus;
        menu.select(c,"grant",allowed,rank->{
            requireGrant(c,rank);
            menu.select(c,"time",menu.config.getStringList("durations"),duration->{
                requireGrant(c,rank);
                // Delegation is local. Only the console can issue global or remote grants.
                String scope=app.db.server();
                menu.input(c,"reason",input->{
                    requireGrant(c,rank);
                    String reason=text(input);
                    menu.confirm(c,id+" "+rank+" "+duration+" "+scope+" "+reason,()->{
                        requireGrant(c,rank);
                        long start=System.currentTimeMillis();
                        c.await(store.issue(c.actor(),id,rank,start,until(duration,start),scope,reason),c::line);
                    });
                });
            });
        });
    }
    private void grant(Routes.Call c) {
        if (c.label().equals("grant") && c.args.length==1) {
            c.player();
            app.menus.load(c,"grant",app.profiles.resolve(c.arg(0)),id->grantMenu(c,id));
            return;
        }
        if (c.label().equals("grantinfo")) {
            var grantId=UUID.fromString(c.arg(0));
            c.sensitive(grantId,store.grants(grantId,true),c::line);
            return;
        }
        c.await(app.profiles.resolve(c.arg(0)),id -> {
            switch (c.label()) {
                case "grants" -> c.sensitive(id,store.grants(id,false),rows -> rows.forEach(g -> c.line(g+" "+g.status(System.currentTimeMillis()))));
                case "ungrant" -> c.await(store.revoke(c.actor(),id,UUID.fromString(c.arg(1)),c.args.length>2?c.tail(2):"ungrant"),c::line);
                default -> {
                    String rank = name(c.arg(1));
                    String duration = c.arg(2);
                    String scope = c.actor().console() ? "*" : app.db.server();
                    long start = System.currentTimeMillis();
                    int pos = 3;
                    if (c.arg(pos).startsWith("scope=")) scope = c.arg(pos++).substring(6);
                    if (c.arg(pos).startsWith("delay=")) start = until(c.arg(pos++).substring(6),start);
                    c.await(store.issue(c.actor(),id,rank,start,until(duration,start),scope,c.tail(pos)),c::line);
                }
            }
        });
    }
}
