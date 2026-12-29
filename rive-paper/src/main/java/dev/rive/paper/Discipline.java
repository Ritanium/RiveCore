package dev.rive.paper;

import dev.rive.api.PunishmentService;
import dev.rive.api.PunishmentService.Case;
import dev.rive.storage.Moderation;
import dev.rive.common.*;
import io.papermc.paper.event.player.AsyncChatEvent;
import java.util.*;
import java.util.concurrent.*;
import org.bukkit.Bukkit;
import org.bukkit.event.*;
import org.bukkit.event.player.*;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.configuration.file.YamlConfiguration;
import static dev.rive.common.Inputs.*;

final class Discipline implements Listener {
    private final RiveCore app;
    private final Moderation store;
    private final YamlConfiguration config;
    private final Map<UUID,List<Case>> cases = new ConcurrentHashMap<>();
    private final Set<String> blocked;
    private final String secret;
    private final long retention;
    private final Map<UUID,UUID> loads = new HashMap<>();
    Discipline(RiveCore app) {
        this.app=app;
        store=new Moderation(app.db,app.access);
        config=app.cfg.load("punishments");
        blocked=Set.copyOf(config.getStringList("blocked-while-muted"));
        secret=config.getBoolean("address-association") ? System.getenv("RIVE_ADDRESS_KEY") : "";
        if (secret==null || config.getBoolean("address-association") && secret.length()<32)
            throw new IllegalStateException("RIVE_ADDRESS_KEY");
        retention=TimeUnit.DAYS.toMillis(config.getInt("retention-days"));
        if (retention<86400000L) throw new IllegalArgumentException("retention");
        Bukkit.getPluginManager().registerEvents(this,app);
        Bukkit.getServicesManager().register(PunishmentService.class,store,app,ServicePriority.Normal);
        for (String label:List.of("ban","tempban","mute","tempmute","blacklist","ipban","kick","warn","shadowmute",
                "unban","unmute","unblacklist","restrict","unrestrict","punish","history","punishments","staffhistory",
                "punishmentinfo","evidence","alts")) {
            if (secret.isEmpty() && (label.equals("ipban") || label.equals("alts"))) continue;
            String kind=label.replaceFirst("^temp","");
            String permission=switch (kind) {
                case "punishments","staffhistory","punishmentinfo" -> "history";
                default -> kind;
            };
            String args=switch(label) {
                case "punishmentinfo" -> "<id>";
                case "evidence" -> "<id> [https-url]";
                case "history","punishments","staffhistory","alts","punish" -> "<player>";
                case "tempban","tempmute","restrict" -> "<player> <duration> [-s] <reason>";
                default -> "<player> [-s] <reason>";
            };
            app.routes.add("moderation",label,"punishment."+permission,args,this::command,
                    c -> c.args.length<2 ? c.names() : List.of("10m","2h","7d","-s","#spam","#abuse"));
        }
        app.db.subscribe(event -> {
            if (event.action().startsWith("punish.") && !event.action().equals("punish.evidence"))
                app.main(() -> refresh(UUID.fromString(event.subject())));
        });
    }
    String detail(Case item) { return item.kind()+" • "+item.reason()+" • "+item.id(); }
    @EventHandler(priority=EventPriority.HIGHEST)
    public void login(AsyncPlayerPreLoginEvent e) {
        if (!app.ready || e.getLoginResult()!=AsyncPlayerPreLoginEvent.Result.ALLOWED) return;
        try {
            var id=e.getUniqueId();
            String key=secret.isEmpty() ? "" : Identifier.sign(secret,e.getAddress().getAddress());
            var found=store.active(id,key).get(6,TimeUnit.SECONDS);
            for (var item:found) if (item.disconnect()) {
                e.disallow(AsyncPlayerPreLoginEvent.Result.KICK_BANNED,app.cfg.text("disconnect",detail(item)));
                return;
            }
            if (!key.isEmpty()) store.remember(id,key,System.currentTimeMillis()-retention).get(6,TimeUnit.SECONDS);
        } catch (Exception ex) {
            if (ex instanceof InterruptedException) Thread.currentThread().interrupt();
            e.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER,app.cfg.text("unavailable",""));
            app.getLogger().warning("Moderation login unavailable: "+ex.getClass().getName());
        }
    }
    @EventHandler public void join(PlayerJoinEvent e) { refresh(e.getPlayer().getUniqueId()); }
    @EventHandler public void leave(PlayerQuitEvent e) {
        cases.remove(e.getPlayer().getUniqueId());
        loads.remove(e.getPlayer().getUniqueId());
    }
    void refresh(UUID id) {
        var p=Bukkit.getPlayer(id);
        if (p==null) return;
        var token=UUID.randomUUID();
        loads.put(id,token);
        cases.remove(id);
        store.active(id,"").whenComplete((list,error) -> app.main(() -> {
            if (!loads.remove(id,token) || !p.isOnline()) return;
            if (error!=null) { p.kick(app.cfg.text("unavailable","")); return; }
            cases.put(id,list);
            for (var item:list) if (item.disconnect()) { p.kick(app.cfg.text("disconnect",detail(item))); break; }
        }));
    }
    @EventHandler(priority=EventPriority.LOW,ignoreCancelled=true)
    public void chat(AsyncChatEvent e) {
        var p=e.getPlayer();
        var list=cases.get(p.getUniqueId());
        if (list==null) { e.setCancelled(true); return; }
        for (var item:list) if (item.mute() && item.active(System.currentTimeMillis(),app.db.server())) {
            if (item.kind().equals("shadowmute")) e.viewers().removeIf(viewer -> viewer!=p);
            else { e.setCancelled(true); p.sendMessage(app.cfg.text("muted",detail(item))); }
            return;
        }
    }
    @EventHandler(priority=EventPriority.LOW,ignoreCancelled=true)
    public void restrict(PlayerCommandPreprocessEvent e) {
        String name=e.getMessage().substring(1).stripLeading().split("\\s+",2)[0].toLowerCase(Locale.ROOT);
        String key=name.substring(name.lastIndexOf(':')+1);
        var list=cases.get(e.getPlayer().getUniqueId());
        if (list==null || list.stream().anyMatch(item -> item.active(System.currentTimeMillis(),app.db.server())
                && (item.kind().equals("restrict") || item.mute() && blocked.contains(key)))) {
            e.setCancelled(true);
            e.getPlayer().sendMessage(app.cfg.text("denied",""));
        }
    }
    private void command(Routes.Call c) {
        String label=c.label();
        if (label.equals("punishmentinfo") || label.equals("evidence")) {
            var id=UUID.fromString(c.arg(0));
            if (label.equals("punishmentinfo")) c.sensitive(id,store.details(id),item -> c.line(item.orElseThrow()));
            else if (c.args.length>1) c.await(store.evidence(c.actor(),id,c.arg(1)),c::line);
            else c.sensitive(id,store.evidence(id),c::line);
            return;
        }
        c.await(app.profiles.resolve(c.arg(0)),id -> {
            switch (label) {
                case "history","staffhistory","punishments" -> c.sensitive(id,store.history(id,label.equals("staffhistory")),rows -> {
                    if (label.equals("punishments") && c.sender instanceof org.bukkit.entity.Player p)
                        app.menus.select(p,"history",rows.stream().map(this::detail).toList(),s ->
                                p.performCommand("punishmentinfo "+s.substring(s.length()-36)));
                    else c.line(rows);
                });
                case "alts" -> c.sensitive(id,store.associations(id),c::line);
                case "unban","unmute","unblacklist","unrestrict" ->
                    c.await(store.revoke(c.actor(),id,label.substring(2),c.tail(1)),c::line);
                case "punish" -> {
                    var p=c.player();
                    var menu=app.menus;
                    var options=List.of("ban","mute","kick","warn","blacklist","shadowmute").stream()
                            .filter(k -> c.can("rivecore.punishment."+k)).toList();
                    menu.select(p,"punish",options,kind -> menu.input(p,"reason",why ->
                            menu.confirm(p,kind+" "+id+" "+why,() -> p.performCommand(kind+" "+id+" "+text(why)))));
                }
                default -> {
                    boolean timed=label.startsWith("temp") || label.equals("restrict");
                    long expiry=timed ? until(c.arg(1),System.currentTimeMillis()) : Long.MAX_VALUE;
                    int start=timed?2:1;
                    boolean silent=c.arg(start).equals("-s");
                    if (silent) c.require("rivecore.punishment.silent");
                    String reason=c.tail(silent?start+1:start);
                    if (reason.startsWith("#")) reason=config.getString("templates."+name(reason.substring(1)),reason);
                    var actor=c.actor();
                    c.await(store.issue(actor,id,label.replaceFirst("^temp",""),expiry,actor.console()?"*":app.db.server(),
                            silent,reason),item -> {
                        c.line(item.id());
                        var p=Bukkit.getPlayer(id);
                        if (p!=null && item.kind().equals("kick")) p.kick(app.cfg.text("disconnect",detail(item)));
                        else if (p!=null) p.sendMessage(app.cfg.text("case",detail(item)));
                        if (!silent && config.getBoolean("announcements"))
                            Bukkit.getOnlinePlayers().forEach(viewer -> {
                                if (p==null || viewer.canSee(p)) viewer.sendMessage(app.cfg.text("case",id+" "+detail(item)));
                            });
                    });
                }
            }
        });
    }
}
