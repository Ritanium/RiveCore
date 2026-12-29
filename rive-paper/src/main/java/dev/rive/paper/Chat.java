package dev.rive.paper;

import java.util.*;
import java.util.concurrent.*;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.*;
import net.kyori.adventure.text.*;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import io.papermc.paper.event.player.AsyncChatEvent;
import io.papermc.paper.chat.ChatRenderer;
import dev.rive.common.Inputs;

final class Chat implements Listener {
    private final Map<UUID,ChatRules.Window> messages=new ConcurrentHashMap<>();
    private final Map<AsyncChatEvent,Identity.View> rendered=new ConcurrentHashMap<>();
    private final RiveCore app;
    private final ChatRules rules;
    private final Map<String,String> rankFormats;
    private final int radius;
    private final boolean clickable,mentionSounds;
    private final String format,join,quit;
    private final long retention;
    private volatile long cooldown;
    private volatile boolean locked;
    Chat(RiveCore app) {
        this.app=app;
        var cfg=app.cfg.load("chat");
        format=Objects.requireNonNull(cfg.getString("format"));
        join=cfg.getString("join","");quit=cfg.getString("quit","");
        rules=new ChatRules(cfg);
        var formats=new HashMap<String,String>();
        if (cfg.contains("rank-formats")) {
            var section=Objects.requireNonNull(cfg.getConfigurationSection("rank-formats"));
            section.getValues(false).forEach((key,value)->{
                if (!(value instanceof String template) || !template.contains("<message>")) throw new IllegalArgumentException("rank-formats");
                formats.put(Inputs.name(key),template);
            });
        }
        rankFormats=Map.copyOf(formats);
        mentionSounds=cfg.getBoolean("mention-sounds",true);
        clickable=cfg.getBoolean("click-to-message",true) && app.routes.enabled("msg");
        cooldown=cfg.getLong("cooldown-ms");
        radius=cfg.getInt("local-radius");
        retention=TimeUnit.DAYS.toMillis(cfg.getInt("snapshot-days"));
        if (cooldown<0 || radius<1 || radius>2048 || retention<0) throw new IllegalArgumentException("chat");
        new CommandSpy(app,cfg.getStringList("spy-commands"));
        Bukkit.getPluginManager().registerEvents(this,app);
        var r=app.routes;
        r.add("chat","chat","command.chat","[server|global|local]",c->{
            if (c.args.length==0) {
                var player=c.player();
                app.menus.select(player,"chat",List.of("server","global","local"),
                        channel->player.performCommand("rivecore:chat "+channel));
                return;
            }
            String channel=c.arg(0);
            if (!List.of("server","global","local").contains(channel)) throw new IllegalArgumentException("usage");
            app.identity.channel(c.player(),channel);
            c.done();
        },c->List.of("server","global","local"));
        r.add("chat","mutechat","",c->c.intent(null,()->{locked=!locked;c.line(locked);}));
        r.add("chat","slowchat","<duration|off>",c->c.intent(null,()->{
            cooldown=c.arg(0).equals("off")?0:Inputs.until(c.arg(0),0);
            c.line(cooldown);
        }));
        r.add("chat","clearchat","",c->c.intent(null,Chat::clear));
        r.add("chat","chatfilter","",c->c.line(rules.filters()));
        if (retention>0) {
            r.add("chat","chatlog","<player>",c->c.await(app.profiles.resolve(c.arg(0)),id->c.sensitive(id,app.db.read(tx->
                    tx.rows("SELECT message FROM chat_snapshots WHERE player=? ORDER BY recorded DESC LIMIT 30",rs->rs.getString(1),id)),c::line)));
            Bukkit.getScheduler().runTaskTimer(app,()->{
                if (app.ready) app.db.write(tx->tx.update("DELETE FROM chat_snapshots WHERE recorded<?",System.currentTimeMillis()-retention));
            },200,72000);
        }
    }
    static void clear() {
        var lines=Component.text("\n".repeat(100));
        Bukkit.getOnlinePlayers().forEach(p->p.sendMessage(lines));
    }
    private Component render(String template,Identity.View view,Component msg,boolean suggest) {
        var name=view.display().hoverEvent(Component.text(view.rank().displayName()));
        if (clickable && suggest) name=name.clickEvent(ClickEvent.suggestCommand("/rivecore:msg "+view.name()+" "));
        return MiniMessage.miniMessage().deserialize(template,
                Placeholder.component("name",name),
                Placeholder.component("prefix",view.prefix()),Placeholder.component("suffix",view.suffix()),
                Placeholder.component("tag",view.tag()),Placeholder.component("message",view.chatColor()==null?msg:msg.color(view.chatColor())));
    }
    @EventHandler(priority=EventPriority.HIGH,ignoreCancelled=true) public void chat(AsyncChatEvent e) {
        var player=e.getPlayer();
        UUID id=player.getUniqueId();
        var view=app.identity.get(id);
        if (view==null) {e.setCancelled(true);return;}
        String text=PlainTextComponentSerializer.plainText().serialize(e.message());
        var window=messages.get(id);
        if (!view.bypass() && (locked || window==null || !window.accept(text,System.currentTimeMillis(),cooldown))) {
            e.setCancelled(true);player.sendMessage(app.cfg.text("filtered",""));return;
        }
        String style=rankFormats.getOrDefault(view.rank().id(),format);
        boolean suggest=view.name().equals(player.getName());
        e.renderer(ChatRenderer.viewerUnaware((p,name,msg)->render(style,view,msg,suggest)));
        rendered.put(e,view);
        if (view.channel().equals("local")) {
            var allowed=app.nearby.getOrDefault(id,Set.of());
            e.viewers().removeIf(v->v instanceof Player p && p!=player && !allowed.contains(p.getUniqueId()));
        }
    }
    @EventHandler(priority=EventPriority.MONITOR) public void after(AsyncChatEvent e) {
        var view=rendered.remove(e);
        if (e.isCancelled() || view==null || e.viewers().isEmpty()) return;
        UUID id=e.getPlayer().getUniqueId();
        if (app.staff!=null && app.staff.vanished(id) || app.discipline!=null && app.discipline.shadowed(id)) return;
        String text=PlainTextComponentSerializer.plainText().serialize(e.message());
        var recipients=e.viewers().stream().filter(Player.class::isInstance).map(Player.class::cast).map(Player::getUniqueId).toList();
        if (e.viewers().size()==1 && e.viewers().contains(e.getPlayer())) return;
        if (retention>0) app.db.write(tx->tx.update("INSERT INTO chat_snapshots VALUES (?,?,?,?,?)",
                UUID.randomUUID(),id,text,System.currentTimeMillis(),app.db.server()));
        if (app.network!=null && view.channel().equals("global")) app.network.chat("global",view.name()+" • "+text);
        var mentions=mentionSounds?ChatRules.mentions(text):Set.<String>of();
        if (!mentions.isEmpty()) app.main(()->{
            for(UUID recipient:recipients) {
                var target=Bukkit.getPlayer(recipient);
                var appearance=app.identity.get(recipient);
                if (target!=null && appearance!=null && mentions.contains(appearance.name()))
                    target.playSound(target.getLocation(),"block.note_block.pling",0.5f,1.1f);
            }
        });
    }
    void updateLocal(Player p) {
        var id=p.getUniqueId();
        var view=app.identity.get(id);
        if (view==null || !view.channel().equals("local")) {app.nearby.remove(id);return;}
        var set=new HashSet<UUID>();
        p.getWorld().getNearbyPlayers(p.getLocation(),radius).forEach(other->set.add(other.getUniqueId()));
        app.nearby.put(id,Set.copyOf(set));
    }
    @EventHandler(priority=EventPriority.HIGH) public void join(PlayerJoinEvent e) {
        var view=app.identity.get(e.getPlayer().getUniqueId());
        messages.put(e.getPlayer().getUniqueId(),rules.new Window());
        if (view!=null && e.joinMessage()!=null) e.joinMessage(render(join,view,Component.empty(),false));
    }
    @EventHandler(priority=EventPriority.HIGH) public void quit(PlayerQuitEvent e) {
        var id=e.getPlayer().getUniqueId();
        messages.remove(id);app.nearby.remove(id);
        var view=app.identity.get(id);
        if (view!=null && e.quitMessage()!=null) e.quitMessage(render(quit,view,Component.empty(),false));
    }
}
