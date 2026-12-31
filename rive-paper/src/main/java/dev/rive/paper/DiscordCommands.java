package dev.rive.paper;

import dev.rive.storage.DiscordAccounts;
import java.util.*;
import net.kyori.adventure.text.event.ClickEvent;

final class DiscordCommands {
    DiscordCommands(RiveCore app) {
        if (!app.cfg.enabled("permissions")) throw new IllegalStateException("discord");
        var service=new DiscordAccounts(app.db,System.getenv("RIVE_DISCORD_GUILD"));
        app.routes.add("core","discord","command.discord","<link ID|unlink|confirm>",call->{
            var p=call.player();
            var actor=call.actor();
            switch (call.arg(0)) {
                case "link" -> call.await(service.begin(actor,call.arg(1)),code->
                        p.sendMessage(app.cfg.text("discord-link","").clickEvent(ClickEvent.copyToClipboard(code))));
                case "unlink" -> call.await(service.unlink(actor),removed->call.say("discord-unlinked",""));
                case "confirm" -> app.menus.load(call,"confirm",service.pending(p.getUniqueId()),pending->{
                    if (pending.isEmpty()) {call.say("discord-missing","");return;}
                    var request=pending.getFirst();
                    String review=request.command()+" "+request.arguments();
                    call.say("discord-review",review);
                    app.menus.confirm(call,review,()->call.await(service.accept(actor,request),accepted->{
                        if (request.expires()<=System.currentTimeMillis()) throw new IllegalArgumentException("conflict");
                        app.routes.confirmedDiscord(p,request.command(),request.arguments());
                    }));
                });
                default -> throw new IllegalArgumentException("usage");
            }
        },call->List.of("link","unlink","confirm"));
    }
}
