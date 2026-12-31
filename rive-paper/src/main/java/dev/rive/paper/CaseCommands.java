package dev.rive.paper;

import dev.rive.api.PunishmentService.Case;
import dev.rive.common.Inputs;
import dev.rive.storage.Moderation;
import java.util.*;
import org.bukkit.Material;
import org.bukkit.entity.Player;

final class CaseCommands {
    private final RiveCore app;
    private final Moderation store;
    private final Menus menus;

    CaseCommands(RiveCore app, Moderation store) {
        this.app = app;
        this.store = store;
        menus = app.menus;
        app.routes.add("moderation","punishmentinfo","punishment.history","<id>",this::info,c -> List.of());
        app.routes.add("moderation","evidence","punishment.evidence","<id> [https-url]",this::evidence,c -> List.of());
        app.routes.add("moderation","editpunishment","punishment.edit","<id> [<keep|duration> <reason>]",
                c -> change(c,true),c -> c.args.length==2 ? List.of("keep","30m","1d","7d","permanent") : List.of());
        app.routes.add("moderation","revokepunishment","punishment.revoke","<id> [reason]",
                c -> change(c,false),c -> List.of());
        app.routes.add("moderation","punishmentstats","punishment.stats","[staff]",c -> {
            if (c.args.length>1) throw new IllegalArgumentException("usage");
            if (c.args.length==0) statistics(c,null);
            else c.await(app.profiles.resolve(c.arg(0)),id -> statistics(c,id));
        },Routes.Call::names);
    }

    private static UUID caseId(Routes.Call c) {
        return UUID.fromString(Inputs.accountId(c.arg(0)));
    }

    private void statistics(Routes.Call c, UUID issuer) {
        c.sensitive(issuer,store.statistics(issuer),rows -> {
            if (rows.isEmpty()) { c.say("empty",""); return; }
            for (var row:rows) c.show(c.details(Details.title(row.kind())+" statistics")
                    .add("Total",row.total()).add("Active",row.active()).add("Revoked",row.revoked()));
        });
    }

    static void describe(Routes.Call c,List<Case> rows) {
        if (rows.isEmpty()) {c.say("empty","");return;}
        var ids=new HashSet<String>();
        for (var row:rows) Collections.addAll(ids,row.player().toString(),row.issuer(),row.revokedBy());
        c.resolveNames(ids,name->{
            for (var item:rows) {
                var block=c.details("Punishment details").add("Case ID",item.id()).add("Type",Details.title(item.kind()))
                        .add("Player",name.apply(item.player().toString())).add("Issued by",name.apply(item.issuer()))
                        .add("Reason",item.reason()).add("Scope",Details.scope(item.scope()))
                        .add("Issued",Details.time(item.created())).add("Expires",Details.time(item.expires()))
                        .add("Silent",item.silent()?"Yes":"No");
                if (item.revokedAt()>0) block.add("Revoked",Details.time(item.revokedAt()))
                        .add("Revoked by",name.apply(item.revokedBy())).add("Revocation reason",item.revocation());
                c.show(block);
            }
        });
    }

    private void info(Routes.Call c) {
        if (c.args.length!=1) throw new IllegalArgumentException("usage");
        var id = caseId(c);
        c.sensitiveMenu("case-info",id,store.details(id),result -> {
            Case item = result.orElseThrow();
            describe(c,List.of(item));
            if (!(c.sender instanceof Player player)) return;
            var buttons = new ArrayList<Menus.Button>();
            addAction(buttons,player,id,"evidence","case-evidence",Material.BOOK);
            if (item.revokedAt()==0 && item.scope().equals(app.db.server())) {
                addAction(buttons,player,id,"editpunishment","case-edit",Material.WRITABLE_BOOK);
                addAction(buttons,player,id,"revokepunishment","case-revoke",Material.RED_DYE);
            }
            if (!buttons.isEmpty()) menus.show(c,"case-info",buttons);
        });
    }

    private void addAction(List<Menus.Button> buttons,Player player,UUID id,String label,String key,Material icon) {
        if (app.routes.available(player,label))
            buttons.add(new Menus.Button(menus.label(key),icon,() -> player.performCommand("rivecore:"+label+" "+id)));
    }

    private void change(Routes.Call c, boolean edit) {
        UUID id = caseId(c);
        if (c.args.length==1) {
            c.player();
            c.require("rivecore.punishment.history");
            c.sensitiveMenu("case-info",id,store.details(id),result -> {
                c.require("rivecore.punishment.history");
                Case item = result.orElseThrow();
                if (item.revokedAt()!=0) throw new IllegalArgumentException("conflict");
                if (!item.scope().equals(app.db.server())) throw new IllegalArgumentException("denied");
                if (!edit) { prompt(c,item,null); return; }
                var choices = new ArrayList<Menus.Button>();
                choices.add(new Menus.Button(menus.label("case-keep"),Material.BOOK,() -> prompt(c,item,"keep")));
                if (item.active(System.currentTimeMillis(),app.db.server())) {
                    for (String duration : menus.config.getStringList("durations"))
                        choices.add(new Menus.Button(duration,Material.CLOCK,() -> prompt(c,item,duration)));
                }
                menus.show(c,"time",choices);
            });
            return;
        }
        String duration = edit ? c.arg(1) : null;
        String reason = c.tail(edit ? 2 : 1);
        c.await(store.details(id),result -> save(c,result.orElseThrow(),duration,reason));
    }

    private void prompt(Routes.Call c,Case item,String duration) {
        menus.input(c,"reason",input -> {
            c.require("rivecore.punishment.history");
            String reason = Inputs.text(input);
            String action = duration==null ? menus.label("case-revoke") : menus.label("case-edit")+" "+duration;
            menus.confirm(c,action+" "+item.id()+" "+reason,() -> {
                c.require("rivecore.punishment.history");
                save(c,item,duration,reason);
            });
        });
    }

    private void save(Routes.Call c,Case item,String duration,String reason) {
        c.require(c.entry.node());
        if (duration==null)
            c.await(store.revokeCase(c.actor(),item,reason),changed -> c.say("case-revoked",changed.id()));
        else c.await(store.edit(c.actor(),item,duration,reason),changed -> c.say("case-edited",changed.id()));
    }

    private void evidence(Routes.Call c) {
        var id = caseId(c);
        if (c.args.length>2) throw new IllegalArgumentException("usage");
        if (c.args.length==2) {
            c.await(store.evidence(c.actor(),id,c.arg(1)),saved -> c.say("evidence-saved",id));
            return;
        }
        c.sensitiveMenu("case-evidence",id,store.reviewEvidence(id),review -> {
            if (!(c.sender instanceof Player)) { c.entries("Evidence links",review.links()); return; }
            var buttons = new ArrayList<Menus.Button>();
            buttons.add(new Menus.Button(menus.label("evidence-add"),Material.WRITABLE_BOOK,() ->
                menus.input(c,"evidence-input",url -> {
                    String link=Inputs.text(url);
                    menus.confirm(c,id+" "+link,() ->
                            c.await(store.confirmEvidence(c.actor(),review,link),saved -> c.say("evidence-saved",id)));
                })));
            for (var link : review.links()) buttons.add(new Menus.Button(link,Material.PAPER,() -> c.field("Evidence",link)));
            menus.show(c,"case-evidence",buttons);
        });
    }
}
