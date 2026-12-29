package dev.rive.paper;

import java.util.*;
import java.util.concurrent.*;
import java.util.regex.Pattern;
import java.util.stream.Stream;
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
    private record Last(String text,long time) {}
    private final Map<UUID,Last> messages=new ConcurrentHashMap<>();
    private final RiveCore app;
    private final List<Pattern> filters;
    private final int max,caps,radius;
    private final String format,join,quit;
    private final long retention,duplicates;
    private volatile long cooldown;
    private volatile boolean locked;
    Chat(RiveCore app) {
        this.app=app;
        var cfg=app.cfg.load("chat");
        format=Objects.requireNonNull(cfg.getString("format"));
        join=cfg.getString("join","");quit=cfg.getString("quit","");
        cooldown=cfg.getLong("cooldown-ms");
        duplicates=cfg.getLong("duplicates-ms");
        max=cfg.getInt("max-length");caps=cfg.getInt("max-uppercase-percent");
        radius=cfg.getInt("local-radius");
        retention=TimeUnit.DAYS.toMillis(cfg.getInt("snapshot-days"));
        filters=Stream.concat(cfg.getStringList("filters").stream(),cfg.getStringList("blocked-words").stream().map(Pattern::quote))
                .map(v->Pattern.compile(v,Pattern.CASE_INSENSITIVE)).toList();
        Bukkit.getPluginManager().registerEvents(this,app);
        var r=app.routes;
        r.add("chat","chat","command.chat","<server|global|local>",c->{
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
        r.add("chat","chatfilter","",c->c.line(filters));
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
    private Component render(String template,Identity.View view,Component msg) {
        return MiniMessage.miniMessage().deserialize(template,
                Placeholder.component("name",view.display().hoverEvent(Component.text(view.rank().displayName()))),
                Placeholder.component("prefix",view.prefix()),Placeholder.component("suffix",view.suffix()),
                Placeholder.component("tag",view.tag()),Placeholder.component("message",view.chatColor()==null?msg:msg.color(view.chatColor())));
    }
    @EventHandler(priority=EventPriority.HIGH,ignoreCancelled=true) public void chat(AsyncChatEvent e) {
        var player=e.getPlayer();
        UUID id=player.getUniqueId();
        var view=app.identity.get(id);
        if (view==null) {e.setCancelled(true);return;}
        String text=PlainTextComponentSerializer.plainText().serialize(e.message());
        long now=System.currentTimeMillis();
        var last=messages.get(id);
        if (!view.bypass() && (locked || text.length()>max || text.length()>8 && text.chars().filter(Character::isUpperCase).count()*100>caps*text.length()
                || last!=null && (now-last.time<cooldown || now-last.time<duplicates && text.equalsIgnoreCase(last.text))
                || filters.stream().anyMatch(pattern->pattern.matcher(text).find()))) {
            e.setCancelled(true);player.sendMessage(app.cfg.text("filtered",""));return;
        }
        messages.put(id,new Last(text,now));
        e.renderer(ChatRenderer.viewerUnaware((p,name,msg)->render(format,view,msg)));
        if (view.channel().equals("local")) {
            var allowed=app.nearby.getOrDefault(id,Set.of());
            e.viewers().removeIf(v->v instanceof Player p && p!=player && !allowed.contains(p.getUniqueId()));
        }
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true) public void after(AsyncChatEvent e) {
        UUID id=e.getPlayer().getUniqueId();
        var view=app.identity.get(id);
        if (view==null || app.staff!=null && app.staff.vanished(id)) return;
        String text=PlainTextComponentSerializer.plainText().serialize(e.message());
        var recipients=e.viewers().stream().filter(Player.class::isInstance).map(Player.class::cast).map(Player::getUniqueId).toList();
        if (recipients.size()<=1 && recipients.contains(id)) return;
        if (retention>0) app.db.write(tx->tx.update("INSERT INTO chat_snapshots VALUES (?,?,?,?,?)",
                UUID.randomUUID(),id,text,System.currentTimeMillis(),app.db.server()));
        if (app.network!=null && view.channel().equals("global")) app.network.chat("global",view.name()+" • "+text);
        if (text.contains("@")) app.main(()->{
            for(UUID recipient:recipients) {
                var target=Bukkit.getPlayer(recipient);
                if (target!=null && text.contains("@"+target.getName()))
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
        if (view!=null && e.joinMessage()!=null) e.joinMessage(render(join,view,Component.empty()));
    }
    @EventHandler(priority=EventPriority.HIGH) public void quit(PlayerQuitEvent e) {
        var id=e.getPlayer().getUniqueId();
        messages.remove(id);app.nearby.remove(id);
        var view=app.identity.get(id);
        if (view!=null && e.quitMessage()!=null) e.quitMessage(render(quit,view,Component.empty()));
    }
}
