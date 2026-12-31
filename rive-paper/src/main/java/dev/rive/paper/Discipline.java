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
    private final Map<String,Escalation> escalations;
    private final String secret;
    private final long retention;
    private final Map<UUID,UUID> loads = new HashMap<>();
    Discipline(RiveCore app) {
        this.app=app;
        store=new Moderation(app.db,app.access);
        config=app.cfg.load("punishments");
        escalations=EscalationRules.load(config);
        for (var rule:escalations.values()) app.routes.secondary(rule.permission(),"Apply /punish #"+rule.key());
        blocked=Set.copyOf(config.getStringList("blocked-while-muted"));
        secret=config.getBoolean("address-association") ? System.getenv("RIVE_ADDRESS_KEY") : "";
        if (secret==null || config.getBoolean("address-association") && secret.length()<32)
            throw new IllegalStateException("RIVE_ADDRESS_KEY");
        retention=TimeUnit.DAYS.toMillis(config.getInt("retention-days"));
        if (retention<86400000L) throw new IllegalArgumentException("retention");
        Bukkit.getPluginManager().registerEvents(this,app);
        Bukkit.getServicesManager().register(PunishmentService.class,store,app,ServicePriority.Normal);
        new CaseCommands(app,store);
        new AppealCommands(app);
        for (String label:List.of("ban","tempban","mute","tempmute","blacklist","ipban","kick","warn","shadowmute",
                "unban","unmute","unblacklist","restrict","unrestrict","punish","history","punishments","staffhistory",
                "alts")) {
            if (secret.isEmpty() && (label.equals("ipban") || label.equals("alts"))) continue;
            String kind=label.replaceFirst("^temp","");
            String permission=switch (kind) {
                case "punishments","staffhistory" -> "history";
                default -> kind;
            };
            String args=switch(label) {
                case "history","punishments","staffhistory","alts" -> "<player>";
                case "punish" -> "<player> [#template [-s]]";
                case "unban","unmute","unblacklist","unrestrict" -> "<player> <reason>";
                case "tempban","tempmute","restrict" -> "<player> <duration> [-s] <reason>";
                default -> "<player> [-s] <reason>";
            };
            app.routes.add("moderation",label,"punishment."+permission,args,this::command,
                    this::suggest);
        }
        app.db.subscribe(event -> {
            if (event.action().startsWith("punish.") && !event.action().equals("punish.evidence"))
                app.main(() -> refresh(UUID.fromString(event.subject())));
        });
    }
    private net.kyori.adventure.text.Component detail(Case item) {
        return app.cfg.fragment("case-detail",Details.title(item.kind()),item.reason())
                .appendNewline().append(app.cfg.fragment("details-field","Case ID",item.id()))
                .appendNewline().append(app.cfg.fragment("details-field","Expires",Details.time(item.expires())));
    }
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
    boolean shadowed(UUID id) {
        var list=cases.get(id);
        if (list==null) return true;
        long now=System.currentTimeMillis();
        return list.stream().anyMatch(item->item.kind().equals("shadowmute") && item.active(now,app.db.server()));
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
        if (list!=null && name.equals("rivecore:appeal") && app.routes.available(e.getPlayer(),"appeal")) return;
        if (list==null || list.stream().anyMatch(item -> item.active(System.currentTimeMillis(),app.db.server())
                && (item.kind().equals("restrict") || item.mute() && blocked.contains(key)))) {
            e.setCancelled(true);
            e.getPlayer().sendMessage(app.cfg.text("denied",""));
        }
    }
    private Collection<String> suggest(Routes.Call c) {
        if (c.args.length<2) return c.names();
        if (c.label().startsWith("un")) return List.of();
        if (c.label().equals("punish")) {
            if (c.args.length==2) return escalations.values().stream().filter(rule->c.can(rule.permission()))
                    .map(rule->"#"+rule.key()).toList();
            return c.args.length==3 && c.can("rivecore.punishment.silent") ? List.of("-s") : List.of();
        }
        if (c.args.length==2 && Set.of("restrict","tempban","tempmute").contains(c.label()))
            return List.of("10m","2h","7d");
        int reason=Set.of("restrict","tempban","tempmute").contains(c.label())?2:1;
        if (c.args.length>reason+1 && !(c.args.length==reason+2 && c.args[reason].equals("-s"))) return List.of();
        var templates=config.getConfigurationSection("templates");
        var options=new ArrayList<String>();
        if (c.args.length==reason+1 && c.can("rivecore.punishment.silent")) options.add("-s");
        if (templates!=null) for (String key:templates.getKeys(false)) options.add("#"+key);
        return options;
    }

    private void punish(Routes.Call c,UUID id) {
        if (c.args.length>1) {
            if (!c.arg(1).startsWith("#") || c.args.length>3 || c.args.length==3 && !c.arg(2).equals("-s"))
                throw new IllegalArgumentException("usage");
            var rule=escalations.get(name(c.arg(1).substring(1)));
            if (rule==null) throw new IllegalArgumentException("invalid");
            applyRule(c,id,rule,c.args.length==3,null);
            return;
        }
        var p=c.player();
        var menu=app.menus;
        var options=new ArrayList<String>();
        for (String kind:List.of("ban","mute","kick","warn","blacklist","shadowmute"))
            if (app.routes.available(p,kind) && c.can("rivecore.punishment."+kind)) options.add(kind);
        for (var rule:escalations.values()) if (c.can(rule.permission())) options.add("#"+rule.key());
        menu.select(c,"punish",options,option -> {
            if (option.startsWith("#")) {
                var rule=escalations.get(option.substring(1));
                c.require(rule.permission());
                c.sensitiveMenu("punish",id,store.preview(c.actor(),id,rule,false),step -> {
                    c.require(rule.permission());
                    String summary=option+" "+id+" "+step.kind()+" "+step.duration()+" "+rule.reason();
                    menu.confirm(c,summary,() -> applyRule(c,id,rule,false,step));
                });
                return;
            }
            requireOption(c,option);
            menu.input(c,"reason",input->{
                requireOption(c,option);
                String reason=text(input);
                menu.confirm(c,option+" "+id+" "+reason,()->{
                    requireOption(c,option);
                    issue(c,id,option,Long.MAX_VALUE,false,reason);
                });
            });
        });
    }

    private void requireOption(Routes.Call c,String kind) {
        if (!app.routes.available(c.player(),kind)) throw new IllegalArgumentException("denied");
        c.require("rivecore.punishment."+kind);
    }

    private void applyRule(Routes.Call c,UUID id,Escalation rule,boolean silent,Escalation.Step expected) {
        c.require(c.entry.node());
        c.require(rule.permission());
        if (silent) c.require("rivecore.punishment.silent");
        c.await(store.escalate(c.actor(),id,rule,silent,expected),item -> {
            c.about("case-applied",id,c.arg(0),detail(item));
            announce(item);
        });
    }

    private void announce(Case item) {
        var p=Bukkit.getPlayer(item.player());
        if (p!=null && item.kind().equals("kick")) p.kick(app.cfg.text("disconnect",detail(item)));
        else if (p!=null) p.sendMessage(app.cfg.text("case",detail(item)));
        if (!item.silent() && config.getBoolean("announcements"))
            Bukkit.getOnlinePlayers().forEach(viewer -> {
                if (p==null || viewer.canSee(p)) viewer.sendMessage(app.cfg.text("case-announced",app.identity.name(item.player()),detail(item)));
            });
    }

    private void issue(Routes.Call c,UUID id,String kind,long expiry,boolean silent,String reason) {
        var actor=c.actor();
        c.await(store.issue(actor,id,kind,expiry,actor.console()?"*":app.db.server(),silent,reason),item->{
            c.about("case-applied",id,c.arg(0),detail(item));
            announce(item);
        });
    }

    private void command(Routes.Call c) {
        String label=c.label();
        if (label.equals("punish") && c.args.length==1 && c.sender instanceof org.bukkit.entity.Player) {
            app.menus.load(c,"punish",app.profiles.resolve(c.arg(0)),id->punish(c,id));
            return;
        }
        if (label.equals("punishments") && c.sender instanceof org.bukkit.entity.Player p) {
            var actor=c.actor();
            var history=app.profiles.resolve(c.arg(0)).thenCompose(id->
                    app.audit.read(actor,id,label,store.history(id,false)));
            app.menus.load(c,"history",history,rows->app.menus.show(c,"history",rows.stream()
                    .map(item->new Menus.Button(Details.title(item.kind())+" • "+item.reason()+" • "+item.id(),org.bukkit.Material.BOOK,
                            ()->p.performCommand("rivecore:punishmentinfo "+item.id()))).toList()));
            return;
        }
        c.await(app.profiles.resolve(c.arg(0)),id -> {
            switch (label) {
                case "history","staffhistory","punishments" -> c.sensitive(id,store.history(id,label.equals("staffhistory")),rows->CaseCommands.describe(c,rows));
                case "alts" -> c.sensitive(id,store.associations(id),rows->c.resolveNames(rows,name->{
                    if (rows.isEmpty()) c.say("empty","");
                    else for (var key:rows) c.show(c.details("Linked account").add("Player",name.apply(key)).add("UUID",key));
                }));
                case "unban","unmute","unblacklist","unrestrict" ->
                    c.await(store.revoke(c.actor(),id,label.substring(2),c.tail(1)),changed->c.about("case-removed",id,c.arg(0),label.substring(2)));
                case "punish" -> punish(c,id);
                default -> {
                    boolean timed=label.startsWith("temp") || label.equals("restrict");
                    long expiry=timed ? until(c.arg(1),System.currentTimeMillis()) : Long.MAX_VALUE;
                    int start=timed?2:1;
                    boolean silent=c.arg(start).equals("-s");
                    if (silent) c.require("rivecore.punishment.silent");
                    String reason=c.tail(silent?start+1:start);
                    if (reason.startsWith("#")) reason=config.getString("templates."+name(reason.substring(1)),reason);
                    issue(c,id,label.replaceFirst("^temp",""),expiry,silent,reason);
                }
            }
        });
    }
}
