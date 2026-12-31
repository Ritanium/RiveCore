package dev.rive.paper;

import dev.rive.api.ReportService;
import dev.rive.api.ReportService.Report;
import org.bukkit.Material;
import dev.rive.storage.Tickets;
import dev.rive.storage.ChatArchive;
import dev.rive.common.Inputs;
import java.util.*;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.ServicePriority;

final class Reports {
    private final RiveCore app;
    private final Tickets tickets;
    private ChatArchive archive;
    private final YamlConfiguration cfg;
    Reports(RiveCore app) {
        this.app=app;
        cfg=app.cfg.load("reports");
        if (!cfg.isInt("cooldown-seconds") || !cfg.isConfigurationSection("categories"))
            throw new IllegalArgumentException("reports");
        var categories=Objects.requireNonNull(cfg.getConfigurationSection("categories"));
        for (var key:categories.getKeys(false)) {
            if (!key.equals(Inputs.name(key)) || !categories.isInt(key) || categories.getInt(key)<0)
                throw new IllegalArgumentException("categories");
        }
        tickets=new Tickets(app.db,cfg.getInt("cooldown-seconds")*1000L,app.cfg.permissions);
        Bukkit.getServicesManager().register(ReportService.class,tickets,app,ServicePriority.Normal);
        app.db.subscribe(event->{
            if (event.action().equals("report.create")) app.main(()->alert(app,event.subject()));
        });
        var routes=app.routes;
        routes.add("reports","report","command.report","<player> [#category] [https-url] <reason>",c->
                c.await(app.profiles.resolve(c.arg(0)),id->submit(c,id.toString(),1)),c->c.args.length<=1?c.names():
                c.args.length==2?categories.getKeys(false).stream().map(key->"#"+key).toList():List.of());
        routes.add("reports","request","<message>",c->submit(c,"",0));
        routes.add("reports","tickets","",c->c.await(tickets.history(c.actor()),rows->{
            if (rows.isEmpty()) c.say("empty","");
            for (var t:rows) {
                var ticket=c.details("Your ticket").add("Ticket ID",t.id()).add("Status",status(t))
                        .add("Category",Details.title(t.category())).add("Reason",t.reason())
                        .add("Submitted",Details.time(t.created()));
                if (t.resolved()>0) ticket.add("Resolution",t.resolution());
                c.show(ticket);
            }
        }));
        routes.add("reports","reports","command.reports","[closed] [page]",this::queue,c->c.args.length<=1?List.of("closed","1"):c.args[0].equals("closed")?List.of("1"):List.of());
        routes.add("reports","reportinfo","<id>",c->{
            var id=id(c);
            c.sensitive(id,tickets.report(id),t->{
                var report=t.orElseThrow();
                describe(c,List.of(report));
                if (archive!=null && app.routes.enabled("chatlog") && report.evidence().startsWith("chat:") && c.can(chatPermission()))
                    c.await(archive.evidence(report),text->{
                        c.require(chatPermission());
                        if (text.isPresent()) c.say("ticket-chat",text.get());
                        else c.say("ticket-chat-expired","");
                    });
            });
        });
        routes.add("reports","claimreport","<id>",c->c.await(tickets.process(c.actor(),id(c),false,""),v->c.ok(id(c))));
        routes.add("reports","closereport","<id> <resolution>",c->
                c.await(tickets.process(c.actor(),id(c),true,Inputs.text(c.tail(1))),v->c.ok(id(c))));
        routes.add("reports","assignreport","command.assignreport","<id> <staff>",c->{
            var ticket=id(c);
            c.await(app.profiles.resolve(c.arg(1)),staff->c.await(tickets.assign(c.actor(),ticket,staff),v->c.say("ok-assignreport",ticket,app.identity.name(staff,c.arg(1)))));
        },c->c.args.length==2?c.names():List.of());
    }
    private String chatPermission() {return app.cfg.permissions.getOrDefault("chatlog","rivecore.command.chatlog");}
    boolean archive(ChatArchive source) {
        archive=source;
        return cfg.isInt("categories.chat") && app.routes.enabled("report");
    }
    void chat(Routes.Call c,ChatArchive.Snapshot message,String reason) {
        if (!app.routes.available(c.player(),"report") || !app.routes.available(c.player(),"chatreport"))
            throw new IllegalArgumentException("denied");
        c.await(tickets.submitChat(c.actor(),message,reason,cfg.getInt("categories.chat")),id->c.say("ticket-created",id));
    }
    private static UUID id(Routes.Call c) {return UUID.fromString(Inputs.accountId(c.arg(0)));}
    private void queue(Routes.Call c) {
        boolean closed=c.opt(0,"").equals("closed");
        int offset=90*(Utilities.number(c.opt(closed?1:0,"1"),1,10000)-1);
        String key=closed?"reports-closed":"reports";
        c.sensitiveMenu(key,null,closed?tickets.closed(offset):tickets.open(offset),rows->{
            if (rows.isEmpty()) {c.say("empty","");return;}
            if (!(c.sender instanceof Player p)) {describe(c,rows);return;}
            var buttons=rows.stream().map(t->new Menus.Button(
                    "P"+t.priority()+" • "+t.server()+" • "+t.category()+" • "+t.reason(),
                    closed?Material.WRITTEN_BOOK:t.assignee().isEmpty()?Material.PAPER:Material.WRITABLE_BOOK,
                    ()->actions(c,p,t))).toList();
            app.menus.show(c,key,buttons);
        });
    }
    private static String status(Report report) {
        return report.resolved()>0?"Resolved":report.assignee().isEmpty()?"Open":"Assigned";
    }
    private void describe(Routes.Call c,List<Report> rows) {
        var ids=new HashSet<String>();
        for (var t:rows) Collections.addAll(ids,t.creator(),t.assignee(),t.target());
        c.resolveNames(ids,name->{
            for (var t:rows) {
                var block=c.details("Report details").add("Report ID",t.id()).add("Status",status(t))
                        .add("Priority",t.priority()).add("Category",Details.title(t.category()))
                        .add("Reported by",name.apply(t.creator())).add("Reported player",name.apply(t.target()))
                        .add("Server",t.server()).add("Submitted",Details.time(t.created())).add("Reason",t.reason())
                        .add("Assigned to",t.assignee().isEmpty()?"Unassigned":name.apply(t.assignee()));
                if (t.evidence().startsWith("https://")) block.add("Evidence",t.evidence());
                if (t.resolved()>0) block.add("Resolved",Details.time(t.resolved())).add("Resolution",t.resolution());
                c.show(block);
            }
        });
    }
    private static boolean involved(Report ticket,String id) {
        return ticket.creator().equals(id) || ticket.target().equals(id);
    }
    private void actions(Routes.Call c,Player p,Report t) {
        if (!app.routes.available(p,"reports")) {c.say("denied","");return;}
        var menu=app.menus;
        var buttons=new ArrayList<Menus.Button>();
        if (app.routes.available(p,"reportinfo")) buttons.add(new Menus.Button(menu.label("reportinfo")+" • "+t.id(),
                Material.BOOK,()->p.performCommand("rivecore:reportinfo "+t.id())));
        String actor=c.actor().id();
        if (t.resolved()==0 && !involved(t,actor)
                && (t.assignee().isEmpty() || actor.equals(t.assignee()))) {
            if (t.assignee().isEmpty() && app.routes.available(p,"claimreport"))
                buttons.add(new Menus.Button(menu.label("claimreport"),Material.NAME_TAG,
                        ()->confirm(c,p,t,"claimreport",null,"")));
            if (app.routes.available(p,"assignreport"))
                buttons.add(new Menus.Button(menu.label("assignreport"),Material.PLAYER_HEAD,()->
                        menu.players(c,"assignreport",()->app.routes.available(p,"assignreport"),other->{
                            var id=other.getUniqueId().toString();
                            return !involved(t,id) && !id.equals(t.assignee()) && app.routes.available(other,"claimreport");
                        },other->confirm(c,p,t,"assignreport",other,Texts.plain(app.identity.name(other))),
                        ()->c.sensitiveMenu("reportinfo",t.id(),tickets.report(t.id()),
                                row->actions(c,p,row.orElseThrow())))));
            if (app.routes.available(p,"closereport"))
                buttons.add(new Menus.Button(menu.label("closereport"),Material.LIME_DYE,
                        ()->menu.input(c,"ticket-response",text->confirm(c,p,t,"closereport",null,Inputs.text(text)))));
        }
        if (buttons.isEmpty()) c.say("empty","");
        else menu.show(c,"reportinfo",buttons);
    }
    private void confirm(Routes.Call c,Player p,Report t,String label,Player staff,String value) {
        if (!app.routes.available(p,label)) {c.say("denied","");return;}
        app.menus.confirm(c,app.menus.label(label)+" • "+t.id()+" "+value,()->{
            if (!app.routes.available(p,label)) throw new IllegalArgumentException("denied");
            if (staff!=null && (Bukkit.getPlayer(staff.getUniqueId())!=staff || !staff.isOnline()
                    || !p.canSee(staff) || !app.routes.available(staff,"claimreport")))
                throw new IllegalArgumentException("unknown");
            c.await(tickets.confirm(c.actor(),t,label,staff==null?null:staff.getUniqueId(),value),v->c.say("ok-"+label,t.id(),staff==null?"":app.identity.name(staff)));
        });
    }
    static void alert(RiveCore app,String ticket) {
        for (var p:Bukkit.getOnlinePlayers())
            if (app.routes.available(p,"reports") && (app.staff==null || app.staff.alerts.enabled(p.getUniqueId())))
                p.sendMessage(app.cfg.text("ticket",ticket).appendSpace().append(app.cfg.action("reports","reports")));
    }
    private void submit(Routes.Call c,String target,int pos) {
        String category=target.isEmpty()?"help":"general";
        if (c.arg(pos).startsWith("#")) category=Inputs.name(c.arg(pos++).substring(1));
        if (!cfg.isInt("categories."+category)) throw new IllegalArgumentException("invalid");
        String link=c.arg(pos).startsWith("https://")?c.arg(pos++):"";
        c.await(tickets.submit(c.actor(),target,category,c.tail(pos),cfg.getInt("categories."+category),link),
                id->c.say("ticket-created",id));
    }
}
