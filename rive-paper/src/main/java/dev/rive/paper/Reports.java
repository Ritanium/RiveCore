package dev.rive.paper;

import dev.rive.api.ReportService;
import dev.rive.storage.Tickets;
import dev.rive.common.Inputs;
import java.util.*;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.ServicePriority;

final class Reports {
    private final RiveCore app;
    private final Tickets tickets;
    private final YamlConfiguration cfg;
    Reports(RiveCore app) {
        this.app=app;
        cfg=app.cfg.load("reports");
        tickets=new Tickets(app.db,cfg.getInt("cooldown-seconds")*1000L);
        Bukkit.getServicesManager().register(ReportService.class,tickets,app,ServicePriority.Normal);
        var routes=app.routes;
        routes.add("reports","report","<player> [#category] [https-url] <reason>",c->
                c.await(app.profiles.resolve(c.arg(0)),id->submit(c,id.toString(),1)));
        routes.add("reports","request","<message>",c->submit(c,"",0));
        routes.add("reports","tickets","",c->c.await(tickets.history(c.actor()),rows->rows.forEach(c::line)));
        routes.add("reports","reports","[page]",c->c.sensitive(null,tickets.open(90*Utilities.number(c.opt(0,"1"),1,10000)-90),rows->{
            if (c.sender instanceof Player p) {
                var buttons=rows.stream().map(t->new Menus.Button(t.category()+" • "+t.reason(),org.bukkit.Material.PAPER,
                        ()->app.menus.select(p,"reports",List.of("reportinfo","claimreport","closereport")
                                .stream().filter(v->c.can("rivecore.command."+v)).toList(),key->p.performCommand(key+" "+t.id())))).toList();
                app.menus.show(p,"reports",buttons,0);
            } else rows.forEach(c::line);
        }));
        routes.add("reports","reportinfo","<id>",c->{
            var id=UUID.fromString(c.arg(0));
            c.sensitive(id,tickets.report(id),t->c.line(t.orElseThrow()));
        });
        for(String label:List.of("claimreport","closereport")) routes.add("reports",label,"<id> [resolution]",c->
                c.await(tickets.process(c.actor(),UUID.fromString(c.arg(0)),label.equals("closereport"),
                        c.args.length>1?Inputs.text(c.tail(1)):""),c::line));
    }
    private void submit(Routes.Call c,String target,int pos) {
        String category=target.isEmpty()?"help":"general";
        if (c.arg(pos).startsWith("#")) category=Inputs.name(c.arg(pos++).substring(1));
        if (!cfg.isInt("categories."+category)) throw new IllegalArgumentException("invalid");
        String link=c.arg(pos).startsWith("https://")?c.arg(pos++):"";
        c.await(tickets.submit(c.actor(),target,category,c.tail(pos),cfg.getInt("categories."+category),link),id->{
            c.say("done",id);
            for (var p:Bukkit.getOnlinePlayers())
                if (app.routes.available(p,"reports") && (app.staff==null || app.staff.alerts.enabled(p.getUniqueId()))) p.sendMessage(app.cfg.text("ticket",id));
        });
    }
}
