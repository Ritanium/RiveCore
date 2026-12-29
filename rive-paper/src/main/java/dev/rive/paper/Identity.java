package dev.rive.paper;

import dev.rive.common.Policy.Rank;
import java.util.*;
import java.util.concurrent.*;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.*;
import net.kyori.adventure.text.*;
import net.kyori.adventure.text.format.*;
import net.kyori.adventure.text.minimessage.MiniMessage;

final class Identity implements Listener, dev.rive.api.ChatService, dev.rive.api.TagService {
    record View(String name,Rank rank,Component prefix,Component suffix,Component display,Component tag,
                TextColor chatColor,boolean bypass,String channel,String effect,boolean sidebar) {}
    private final Map<UUID,View> views=new ConcurrentHashMap<>();
    private final Map<UUID,Map<String,String>> prefs=new HashMap<>();
    private final Disguises disguises;
    private final Map<UUID,String> channels=new HashMap<>();
    private final RiveCore app;
    private final YamlConfiguration tags;
    final YamlConfiguration cosmetics;
    Identity(RiveCore app) {
        this.app=app;
        tags=app.cfg.load("tags");
        disguises=app.cfg.enabled("disguise")?new Disguises(app,app.cfg.load("disguise")):null;
        cosmetics=app.cfg.load("cosmetics");
        Bukkit.getPluginManager().registerEvents(this,app);
        var routes=app.routes;
        for (var name:List.of("tag","tags")) routes.add("tags",name,"[tag|off]",c->{
            var keys=new TreeSet<>(Objects.requireNonNull(tags.getConfigurationSection("tags")).getKeys(false));
            keys.removeIf(k->!c.can("rivecore.tag."+k));
            keys.add("off");
            choose(c,"tag","tags",keys);
        });
        if (cosmetics.getBoolean("enabled")) routes.add("tags","cosmetics","[effect|off]",c->{
            var effects=new ArrayList<>(cosmetics.getStringList("effects"));
            effects.removeIf(k->!c.can("rivecore.cosmetic."+k.toLowerCase(Locale.ROOT)));
            effects.add("off");
            choose(c,"effect","cosmetics",effects);
        });
        for(String cmd:List.of("chatcolor","namecolor")) routes.add("chat",cmd,"<#rrggbb|off>",c->{
            String color=c.arg(0);
            if (!color.equals("off") && !color.matches("#[0-9a-fA-F]{6}")) throw new IllegalArgumentException("invalid");
            save(c,cmd,color);
        });
        routes.add("profiles","settings","",c->{
            var view=get(c.player().getUniqueId());
            save(c,"sidebar",String.valueOf(view==null || !view.sidebar));
        });
    }
    private void choose(Routes.Call c,String field,String menu,Collection<String> choices) {
        Player p=c.player();
        if(c.args.length==0) app.menus.select(p,menu,choices,v->p.performCommand("rivecore:"+c.label()+" "+v));
        else {
            if (!choices.contains(c.arg(0))) throw new IllegalArgumentException("denied");
            save(c,field,c.arg(0));
        }
    }
    private void save(Routes.Call c,String key,String value) {
        var p=c.player();
        var id=p.getUniqueId();
        c.await(app.db.write(tx->{
            tx.update("DELETE FROM player_settings WHERE player=? AND setting=?",id,key);
            return tx.update("INSERT INTO player_settings VALUES (?,?,?)",id,key,value);
        }),ok->{prefs.computeIfAbsent(id,k->new HashMap<>()).put(key,value);refresh(p);c.done();});
    }
    void close() {if (disguises!=null) disguises.close();}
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
    private TextColor color(String key) {
        return key.startsWith("#")?TextColor.fromHexString(key):NamedTextColor.NAMES.value(key);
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
        String tag=values.getOrDefault("tag","off");
        var mm=MiniMessage.miniMessage();
        String color=app.routes.allowed(p,"rivecore.command.namecolor")?values.getOrDefault("namecolor",rank.color()):rank.color();
        var component=Component.text(nick,color(color));
        String effect=values.getOrDefault("effect","off");
        View view=new View(nick,rank,mm.deserialize(rank.prefix()),mm.deserialize(rank.suffix()),component,
                app.cfg.enabled("tags") && app.routes.allowed(p,"rivecore.tag."+tag)?mm.deserialize(tags.getString("tags."+tag,"")):Component.empty(),
                app.routes.allowed(p,"rivecore.command.chatcolor")?color(values.getOrDefault("chatcolor","off")):null,
                app.routes.allowed(p,"rivecore.bypass.chatfilter"),channels.getOrDefault(id,"server"),
                app.cfg.enabled("tags") && app.routes.allowed(p,"rivecore.cosmetic."+effect.toLowerCase(Locale.ROOT))?effect:"off",
                Boolean.parseBoolean(values.getOrDefault("sidebar","true")));
        views.put(id,view);
        if (app.cfg.enabled("disguise")) p.displayName(component);
    }
    @EventHandler public void join(PlayerJoinEvent e) {
        var p=e.getPlayer();
        UUID id=p.getUniqueId();
        if (disguises!=null) disguises.joined(p);
        refresh(p);
        app.db.read(tx->tx.rows("SELECT setting,setting_value FROM player_settings WHERE player=?",
                r->Map.entry(r.getString(1),r.getString(2)),id)).thenAccept(rows->app.main(()->{
            if (!p.isOnline()) return;
            var values=prefs.computeIfAbsent(id,k->new HashMap<>());
            rows.forEach(pair->values.putIfAbsent(pair.getKey(),pair.getValue()));
            refresh(p);
        }));
    }
    @EventHandler(priority=EventPriority.MONITOR) public void quit(PlayerQuitEvent e) {
        UUID id=e.getPlayer().getUniqueId();
        views.remove(id);prefs.remove(id);channels.remove(id);
        if (disguises!=null) disguises.leave(id);
    }
}
