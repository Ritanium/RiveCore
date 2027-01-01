package dev.rive.paper;

import dev.rive.common.Policy.Rank;
import dev.rive.storage.Database;
import dev.rive.storage.Access;
import java.util.*;
import java.util.concurrent.*;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.*;
import net.kyori.adventure.text.*;
import net.kyori.adventure.text.format.*;
import net.kyori.adventure.text.minimessage.MiniMessage;

final class Identity implements Listener, dev.rive.api.ChatService, dev.rive.api.TagService {
    record View(String name,Rank rank,Component prefix,Component suffix,Component display,Component tag,
                TextColor chatColor,boolean bypass,String channel,String effect,DisplayLayout.Options options) {
        Component named() {
            return Component.empty().append(prefix).append(display).hoverEvent(Component.text(rank.displayName()));
        }
    }

    Component name(Player player) {return name(player.getUniqueId(),player.getName());}
    Component name(UUID id,String fallback) {
        var view=get(id);
        return view==null?Component.text(fallback):view.named();
    }
    Component name(UUID id) {return name(id,id.toString());}
    Component list(Collection<? extends Player> online) {
        return online.isEmpty()?app.cfg.fragment("empty",""):Texts.list(online.stream().map(this::name).toList());
    }
    static Component formatted(Rank rank,String name) {
        return rank==null?Component.text(name):Component.empty().append(Texts.prefix(rank.prefix())).append(Component.text(name,Texts.nameColor(rank.prefix(),rank.color())));
    }
    record Named(UUID id,String username,Rank rank) {
        Component display(Identity identity) {
            View view=identity.get(id);
            return view!=null?view.named():formatted(rank,username);
        }
    }
    // Resolve already-authorized records in one bounded batch. No name substitution inside player text.
    CompletableFuture<Map<UUID,Named>> resolve(Collection<UUID> ids) {
        var keys=ids.stream().distinct().toList();
        if (keys.isEmpty()) return CompletableFuture.completedFuture(Map.of());
        return app.db.read(tx->{
            Map<UUID,String> names=new HashMap<>();
            for (int start=0;start<keys.size();start+=Access.ACCOUNT_BATCH_SIZE) {
                var part=keys.subList(start,Math.min(keys.size(),start+Access.ACCOUNT_BATCH_SIZE));
                String placeholders=String.join(",",Collections.nCopies(part.size(),"?"));
                for (var row:tx.rows("SELECT id,username FROM players WHERE id IN ("+placeholders+")",
                        r->Map.entry(UUID.fromString(r.getString(1)),r.getString(2)),part.toArray()))
                    names.put(row.getKey(),row.getValue());
            }
            return names;
        }).thenCompose(names->{
            CompletionStage<Map<UUID,dev.rive.api.RankService.Definition>> ranks=app.permissions==null
                    ?CompletableFuture.completedFuture(Map.of())
                    :app.permissions.rankService().presentations(names.keySet(),app.profiles.serverContext());
            return ranks.thenApply(rows->{
                Map<UUID,Named> result=new HashMap<>();
                names.forEach((id,name)->{
                    var rank=rows.get(id);
                    result.put(id,new Named(id,name,rank==null?null:new Rank(rank.id(),rank.weight(),
                            rank.prefix(),rank.suffix(),rank.color(),rank.metadata())));
                });
                return result;
            });
        });
    }
    CompletableFuture<Named> resolve(UUID id,String fallback) {
        var view=get(id);
        if (view!=null) return CompletableFuture.completedFuture(new Named(id,fallback,view.rank()));
        return resolve(List.of(id)).thenApply(rows->rows.getOrDefault(id,new Named(id,fallback,null)));
    }
    private final Map<UUID,View> views=new ConcurrentHashMap<>();
    private final Map<UUID,Map<String,String>> prefs=new HashMap<>();
    private final PreferenceQueue preferences=new PreferenceQueue();
    private final Disguises disguises;
    private final Map<UUID,String> channels=new HashMap<>();
    private final RiveCore app;
    private final TagCatalog tags;
    private final Cosmetics cosmetics;
    Identity(RiveCore app) {
        this.app=app;
        tags=new TagCatalog(app.cfg.enabled("tags")?app.cfg.load("tags").getConfigurationSection("tags"):null);
        disguises=app.cfg.enabled("disguise")?new Disguises(app,app.cfg.load("disguise")):null;
        cosmetics=app.cfg.enabled("tags")?Cosmetics.create(app,app.cfg.load("cosmetics")):null;
        Bukkit.getPluginManager().registerEvents(this,app);
        var routes=app.routes;
        for (var tag:tags.all()) routes.secondary(tag.permission(),"Select or preview "+tag.id());
        for (var name:List.of("tag","tags")) routes.add("tags",name,"command."+name,"[tag|off|preview <tag>]",
                this::tagCommand,c->{
                    if (c.args.length>1 && (c.args.length!=2 || !c.args[0].equals("preview"))) return List.of();
                    var ids=new ArrayList<>(tags.available(c::can).stream().map(TagCatalog.Tag::id).toList());
                    if (c.args.length<=1) ids.addAll(List.of("off","preview"));
                    return ids;
                });
        if (cosmetics!=null && !cosmetics.options().isEmpty())
            routes.add("tags","cosmetics","command.cosmetics","[effect|off]",c->{
                var choices=cosmetics.choices(c.player());
                if (c.args.length==0) app.menus.select(c,"cosmetics",choices,v->c.player().performCommand("rivecore:cosmetics "+v));
                else {
                    if (c.args.length!=1 || !choices.contains(c.arg(0))) throw new IllegalArgumentException("denied");
                    save(c,"effect",c.arg(0));
                }
            },c->c.sender instanceof Player p?cosmetics.choices(p):List.of());
        for(String cmd:List.of("chatcolor","namecolor")) routes.add("chat",cmd,"<#rrggbb|off>",c->{
            String color=c.arg(0);
            if (!color.equals("off") && !color.matches("#[0-9a-fA-F]{6}")) throw new IllegalArgumentException("invalid");
            save(c,cmd,color);
        });
        routes.add("profiles","settings","command.settings","[sidebar|tablist|nametags|below-name] [on|off]",c->{
            if (c.args.length>2) throw new IllegalArgumentException("usage");
            var id=c.player().getUniqueId();
            String key=c.opt(0,"sidebar");
            var change=DisplayLayout.Options.change(key,c.opt(1,"toggle"));
            save(c,key,tx->{
                String previous=DisplayLayout.Options.DEFAULT;
                if (change==DisplayLayout.Options.Change.TOGGLE)
                    previous=tx.first("SELECT setting_value FROM player_settings WHERE player=? AND setting=?",
                            row->row.getString(1),id,key).orElse(previous);
                return change.apply(previous);
            });
        },c->c.args.length<=1?DisplayLayout.Options.KEYS:List.of("on","off"));
    }
    private void tagCommand(Routes.Call c) {
        Player p=c.player();
        if (c.args.length==0) {
            var groups=tags.groups(c::can);
            if (groups.size()==1) {showTags(c,groups.values().iterator().next());return;}
            var buttons=new ArrayList<Menus.Button>();
            groups.forEach((category,items)->buttons.add(new Menus.Button(
                    category.isEmpty()?app.menus.label("tags-other"):category,Material.CHEST,()->showTags(c,items))));
            showChoices(c,buttons);
            return;
        }
        boolean preview=c.arg(0).equals("preview");
        if (c.args.length!=(preview?2:1)) throw new IllegalArgumentException("usage");
        String key=c.arg(preview?1:0);
        if (!preview && key.equals("off")) {save(c,"tag","off");return;}
        var tag=tags.get(key,c::can);
        if (tag==null) throw new IllegalArgumentException("denied");
        if (preview) p.sendMessage(preview(p,tag)); else save(c,"tag",tag.id());
    }
    private Component preview(Player player,TagCatalog.Tag tag) {
        return MiniMessage.miniMessage().deserialize(app.menus.label("tag-preview"),
                Placeholder.component("name",name(player)),Placeholder.component("tag",tag.display()));
    }
    private void showTags(Routes.Call c,List<TagCatalog.Tag> choices) {
        Player p=c.player();
        if (!app.routes.available(p,c.label())) throw new IllegalArgumentException("denied");
        var buttons=new ArrayList<Menus.Button>();
        for (var tag:choices) if (c.can(tag.permission())) {
            var title=Component.text(tag.id()+"  ").append(preview(p,tag));
            buttons.add(new Menus.Button(title,Material.NAME_TAG,()->p.performCommand("rivecore:"+c.label()+" "+tag.id())));
        }
        showChoices(c,buttons);
    }
    private void showChoices(Routes.Call c,List<Menus.Button> buttons) {
        Player p=c.player();
        buttons.add(new Menus.Button(app.menus.label("tags-off"),Material.GRAY_DYE,()->p.performCommand("rivecore:"+c.label()+" off")));
        app.menus.show(c,"tags",buttons);
    }
    private void save(Routes.Call c,String key,String value) {
        save(c,key,tx->value);
    }
    private void save(Routes.Call c,String key,Database.Work<String> resolve) {
        var p=c.player();
        var id=p.getUniqueId();
        var write=preferences.save(id,()->app.db.write(tx->{
            String value=resolve.run(tx);
            tx.update("DELETE FROM player_settings WHERE player=? AND setting=?",id,key);
            tx.update("INSERT INTO player_settings VALUES (?,?,?)",id,key,value);
            return Map.of(key,value);
        }).thenAccept(values->publish(p,id,values)));
        c.await(write,ok->c.say("preference",switch(key) {
            case "namecolor" -> "name color";
            case "chatcolor" -> "chat color";
            case "below-name" -> "below-name display";
            case "tablist" -> "player list";
            default -> key;
        },preferenceText(key,prefs.getOrDefault(id,Map.of()).getOrDefault(key,""))));
    }
    private String preferenceText(String key,String value) {
        if (DisplayLayout.Options.KEYS.contains(key)) return Boolean.parseBoolean(value)?"on":"off";
        return value;
    }
    // Schedule the cache update before releasing the next operation, even across a fast reconnect.
    private void publish(Player p,UUID id,Map<String,String> values) {
        app.main(()->{
            if (!p.isOnline() || Bukkit.getPlayer(id)!=p) return;
            prefs.computeIfAbsent(id,k->new HashMap<>()).putAll(values);
            refresh(p);
        });
    }
    CompletableFuture<Void> stop() {
        if (disguises!=null) disguises.close();
        return preferences.stop();
    }
    void channel(Player p,String name) {channels.put(p.getUniqueId(),name);refresh(p);}
    View get(UUID id) {return views.get(id);}
    private Optional<View> visible(UUID id) {
        if (app.staff!=null && app.staff.vanished(id)) return Optional.empty();
        return Optional.ofNullable(views.get(id));
    }
    @Override public Optional<Appearance> appearance(UUID id) {
        return visible(id).map(v->new Appearance(v.name(),v.channel(),v.chatColor()==null?"":v.chatColor().asHexString()));
    }
    @Override public Optional<String> tag(UUID id) {
        return visible(id).map(v->net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                .serialize(v.tag())).filter(value->!value.isBlank());
    }
    void refresh(Player p) {
        var id=p.getUniqueId();
        var values=prefs.getOrDefault(id,Map.of());
        Rank rank=app.permissions==null?new Rank("default",0,"","","white"):app.permissions.presentation(id);
        String nick=p.getName();
        if (disguises!=null) {
            var presentation=disguises.presentation(p,rank);
            rank=presentation.rank();
            nick=presentation.name();
        }
        var tag=tags.get(values.getOrDefault("tag","off"),permission->app.routes.allowed(p,permission));
        var mm=MiniMessage.miniMessage();
        String color=app.routes.available(p,"namecolor")?values.getOrDefault("namecolor","off"):"off";
        var component=Component.text(nick,color.equals("off")?Texts.nameColor(rank.prefix(),rank.color()):Texts.color(color));
        String effect=values.getOrDefault("effect","off");
        View view=new View(nick,rank,Texts.prefix(rank.prefix()),mm.deserialize(Texts.markup(rank.suffix())),component,
                tag==null?Component.empty():tag.display(),
                app.routes.available(p,"chatcolor")?Texts.color(values.getOrDefault("chatcolor","off")):null,
                app.routes.allowed(p,"rivecore.bypass.chatfilter"),channels.getOrDefault(id,"server"),
                cosmetics!=null && cosmetics.allowed(p,effect)?effect:"off",
                DisplayLayout.Options.read(values));
        var previous=views.put(id,view);
        if (app.displays!=null && !view.equals(previous)) app.displays.changed(p,view);
        if (app.cfg.enabled("disguise")) p.displayName(component);
    }
    @EventHandler public void join(PlayerJoinEvent e) {
        var p=e.getPlayer();
        UUID id=p.getUniqueId();
        if (disguises!=null) disguises.joined(p);
        refresh(p);
        var logger=app.getLogger();
        preferences.load(id,()->app.db.read(tx->{
            var values=new HashMap<String,String>();
            for (var row:tx.rows("SELECT setting,setting_value FROM player_settings WHERE player=?",
                    r->Map.entry(r.getString(1),r.getString(2)),id)) values.put(row.getKey(),row.getValue());
            return values;
        }).thenAccept(values->publish(p,id,values))).exceptionally(error->{
            logger.warning("Could not load player preferences for "+id);
            return null;
        });
    }
    @EventHandler(priority=EventPriority.MONITOR) public void quit(PlayerQuitEvent e) {
        UUID id=e.getPlayer().getUniqueId();
        views.remove(id);prefs.remove(id);channels.remove(id);
        if (disguises!=null) disguises.leave(id);
    }
}
