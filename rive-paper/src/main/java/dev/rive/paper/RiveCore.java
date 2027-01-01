package dev.rive.paper;

import dev.rive.api.*;
import dev.rive.storage.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.event.*;
import org.bukkit.event.player.*;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

public final class RiveCore extends JavaPlugin implements Listener {
    Config cfg;
    Database db;
    Profiles profiles;
    Access access;
    AuditTrail audit;
    Discipline discipline;
    EconomyCommands economy;
    KitDeliveries kits;
    UtilityActions utilities;
    Travel travel;
    Staff staff;
    Network network;
    Identity identity;
    Chat chat;
    Integrations integrations;
    MigrationCommands transfers;
    private StaffLogin staffLogin;
    Displays displays;
    private Runnable unregisterHooks;
    final Map<UUID,Set<UUID>> nearby=new ConcurrentHashMap<>();
    AccessModule permissions;
    Routes routes;
    Menus menus;
    volatile boolean ready;
    private volatile boolean stopping;
    private CompletableFuture<Integer> historyCleanup;
    private record Session(long started,CompletableFuture<UUID> token) {}
    private final Map<UUID,Session> sessions = new HashMap<>();
    private final Set<CompletableFuture<?>> closing=ConcurrentHashMap.newKeySet();

    @Override public void onEnable() {
        Bukkit.getPluginManager().registerEvents(this, this);
        try {
            cfg = new Config(this);
            db = new Database(cfg.settings, getLogger());
            var retention=new ProfileRetention(cfg.root.getInt("profile-history.name-retention-days",0),
                    cfg.root.getInt("profile-history.session-retention-days",0));
            profiles = new Profiles(db,cfg.enabled("network"),retention);
            audit = new AuditTrail(db);
            staffLogin = new StaffLogin(this);
            routes = new Routes(this);
            menus = new Menus(this);
            integrations=new Integrations(this);
            transfers = new MigrationCommands(this);
            new CoreCommands(this).register();
            access = new Access(db,cfg.protectedIds);
            if (cfg.enabled("permissions")) permissions = new AccessModule(this);
            if (cfg.enabled("moderation")) discipline = new Discipline(this);
            if (cfg.enabled("economy")) economy = new EconomyCommands(this);
            if (cfg.enabled("essentials")) {
                kits=new KitDeliveries(new KitClaims(db,java.time.Clock.systemUTC()),this::main);
                utilities=new UtilityActions(new CommandUses(db,access,economy==null?null:economy.ledger,
                        java.time.Clock.systemUTC()),this::main,getLogger());
                new Utilities(this);
                new Messages(this);
            }
            if (cfg.enabled("teleportation")) travel=new Travel(this);
            if (cfg.enabled("staff")) staff=new Staff(this);
            var reports=cfg.enabled("reports")?new Reports(this):null;
            if (cfg.enabled("network")) network=new Network(this);
            identity=new Identity(this);
            if (cfg.enabled("chat")) {
                chat=new Chat(this,reports);
                Bukkit.getScheduler().runTaskTimer(this,()->Bukkit.getOnlinePlayers().forEach(chat::updateLocal),20,20);
            }
            if (cfg.enabled("display")) displays=new Displays(this);
            if (Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) {
                var hook=new Placeholders(this);
                if (!hook.register()) throw new IllegalStateException("PlaceholderAPI");
                unregisterHooks=hook::unregister;
            }
            if (integrations.enabled() || cfg.enabled("network") || !cfg.settings.local())
                Bukkit.getScheduler().runTaskTimer(this,new LiveRefresh(this),100,100);
            routes.register();
            db.open().thenCompose(v -> network==null ? CompletableFuture.completedFuture(null) : network.initialize())
                    .thenCompose(v -> new Editor(db).invalidateServerSessions())
                    .thenCompose(v -> permissions==null ? CompletableFuture.completedFuture(null) : permissions.init()).whenComplete((v, err) -> main(() -> {
                if (err != null) { failed(err); return; }
                var services=Bukkit.getServicesManager();
                services.register(ProfileService.class,profiles,this,ServicePriority.Normal);
                services.register(AuditService.class,audit,this,ServicePriority.Normal);
                if (permissions!=null) {
                    services.register(RankService.class,permissions.rankService(),this,ServicePriority.Normal);
                    services.register(GrantService.class,access,this,ServicePriority.Normal);
                }
                if (cfg.enabled("chat")) services.register(ChatService.class,identity,this,ServicePriority.Normal);
                if (cfg.enabled("tags")) services.register(TagService.class,identity,this,ServicePriority.Normal);
                if (permissions!=null || discipline!=null) Bukkit.getScheduler().runTaskTimer(this,()->{
                    if (ready) profiles.observations().poll(permissions!=null,discipline!=null)
                            .exceptionally(ex->{getLogger().warning("Expiry notifications delayed");return null;});
                },20L,20L);
                if (cfg.enabled("profiles") && retention.enabled())
                    Bukkit.getScheduler().runTaskTimer(this,this::cleanHistory,1200L,1200L);
                ready = true;
                if (cfg.enabled("essentials")) routes.suggestions.saved("kits");
                if (travel!=null) routes.suggestions.saved("warp");
                if (network!=null) network.start();
                services.register(RiveAPI.class,profiles,this,ServicePriority.Normal);
                integrations.notify("server.start","");
                getLogger().info("RiveCore ready on " + db.server());
            }));
        } catch (RuntimeException ex) { failed(ex); }
    }
    private void cleanHistory() {
        if (!ready || transfers.busy() || historyCleanup!=null && !historyCleanup.isDone()) return;
        var logger=getLogger();
        historyCleanup=profiles.purgeExpiredHistory().whenComplete((removed,error)->{
            if (error!=null) logger.warning("Profile history cleanup failed, retrying next minute");
            else if (removed>0) logger.info("Expired "+removed+" profile history records");
        });
    }

    void failed(Throwable ex) {
        if (integrations!=null) integrations.notify("admin.error","");
        ready = false;
        while (ex.getCause() != null) ex = ex.getCause();
        getLogger().severe("Startup failed. Logins locked. " + ex.getClass().getName() + " at "
                + Arrays.stream(ex.getStackTrace()).findFirst().orElse(null));
    }
    void main(Runnable task) {
        if (!stopping) Bukkit.getScheduler().runTask(this, task);
    }
    private boolean loginLocked() {
        return !ready || transfers.busy() || permissions!=null && permissions.suspended();
    }
    @EventHandler(priority=EventPriority.HIGHEST)
    public void login(AsyncPlayerPreLoginEvent event) {
        if (loginLocked()) event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER,
                cfg == null ? net.kyori.adventure.text.Component.text("RiveCore") : cfg.text("unavailable", ""));
    }
    @EventHandler public void join(PlayerJoinEvent event) {
        var p = event.getPlayer();
        if (loginLocked() || !staffLogin.admit(p.getUniqueId())) { p.kick(cfg.text("unavailable","")); return; }
        var id = p.getUniqueId();
        if (travel!=null) routes.suggestions.saved(id.toString());
        var session = UUID.randomUUID();
        long started=System.currentTimeMillis();
        var load = profiles.join(id, p.getName(), session, started).thenApply(profile -> session);
        sessions.put(id, new Session(started,load));
        load.whenComplete((v,e) -> {
            if (e != null) main(() -> {
                getLogger().severe("Cannot open session for " + id);
                if (p.isOnline()) p.kick(cfg.text("unavailable",""));
            });
        });
    }
    CompletableFuture<UUID> session(UUID id) {
        var current=sessions.get(id);
        if (current==null) throw new IllegalArgumentException("unavailable");
        return current.token();
    }
    long sessionStart(UUID id) {
        var current=sessions.get(id);
        if (current==null || !current.token().isDone() || current.token().isCompletedExceptionally())
            throw new IllegalArgumentException("unavailable");
        return current.started();
    }
    // Preserve the order of visibility changes and logout, even while login SQL is still completing.
    void visibility(org.bukkit.entity.Player player,boolean hidden) {
        if (network==null || !ready) return;
        var id=player.getUniqueId();
        var name=player.getName();
        sessions.computeIfPresent(id,(key,opened)->new Session(opened.started(),opened.token().thenCompose(session->
                network.presence.visibility(id,session,name,hidden).handle((updated,error)->{
                    if (error!=null || !updated) main(()->{
                        if (player.isOnline() && Bukkit.getPlayer(id)==player) {
                            getLogger().warning("Network presence update failed for "+id);
                            player.kick(cfg.text("unavailable",""));
                        }
                    });
                    return session;
                }))));
    }
    private void leave(UUID id) {
        routes.suggestions.leave(id);
        var open = sessions.remove(id);
        long now = System.currentTimeMillis();
        if (open==null) return;
        var done=open.token().thenCompose(session -> profiles.leave(id,session,now))
                .exceptionally(e -> {getLogger().log(Level.WARNING,"Cannot close session for "+id);return 0;});
        closing.add(done);
        done.whenComplete((ok,error)->closing.remove(done));
    }
    @EventHandler public void quit(PlayerQuitEvent event) { leave(event.getPlayer().getUniqueId()); }
    @Override public void onDisable() {
        stopping = true;
        ready = false;
        var operations=CompletableFuture.allOf(
                network==null?CompletableFuture.completedFuture(null):network.stop(),
                kits==null?CompletableFuture.completedFuture(null):kits.stop(),
                identity==null?CompletableFuture.completedFuture(null):identity.stop(),
                utilities==null?CompletableFuture.completedFuture(null):utilities.stop());
        if (displays!=null) displays.close();
        if (unregisterHooks!=null) unregisterHooks.run();
        if (staffLogin!=null) staffLogin.close();
        if (transfers!=null) transfers.close();
        if (integrations!=null) integrations.close();
        if (staff!=null) staff.close();
        if (permissions!=null) permissions.close();
        Bukkit.getScheduler().cancelTasks(this);
        Bukkit.getServicesManager().unregisterAll(this);
        List.copyOf(sessions.keySet()).forEach(this::leave);
        var drained=CompletableFuture.allOf(operations,CompletableFuture.allOf(closing.toArray(CompletableFuture[]::new)));
        if (db!=null) Thread.ofPlatform().name("rive-shutdown").start(()->{
            try {drained.get(15,TimeUnit.SECONDS);}
            catch (InterruptedException ex) {Thread.currentThread().interrupt();}
            catch (TimeoutException | ExecutionException ex) {getLogger().warning("Pending network, preference or delivery operations at shutdown");}
            finally {db.close();}
        });
    }
}
