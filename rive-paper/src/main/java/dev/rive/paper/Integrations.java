package dev.rive.paper;

import dev.rive.api.RiveAPI.Change;
import dev.rive.storage.Editor;
import java.net.URI;
import java.util.*;
import net.kyori.adventure.text.event.ClickEvent;

final class Integrations implements AutoCloseable {
    private final RiveCore app;
    private final URI origin;
    private final DiscordRelay discord;
    private final boolean bridge;
    private final Set<UUID> staff=new HashSet<>();
    Integrations(RiveCore app) {
        this.app=app;
        var web=app.cfg.load("web");
        origin=web.getBoolean("enabled")?URI.create(web.getString("origin","")):null;
        if (origin!=null && (!"https".equals(origin.getScheme()) || origin.getHost()==null || !origin.getPath().isEmpty()
                || origin.getUserInfo()!=null || origin.getFragment()!=null || origin.getQuery()!=null))
            throw new IllegalArgumentException("origin");
        var config=app.cfg.load("discord");
        discord=config.getBoolean("enabled")?new DiscordRelay(app.getLogger(),config):null;
        bridge=config.getBoolean("bridge-staff-chat");
        if (discord!=null) app.db.subscribe(discord::publish);
        if (config.getBoolean("interactions")) new DiscordCommands(app);
    }
    void notify(String action,String subject) {
        if (discord!=null && discord.accepts(action))
            discord.publish(new Change(UUID.randomUUID(),action,subject,System.currentTimeMillis(),app.db.server()));
    }
    void staffChat(String name,String message) {
        if (bridge) notify("staffchat",name+" • "+message);
    }
    void staffJoin(UUID id) {
        if (discord==null || !staff.add(id)) return;
        notify("staff.join",id.toString());
        if (!discord.accepts("staff.switch")) return;
        long cutoff=System.currentTimeMillis()-30000;
        app.db.read(tx->tx.first("SELECT server_name FROM player_sessions WHERE player=? AND server_name<>? AND ended>=? ORDER BY ended DESC LIMIT 1",
                r->r.getString(1),id,app.db.server(),cutoff)).thenAccept(previous->{
                    if(previous.isPresent()) notify("staff.switch",id.toString());
                }).exceptionally(error->{app.getLogger().warning("Staff transfer lookup unavailable");return null;});
    }
    void staffLeave(UUID id) {
        if (staff.remove(id)) notify("staff.leave",id.toString());
    }
    boolean enabled() {return origin!=null;}
    void editor(Routes.Call c) {
        c.require("rivecore.admin.editor");
        var p=c.player();
        if (!enabled()) throw new IllegalArgumentException("unavailable");
        c.await(new Editor(app.db).issue(c.actor(),app.cfg.root.getStringList("protected")),token->
                p.sendMessage(app.cfg.text("editor","").clickEvent(ClickEvent.openUrl(origin+"/#"+token))));
    }
    @Override public void close() {
        if (discord==null) return;
        List.copyOf(staff).forEach(this::staffLeave);
        notify("server.stop","");
        discord.close();
    }
}
