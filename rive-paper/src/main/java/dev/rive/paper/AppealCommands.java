package dev.rive.paper;

import dev.rive.common.Inputs;
import dev.rive.storage.Appeals;
import dev.rive.storage.Appeals.Review;
import java.util.*;
import org.bukkit.Material;
import org.bukkit.entity.Player;

final class AppealCommands {
    private final RiveCore app;
    private final Appeals appeals;

    AppealCommands(RiveCore app) {
        this.app = app;
        appeals = new Appeals(app.db,app.access);
        app.routes.add("moderation","appeal","","<case-id> [message]",this::appeal,c -> List.of());
        app.routes.add("moderation","appeals","punishment.appeal.review","[page]",this::pending,c -> List.of());
        app.routes.add("moderation","reviewappeal","punishment.appeal.review","<case-id> [approve|deny <response>]",
                this::review,c -> c.args.length==2 ? List.of("approve","deny") : List.of());
    }

    private void appeal(Routes.Call c) {
        UUID id = UUID.fromString(Inputs.accountId(c.arg(0)));
        if (c.args.length>1) {
            c.await(appeals.submit(c.actor(),id,c.tail(1)),value -> c.say("appeal-submitted",value));
        } else {
            c.sensitive(id,appeals.status(c.actor(),id),status ->
                    c.say(key(status.state()),status.resolution()));
        }
    }

    private static String key(Appeals.State state) {
        return "appeal-"+state.name().toLowerCase(Locale.ROOT);
    }

    private void pending(Routes.Call c) {
        if (c.args.length>1) throw new IllegalArgumentException("usage");
        int page = Utilities.number(c.opt(0,"1"),1,10000);
        c.sensitiveMenu("appeals",null,appeals.pending(c.actor(),page),rows -> {
            if (rows.isEmpty()) { c.say("empty",""); return; }
            if (c.sender instanceof Player player && app.routes.available(player,"reviewappeal")) {
                var buttons = rows.stream().map(row -> new Menus.Button(
                        row.item().kind()+" · "+row.item().id(),Material.BOOK,
                        () -> player.performCommand("rivecore:reviewappeal "+row.item().id()))).toList();
                app.menus.show(c,"appeals",buttons);
            } else rows.forEach(row -> c.show(c.details("Pending appeal").add("Case ID",row.item().id())
                    .add("Type",Details.title(row.item().kind())).add("Player UUID",row.item().player())));
        });
    }

    private void review(Routes.Call c) {
        UUID id = UUID.fromString(Inputs.accountId(c.arg(0)));
        if (c.args.length==1) {
            c.sensitiveMenu("appeal-review",id,appeals.find(c.actor(),id),row -> {
                CaseCommands.describe(c,List.of(row.item()));
                c.say("appeal-message",row.message());
                if (c.sender instanceof Player) {
                    var menus = app.menus;
                    menus.show(c,"appeal-review",List.of(
                            new Menus.Button(menus.label("appeal-approve"),Material.LIME_DYE,() -> prompt(c,row,true)),
                            new Menus.Button(menus.label("appeal-deny"),Material.RED_DYE,() -> prompt(c,row,false))));
                }
            });
            return;
        }
        boolean approve = switch (c.arg(1)) {
            case "approve" -> true;
            case "deny" -> false;
            default -> throw new IllegalArgumentException("usage");
        };
        String response = c.tail(2);
        c.await(appeals.find(c.actor(),id),row -> decide(c,row,approve,response));
    }

    private void prompt(Routes.Call c,Review row,boolean approve) {
        var menus = app.menus;
        String action = menus.label(approve ? "appeal-approve" : "appeal-deny");
        menus.input(c,"appeal-response",response ->
            menus.confirm(c,action+" "+row.item().id()+" "+Inputs.text(response),
                    () -> decide(c,row,approve,response)));
    }

    private void decide(Routes.Call c,Review row,boolean approve,String response) {
        c.require(c.entry.node());
        c.await(appeals.decide(c.actor(),row,approve,response),state -> c.say("appeal-reviewed",row.item().id()));
    }
}
