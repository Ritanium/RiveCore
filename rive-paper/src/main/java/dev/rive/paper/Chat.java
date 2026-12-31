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
import dev.rive.storage.ChatArchive;

final class Chat implements Listener {
    private final Map<UUID,ChatRules.Window> messages=new ConcurrentHashMap<>();
    private final Map<AsyncChatEvent,Identity.View> rendered=new ConcurrentHashMap<>();
    private final RiveCore app;
    private final Set<UUID> pendingJoins=new HashSet<>();
    private final ChatRules rules;
    private final Map<String,String> rankFormats;
    private final int radius;
    private final boolean clickable,mentionSounds;
    private final String format,join,quit;
    private final ChatArchive archive;
    private final Reports reports;
    private final Map<UUID,ChatInbox> inboxes=new ConcurrentHashMap<>();
    private volatile long cooldown;
    private volatile boolean locked;
    Chat(RiveCore app,Reports reports) {
        this.app=app;
        var cfg=app.cfg.load("chat");
        format=Objects.requireNonNull(cfg.getString("format"));
        join=cfg.getBoolean("join-enabled",true)?cfg.getString("join",""):null;
        quit=cfg.getBoolean("quit-enabled",true)?cfg.getString("quit",""):null;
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
        long retention=TimeUnit.DAYS.toMillis(cfg.getInt("snapshot-days"));
        if (cooldown<0 || radius<1 || radius>2048 || retention<0) throw new IllegalArgumentException("chat");
        new CommandSpy(app,cfg.getStringList("spy-commands"));
        Bukkit.getPluginManager().registerEvents(this,app);
        var r=app.routes;
        r.add("chat","chat","command.chat","[server|global|local]",c->{
            if (c.args.length==0) {
                var player=c.player();
                app.menus.select(c,"chat",List.of("server","global","local"),
                        channel->player.performCommand("rivecore:chat "+channel));
                return;
            }
            String channel=c.arg(0);
            if (!List.of("server","global","local").contains(channel)) throw new IllegalArgumentException("usage");
            app.identity.channel(c.player(),channel);
            c.ok(channel);
        },c->List.of("server","global","local"));
        r.add("chat","mutechat","",c->c.intent(null,()->{locked=!locked;c.toggle(locked);}));
        r.add("chat","slowchat","<duration|off>",c->c.intent(null,()->{
            cooldown=c.arg(0).equals("off")?0:Inputs.until(c.arg(0),0);
            c.ok(c.arg(0));
        }));
        r.add("chat","clearchat","",c->c.intent(null,()->{clear();c.done();}));
        r.add("chat","chatfilter","",c->c.entries("Active chat filters",rules.filters().stream().map(java.util.regex.Pattern::pattern).toList()));
        archive=retention>0?new ChatArchive(app.db,retention,java.time.Clock.systemUTC()):null;
        this.reports=archive!=null && reports!=null && reports.archive(archive)?reports:null;
        if (this.reports!=null)
            r.add("chat","chatreport","command.chatreport","[latest <reason>]",this::report,c->List.of("latest"));
        if (archive!=null) {
            r.add("chat","chatlog","<player>",c->c.await(app.profiles.resolve(c.arg(0)),id->
                    c.sensitive(id,archive.history(id),rows->c.entries("Recent chat",rows))));
            Bukkit.getScheduler().runTaskTimer(app,()->{
                if (app.ready) archive.purge().exceptionally(failure->{
                    app.getLogger().warning("Chat retention cleanup failed");return 0;
                });
            },200,72000);
        }
    }
    private void report(Routes.Call c) {
        var player=c.player();
        if (!app.routes.available(player,"report")) throw new IllegalArgumentException("denied");
        var inbox=inboxes.get(player.getUniqueId());
        var rows=inbox==null?List.<ChatInbox.Entry>of():inbox.recent(System.currentTimeMillis());
        if (rows.isEmpty()) {c.say("empty","");return;}
        if (c.args.length>0) {
            if (!c.arg(0).equals("latest")) throw new IllegalArgumentException("usage");
            reports.chat(c,rows.getFirst().message(),Inputs.text(c.tail(1)));
            return;
        }
        var buttons=rows.stream().map(entry->{
            String title=entry.displayedName()+" • "+entry.message().text();
            return new Menus.Button(title,Material.PAPER,()->app.menus.input(c,"reason",input->{
                String reason=Inputs.text(input);
                app.menus.confirm(c,title+" • "+reason,()->{
                    if (inboxes.get(player.getUniqueId())!=inbox || !inbox.recent(System.currentTimeMillis()).contains(entry))
                        throw new IllegalArgumentException("conflict");
                    reports.chat(c,entry.message(),reason);
                });
            }));
        }).toList();
        app.menus.show(c,"chatreport",buttons);
    }
    static void clear() {
        var lines=Component.text("\n".repeat(100));
        Bukkit.getOnlinePlayers().forEach(p->p.sendMessage(lines));
    }
    private Component render(String template,Identity.View view,Component msg,boolean suggest) {
        var name=template.contains("<prefix>")?view.display().hoverEvent(Component.text(view.rank().displayName())):view.named();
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
        if (archive!=null) {
            var delivered=reports==null?List.<ChatInbox>of():recipients.stream().map(inboxes::get).filter(Objects::nonNull).toList();
            archive.record(id,text).whenComplete((message,error)->{
                if (error!=null) {app.getLogger().warning("Chat snapshot unavailable");return;}
                var entry=new ChatInbox.Entry(Texts.plain(view.named()),message);
                delivered.forEach(inbox->inbox.receive(entry));
            });
        }
        if (app.network!=null && view.channel().equals("global")) app.network.chat("global",view.named(),text);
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
        var id=e.getPlayer().getUniqueId();
        messages.put(id,rules.new Window());
        if (reports!=null) inboxes.put(id,new ChatInbox(id));
        if (join==null || view==null || e.joinMessage()==null) return;
        if (app.permissions==null) e.joinMessage(render(join,view,Component.empty(),false));
        else {
            // Rank loading happens after the join event. Never broadcast a temporary default rank.
            e.joinMessage(null);
            pendingJoins.add(id);
        }
    }
    void joined(Player player) {
        if (!pendingJoins.remove(player.getUniqueId())) return;
        var view=app.identity.get(player.getUniqueId());
        if (view==null) return;
        var text=render(join,view,Component.empty(),false);
        for (var viewer:Bukkit.getOnlinePlayers())
            if (app.routes.visible(viewer,player)) viewer.sendMessage(text);
        Bukkit.getConsoleSender().sendMessage(text);
    }
    @EventHandler(priority=EventPriority.HIGH) public void quit(PlayerQuitEvent e) {
        var id=e.getPlayer().getUniqueId();
        pendingJoins.remove(id);
        messages.remove(id);inboxes.remove(id);app.nearby.remove(id);
        var view=app.identity.get(id);
        if (quit!=null && view!=null && e.quitMessage()!=null) e.quitMessage(render(quit,view,Component.empty(),false));
    }
}
