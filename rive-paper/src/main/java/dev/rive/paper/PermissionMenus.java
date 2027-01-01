package dev.rive.paper;

import dev.rive.api.RankService.Definition;
import dev.rive.common.Inputs;
import dev.rive.common.Policy.Rule;
import java.time.Instant;
import java.util.*;
import java.util.function.Consumer;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;

/** Read-only policy inspection. Stored entries and effective checks are separate audited reads. */
final class PermissionMenus {
    private final RiveCore app;
    private final Routes.Call call;
    private final Menus menus;

    PermissionMenus(RiveCore app,Routes.Call call) {
        this.app=app;
        this.call=call;
        menus=app.menus;
    }

    void open() {
        call.player();
        if (call.args.length==1) {home();return;}
        if (call.args.length!=3) throw new IllegalArgumentException("usage");
        switch (call.arg(1)) {
            case "group" -> group(Inputs.name(call.arg(2)),this::home);
            case "user" -> menus.load(call,"perms",app.profiles.resolve(call.arg(2)),id->user(id,this::home));
            default -> throw new IllegalArgumentException("usage");
        }
    }

    private void home() {
        menus.show(call,"perms",List.of(
                new Menus.Button(menus.label("permission-users"),Material.PLAYER_HEAD,this::users),
                new Menus.Button(menus.label("permission-groups"),Material.NAME_TAG,this::groups),
                new Menus.Button(menus.label("permission-check"),Material.SPYGLASS,this::chooseCheck)));
    }

    private void users() {
        menus.players(call,"permission-users",this::authorized,p->true,p->user(p.getUniqueId(),this::users),this::home);
    }
    private boolean authorized() {return call.can(call.entry.node());}
    private void chooseCheck() {
        menus.players(call,"permission-users",this::authorized,p->true,
                p->prompt(p.getUniqueId(),this::chooseCheck),this::home);
    }
    private void groups() {
        call.sensitiveMenu("permission-groups",null,app.permissions.rankService().ranks(),rows->
                menus.cards(call,"permission-groups",rows,Definition::id,()->call.require(call.entry.node()),
                        rank->new Menus.Card("permission-card.group","group",TagResolver.resolver(
                                Placeholder.unparsed("group",rank.id()),
                                Placeholder.unparsed("parents",rank.parents().isEmpty()?menus.label("permission-card.none"):
                                        String.join(", ",new TreeSet<>(rank.parents())))),
                                back->group(rank.id(),back)),this::home));
    }
    private void group(String rank,Runnable parent) {
        Runnable guard=()->{
            if (!app.permissions.ranks().contains(rank)) throw new IllegalArgumentException("rank");
        };
        guard.run();
        call.sensitiveMenu("permission-rules",null,app.access.directRules("rank",rank),rows->
                rules(rows,null,guard,parent));
    }
    private Player visible(UUID id) {
        var player=Bukkit.getPlayer(id);
        if (player!=null && !call.visible(player)) throw new IllegalArgumentException("unknown");
        return player;
    }
    private void user(UUID id,Runnable parent) {
        visible(id);
        call.sensitiveMenu("permission-rules",id,app.access.directRules("user",id.toString()),rows->
                rules(rows,id,()->visible(id),parent));
    }
    private void rules(List<Rule> rows,UUID id,Runnable guard,Runnable parent) {
        menus.cards(call,"permission-rules",rows,r->r.pattern()+" "+Inputs.encode(r.context()),guard,rule->{
            String expiry=rule.expiry()==Long.MAX_VALUE?menus.label("permission-card.permanent"):
                    Instant.ofEpochMilli(rule.expiry()).toString();
            String state=rule.allow()?"allow":"deny";
            var values=TagResolver.resolver(
                    Placeholder.unparsed("owner",rule.owner()),
                    Placeholder.unparsed("node",rule.pattern()),
                    Placeholder.unparsed("state",menus.label("permission-card."+state)),
                    Placeholder.unparsed("scope",rule.context().isEmpty()?menus.label("permission-card.all"):Inputs.encode(rule.context())),
                    Placeholder.unparsed("expiry",expiry));
            Consumer<Runnable> action=back->{
                if (id!=null) inspect(id,rule.pattern(),back);
                else menus.players(call,"permission-users",this::authorized,p->true,
                        p->inspect(p.getUniqueId(),rule.pattern(),back),back);
            };
            return new Menus.Card("permission-card.rule",state,values,action);
        },parent);
    }
    private void inspect(UUID id,String pattern,Runnable back) {
        if (pattern.endsWith("*")) prompt(id,back);
        else check(id,pattern,back);
    }
    private void prompt(UUID id,Runnable back) {
        var selected=visible(id);
        menus.input(call,"permission-prompt",answer->{
            if (selected!=visible(id)) throw new IllegalArgumentException("conflict");
            check(id,Inputs.commandNode(answer.strip()),back);
        });
    }
    private Map<String,String> context(Player p) {
        return p==null?Map.of("server",app.db.server()):app.permissions.context(p);
    }
    private void check(UUID id,String node,Runnable back) {
        var player=visible(id);
        var context=context(player);
        call.sensitiveMenu("permission-check",id,app.access.check(id,node,context),result->{
            if (player!=visible(id) || !context.equals(context(player)) || result.validUntil()<=System.currentTimeMillis())
                throw new IllegalArgumentException("conflict");
            String state=result.value().name().toLowerCase(Locale.ROOT);
            String none=menus.label("permission-card.none");
            var values=TagResolver.resolver(
                    Placeholder.unparsed("owner",id.toString()),
                    Placeholder.unparsed("node",node),
                    Placeholder.unparsed("state",menus.label("permission-card."+state)),
                    Placeholder.unparsed("scope",Inputs.encode(context)),
                    Placeholder.unparsed("source",result.source().isEmpty()?none:result.source()),
                    Placeholder.unparsed("pattern",result.pattern().isEmpty()?none:result.pattern()));
            menus.detail(call,"permission-check",new Menus.Card("permission-card.result",state,values,null),back);
        });
    }
}
