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
    private final Envelope proxyKey;
    private long sequence;
    // Main-thread attachment state only. Never used by the developer API.
    private final Map<UUID,Account> applied = new HashMap<>();
    private final int minutes,maximum;
    private volatile RankCache accounts;
    private AutoCloseable subscription;
    private boolean closed;
    private volatile boolean suspended;
    private volatile boolean graphFailure;
    private long warnedFailures;
    private final Map<UUID,Policy> active = new HashMap<>();
    private final Map<UUID,PermissionAttachment> attachments = new HashMap<>();
    private final PermissionRefreshes requests;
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
        requests=new PermissionRefreshes(app::main);
        store = app.access;
        minutes=app.cfg.root.getInt("rank-cache.offline-expiration-minutes",RankCache.DEFAULT_MINUTES);
        maximum=app.cfg.root.getInt("rank-cache.maximum-offline-accounts",RankCache.DEFAULT_OFFLINE);
        String secret=System.getenv("RIVE_PROXY_PERMISSION_KEY");
        proxyKey=secret==null?null:new Envelope(secret);
        if (proxyKey!=null) {
            Bukkit.getMessenger().registerOutgoingPluginChannel(app,ProxyPermissions.CHANNEL);
            Bukkit.getScheduler().runTaskTimer(app,()->{
                if (app.ready) for (var player:Bukkit.getOnlinePlayers()) {
                    var policy=active.get(player.getUniqueId());
                    if (policy!=null) publish(player,policy);
                }
            },200,200);
        }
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
                this::rankOptions);
        r.add("permissions","permission","permission.manage","<user|group|proxy|search|verbose|tree|editor|import|export|menu> [target] [operation] [node] [value] [duration] [key=value...]",
                this::permission,this::ruleOptions);
        for (var label : List.of("ogrant","grant","grants","ungrant","grantinfo"))
            r.add("permissions",label,"grant.manage",switch (label) {
                case "grants" -> "<player>";
                case "grantinfo" -> "<id>";
                case "ungrant" -> "<player> <id> [reason]";
                default -> "<player> <rank> <duration> [scope=server] [delay=duration] <reason>";
            },this::grant,this::grantOptions);
        Bukkit.getPluginManager().registerEvents(this,app);
        Bukkit.getServicesManager().register(PermissionService.class,store,app,ServicePriority.Normal);
        Bukkit.getScheduler().runTaskTimer(app,() -> {
            long now = System.currentTimeMillis();
            for (var p : Bukkit.getOnlinePlayers()) {
                var policy = active.get(p.getUniqueId());
                if (policy!=null && policy.expires()<=now) apply(p);
            }
        },10,10);
        Bukkit.getScheduler().runTaskTimer(app,()->{
            if (!app.ready) return;
            accounts.cleanUp();
            var stats=accounts.stats();
            long errors=stats.failures()+stats.rejected();
            if (errors!=warnedFailures) {
                app.getLogger().warning("Rank cache read failures: "+stats.failures()+", capacity rejections: "
                        +stats.rejected()+". Check /rivecore diagnostics.");
                warnedFailures=errors;
            }
        },200,1200);
    }
    private Collection<String> rankOptions(Routes.Call c) {
        if (c.args.length<=1) return app.routes.guide.actions(c);
        String op=c.args[0];
        if (c.args.length==2) return !OPERATIONS.contains(op) || Set.of("create","editor","list").contains(op)?List.of():ranks();
        if (c.args.length!=3) return List.of();
        return switch(op) {
            case "inherit" -> ranks().stream().filter(k->!k.equals(c.args[1])).toList();
            case "uninherit" -> graph.parents().getOrDefault(c.args[1],Set.of());
            case "setstaff","sethidden","setdonor" -> Suggestions.BOOL;
            case "setcolor" -> net.kyori.adventure.text.format.NamedTextColor.NAMES.keys();
            case "setmeta","unsetmeta" -> ranks().contains(c.args[1])?graph.get(c.args[1]).metadata().keySet():List.of();
            default -> List.of();
        };
    }
    private Collection<String> grantOptions(Routes.Call c) {
        int n=c.args.length;
        if (c.label().equals("grantinfo")) return List.of();
        if (n<=1) return c.names();
        if (!Set.of("grant","ogrant").contains(c.label())) return List.of();
        if (n==2) return ranks().stream().filter(rank->c.can("rivecore.grant.assign."+rank)).toList();
        if (n==3) return Suggestions.TIMES;
        if (n==4) return List.of("scope="+app.db.server(),"delay=1h");
        return n==5 && c.args[3].startsWith("scope=")?List.of("delay=1h"):List.of();
    }
    private Collection<String> ruleNodes() {
        var nodes=app.routes.nodes();
        nodes.addAll(ProxyPermissions.NODES);
        nodes.add("velocity.command.*");
        return nodes;
    }
    private Collection<String> ruleOptions(Routes.Call c) {
        int n=c.args.length;
        if (n<=1) return app.routes.guide.actions(c);
        var args=c.args;
        String op=args[0];
        if (op.equals("search")) return n==2?ruleNodes():List.of();
        if (op.equals("menu")) {
            if (n==2) return List.of("user","group");
            if (n!=3) return List.of();
            return args[1].equals("group")?ranks():args[1].equals("user")?c.names():List.of();
        }
        if (!op.equals("group") && !op.equals("user")) return Suggestions.formats(c);
        if (n==2) return op.equals("group")?ranks():c.names();
        if (n==3) return op.equals("group")?List.of("info","set","settemp","unset"):List.of("info","check","set","settemp","unset");
        String action=args[2];
        if (!Set.of("check","set","settemp","unset").contains(action)) return List.of();
        if (n==4) return ruleNodes();
        if (n==5 && action.startsWith("set")) return Suggestions.BOOL;
        if (n==6 && action.equals("settemp")) return Suggestions.TIMES;
        var options=new ArrayList<String>();
        if (Arrays.stream(args,0,n-1).noneMatch(a->a.startsWith("server="))) options.add("server="+app.db.server());
        if (Arrays.stream(args,0,n-1).noneMatch(a->a.startsWith("world=")))
            Bukkit.getWorlds().forEach(w->options.add("world="+w.getName()));
        return options;
    }
    boolean proxyEnabled() {return proxyKey!=null;}
    RankService rankService() {return accounts.service();}
    RankCache.Stats cacheStats() {return accounts.stats();}
    Set<String> ranks() { return graph==null ? Set.of() : graph.ranks().keySet(); }
    CompletableFuture<Void> init() {return store.seed(weights,defaults).thenAccept(this::initialize);}
    private synchronized void initialize(Graph initial) {
        if (closed) return;
        graph=initial;
        accounts=new RankCache(app.db,initial,minutes,maximum);
        subscription=LiveChanges.watchPolicy(app.db,this::refreshAccounts,this::refreshAll);
    }
    boolean suspended() {return suspended || graphFailure;}
    synchronized void suspend() {
        graphLoads.incrementAndGet();
        suspended=true;
        accounts.suspend();
    }
    synchronized void refreshAll() {
        if (closed || suspended) return;
        long request=graphLoads.incrementAndGet();
        accounts.invalidateGraph();
        accounts.graph().whenComplete((g,ex) -> app.main(() -> {
            if (request!=graphLoads.get()) return;
            if (ex!=null) {
                if (!graphFailure) app.getLogger().severe("Rank graph unavailable. Locking logins until a fresh snapshot loads.");
                graphFailure=true;
                suspend();
                for (var player:List.copyOf(Bukkit.getOnlinePlayers())) player.kick(app.cfg.text("unavailable",""));
                long retry=graphLoads.get();
                Bukkit.getScheduler().runTaskLater(app,()->{
                    if (app.ready && graphLoads.get()==retry) recover();
                },100);
                return;
            }
            if (graphFailure) app.getLogger().info("Rank graph refresh recovered.");
            graphFailure=false;
            graph = g;
            refreshPlayers(List.copyOf(Bukkit.getOnlinePlayers()));
        }));
    }
    synchronized void recover() {
        graphFailure=true;
        suspended=false;
        accounts.resume();
        refreshAll();
    }
    void refreshAccounts(Set<UUID> ids) {
        if (ids.isEmpty()) return;
        accounts.invalidate(ids);
        app.main(()->refreshPlayers(ids.stream().map(Bukkit::getPlayer).filter(Objects::nonNull).toList()));
    }
    private void refreshPlayers(List<? extends Player> players) {
        if (!app.ready) return;
        long request=graphLoads.get();
        requests.load(players,Player::getUniqueId,accounts::onlineAccounts,(player,account)->{
            if (request!=graphLoads.get() || !player.isOnline()) return;
            var id=player.getUniqueId();
            if (account==null) {remove(id);player.kick(app.cfg.text("unavailable",""));return;}
            if (!accounts.current(account)) return;
            applied.put(id,account);
            apply(player);
        });
    }
    PermissionRefreshes.RefreshStats refreshStats() {return requests.stats();}
    Map<String,String> context(Player p) {
        return Map.of("world",p.getWorld().getName().toLowerCase(Locale.ROOT),"server",app.db.server());
    }
    Map<String,Rank> visualRanks() {return graph.ranks();}
    Rank presentation(UUID player) {
        var policy = active.get(player);
        if (policy==null) return graph.get("default");
        long now=System.currentTimeMillis();
        return policy.expires()>now ? policy.presentation()
                : applied.get(player).ranksAt(app.profiles.serverContext(),now).presentation();
    }
    boolean allowed(Player p,String node) {
        var id = p.getUniqueId();
        var policy = active.get(id);
        if (policy==null || suspended()) return false;
        if (policy.expires()<=System.currentTimeMillis()) policy=applied.get(id).at(context(p),System.currentTimeMillis());
        var result = policy.check(node);
        if (verbose.contains(id)) p.sendMessage(app.cfg.text("details-field",node,Details.title(result.value().name())));
        return result.allowed();
    }
    private void publish(Player player,Policy policy) {
        var message=ProxyPermissions.snapshot(app.db.server(),player.getUniqueId(),policy,++sequence,System.currentTimeMillis());
        player.sendPluginMessage(app,ProxyPermissions.CHANNEL,proxyKey.sign(message).getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
    private void apply(Player p) {
        var id = p.getUniqueId();
        var account = applied.get(id);
        if (account==null) return;
        var policy = account.at(context(p),System.currentTimeMillis());
        boolean joined=active.put(id,policy)==null;
        if (proxyKey!=null) publish(p,policy);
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
        if (joined && app.chat!=null) app.chat.joined(p);
        if (joined && policy.check("rivecore.staff.mode").allowed()) app.integrations.staffJoin(p);
    }
    @EventHandler(priority=EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent e) {
        if (!app.ready || suspended()) return;
        accounts.pin(e.getPlayer().getUniqueId());
        refreshPlayers(List.of(e.getPlayer()));
    }
    @EventHandler public void onWorld(PlayerChangedWorldEvent e) { apply(e.getPlayer()); }
    @EventHandler public void onQuit(PlayerQuitEvent e) { remove(e.getPlayer().getUniqueId()); }
    synchronized void close() {
        closed=true;
        graphLoads.incrementAndGet();
        if (subscription!=null) try {subscription.close();}
        catch (Exception ex) {app.getLogger().warning("Cannot unsubscribe rank cache");}
        List.copyOf(applied.keySet()).forEach(this::remove);
        requests.clear();
        if (accounts!=null) accounts.close();
    }
    private void remove(UUID id) {
        requests.cancel(id);
        applied.remove(id);
        if (accounts!=null) accounts.unpin(id);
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
                                c.await(store.edit(c.actor(),"create",rank,""),g->c.say("rank-create",rank)));
                    })));
            for (String id : new TreeSet<>(ranks()))
                choices.add(new Menus.Button(id,org.bukkit.Material.valueOf(m.label("rank")),
                    () -> m.select(c,"ranks",List.of("setprefix","setsuffix","setcolor","setweight","inherit","rename","setdisplay","sethidden",
                            "setstaff","setdonor","setmeta","unsetmeta"),
                        action -> m.input(c,"input",v -> {
                            String value=text(v);
                            m.confirm(c,action+" "+id+" "+value,()->
                                    c.await(store.edit(c.actor(),action,id,value),g->rankChanged(c,action,id,value)));
                        }))));
            m.show(c,"ranks",choices);
            return;
        }
        if (!OPERATIONS.contains(op)) throw new IllegalArgumentException("usage");
        if (op.equals("list")) { c.say("ranks-available",Texts.highlight(new TreeSet<>(ranks())));return; }
        String name = name(c.arg(1));
        if (op.equals("info")) {
            var rank=graph.get(name);
            var info=c.details("Rank details").add("Rank",rank.displayName()).add("ID",rank.id()).add("Weight",rank.weight())
                    .add("Name color",rank.color()).add("Prefix",rank.prefix().isBlank()?"None":Texts.prefix(rank.prefix()))
                    .add("Suffix",rank.suffix().isBlank()?"None":Texts.prefix(rank.suffix()));
            var parents=new TreeSet<>(graph.parents().getOrDefault(name,Set.of()));
            info.add("Inherits",parents.isEmpty()?"None":String.join(", ",parents));
            new TreeMap<>(rank.metadata()).forEach((key,value)->info.add(Details.title(key),value));
            c.show(info);
            return;
        }
        String input = List.of("create","delete").contains(op) ? "" : c.tail(2);
        c.await(store.edit(c.actor(),op,name,input),g -> rankChanged(c,op,name,input));
    }
    private void rankChanged(Routes.Call c,String action,String id,String value) {
        Object detail=switch(action) {
            case "setprefix","setsuffix" -> net.kyori.adventure.text.minimessage.MiniMessage.miniMessage()
                    .deserialize(Texts.markup(value));
            case "sethidden","setstaff","setdonor" -> value.equals("true")?"yes":"no";
            default -> value;
        };
        c.say("rank-"+action,id,detail);
    }
    private void permission(Routes.Call c) {
        switch (c.arg(0)) {
            case "menu" -> new PermissionMenus(app,c).open();
            case "editor" -> app.integrations.editor(c);
            case "import","export" -> app.transfers.run(c);
            case "proxy" -> {
                if (c.args.length!=1) throw new IllegalArgumentException("usage");
                var info=c.details("Velocity permissions").add("This backend",proxyEnabled()?"Sending permissions":"Disabled")
                        .add("All built-in player commands","velocity.command.*");
                for (String node:ProxyPermissions.NODES) info.add(ProxyPermissions.command(node),node);
                c.show(info);
            }
            case "tree" -> {
                var tree=c.details("Rank inheritance");
                graph.parents().forEach((rank,parents)->tree.add(rank,parents.isEmpty()?"No parents":String.join(", ",new TreeSet<>(parents))));
                c.show(tree);
            }
            case "search" -> c.sensitive(null,store.search(node(c.arg(1))),rows->describeRules(c,rows));
            case "verbose" -> {
                var id = c.player().getUniqueId();
                if (!verbose.add(id)) verbose.remove(id);
                c.say("verbose",app.cfg.fragment(verbose.contains(id)?"enabled":"disabled",""));
            }
            case "user" -> c.await(app.profiles.resolve(c.arg(1)),id -> edit(c,"user",id.toString()));
            case "group" -> edit(c,"rank",name(c.arg(1)));
            default -> throw new IllegalArgumentException("usage");
        }
    }
    private void edit(Routes.Call c,String kind,String id) {
        String op = c.arg(2);
        if (op.equals("info")) {
            if (kind.equals("rank")) describeRules(c,graph.rules().stream().filter(r -> r.owner().equals(id)).toList());
            else {
                var uid=UUID.fromString(id);
                c.sensitive(uid,store.account(uid),a->{
                    if (!a.direct().isEmpty() || a.grants().isEmpty()) describeRules(c,a.direct());
                    if (!a.grants().isEmpty()) describeGrants(c,a.grants());
                });
            }
            return;
        }
        String key = node(c.arg(3));
        if (op.equals("check") && kind.equals("user")) {
            var uid = UUID.fromString(id);
            var p = Bukkit.getPlayer(uid);
            var ctx = new HashMap<>(p==null ? Map.of("server",app.db.server()) : context(p));
            ctx.putAll(contexts(Arrays.copyOfRange(c.args,4,c.args.length)));
            c.sensitive(uid,store.check(uid,key,ctx),result->c.show(c.details("Permission check").add("Permission",key)
                    .add("Decision",Details.title(result.value().name())).add("Context",Details.pairs(ctx))
                    .add("Matched rule",result.pattern()).add("Source",uid.toString().equals(result.source())?"Direct":result.source())));
            return;
        }
        Boolean value = switch (op) {
            case "set","settemp" -> bool(c.arg(4));
            case "unset" -> null;
            default -> throw new IllegalArgumentException("usage");
        };
        long expiry = op.equals("settemp") ? until(c.arg(5),System.currentTimeMillis()) : Long.MAX_VALUE;
        int start = value==null ? 4 : op.equals("settemp") ? 6 : 5;
        var context=contexts(Arrays.copyOfRange(c.args,start,c.args.length));
        c.await(store.set(c.actor(),kind,id,key,value,context,expiry),result->{
            String state=value==null?"remove":value?"allow":"deny";
            String description=result+(context.isEmpty()?"":" ("+Details.pairs(context)+")")
                    +(op.equals("settemp")?" until "+Details.time(expiry):"");
            if (kind.equals("rank")) c.say("permission-"+state,id,description);
            else c.about("permission-"+state,UUID.fromString(id),c.arg(1),description);
        });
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
                        c.await(store.issue(c.actor(),id,rank,start,until(duration,start),scope,reason),grant->c.about("rank-granted",id,c.arg(0),rank+" (grant ID: "+grant+")"));
                    });
                });
            });
        });
    }
    private void describeRules(Routes.Call c,List<Rule> rows) {
        if (rows.isEmpty()) {c.say("empty","");return;}
        c.resolveNames(rows.stream().map(Rule::owner).toList(),name->{
            var order=Comparator.comparing(Rule::owner).thenComparing(Rule::pattern).thenComparing(r->encode(r.context()));
            rows.stream().sorted(order).forEach(rule->c.show(c.details("Permission rule")
                    .add("Holder",name.apply(rule.owner())).add("Permission",rule.pattern())
                    .add("Decision",rule.allow()?"Allow":"Deny").add("Context",Details.pairs(rule.context()))
                    .add("Expires",Details.time(rule.expiry()))));
        });
    }
    private void describeGrants(Routes.Call c,List<Grant> rows) {
        if (rows.isEmpty()) {c.say("empty","");return;}
        var ids=new HashSet<String>();
        for (var row:rows) Collections.addAll(ids,row.player().toString(),row.issuer(),row.revokedBy());
        c.resolveNames(ids,name->{
            long now=System.currentTimeMillis();
            for (var grant:rows) {
                var info=c.details("Rank grant").add("Grant ID",grant.id()).add("Rank",grant.rank())
                        .add("Player",name.apply(grant.player().toString())).add("Granted by",name.apply(grant.issuer()))
                        .add("Reason",grant.reason()).add("Status",Details.title(grant.status(now)))
                        .add("Scope",Details.scope(grant.scope())).add("Starts",Details.time(grant.starts()))
                        .add("Expires",Details.time(grant.ends()));
                if (grant.revokedAt()>0) info.add("Revoked by",name.apply(grant.revokedBy()))
                        .add("Revoked",Details.time(grant.revokedAt()));
                c.show(info);
            }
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
            c.sensitive(grantId,store.grants(grantId,true),rows->describeGrants(c,rows));
            return;
        }
        c.await(app.profiles.resolve(c.arg(0)),id -> {
            switch (c.label()) {
                case "grants" -> c.sensitive(id,store.grants(id,false),rows->describeGrants(c,rows));
                case "ungrant" -> c.await(store.revoke(c.actor(),id,UUID.fromString(c.arg(1)),c.args.length>2?c.tail(2):"ungrant"),v->c.about("rank-revoked",id,c.arg(0),c.arg(1)));
                default -> {
                    String rank = name(c.arg(1));
                    String duration = c.arg(2);
                    String scope = c.actor().console() ? "*" : app.db.server();
                    long start = System.currentTimeMillis();
                    int pos = 3;
                    if (c.arg(pos).startsWith("scope=")) scope = c.arg(pos++).substring(6);
                    if (c.arg(pos).startsWith("delay=")) start = until(c.arg(pos++).substring(6),start);
                    c.await(store.issue(c.actor(),id,rank,start,until(duration,start),scope,c.tail(pos)),grant->c.about("rank-granted",id,c.arg(0),rank+" (grant ID: "+grant+")"));
                }
            }
        });
    }
}
