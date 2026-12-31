package dev.rive.paper;

import dev.rive.common.Inputs;
import java.util.*;
import org.bukkit.Bukkit;
import org.bukkit.event.*;
import org.bukkit.event.player.*;

/** Only observe named RiveCore command labels. Arguments never enter spy messages or logs. */
final class CommandSpy implements Listener {
    private final RiveCore app;
    private final Set<UUID> watching=new HashSet<>();
    private final Set<String> labels;
    CommandSpy(RiveCore app,List<String> commands) {
        this.app=app;
        var enabled=new HashSet<String>();
        commands.forEach(name->enabled.add(Inputs.name(name)));
        labels=Set.copyOf(enabled);
        if (labels.isEmpty()) return;
        app.routes.add("chat","commandspy","",c->{
            var player=c.player();
            c.intent(player,()->{
                var id=player.getUniqueId();
                if (!watching.add(id)) watching.remove(id);
                c.toggle(watching.contains(id));
            });
        });
        Bukkit.getPluginManager().registerEvents(this,app);
    }
    static String label(String message,Set<String> allowed) {
        if (!message.startsWith("/")) return "";
        int end=1;
        while (end<message.length() && !Character.isWhitespace(message.charAt(end))) end++;
        String label=message.substring(1,end).toLowerCase(Locale.ROOT);
        if (label.startsWith("rivecore:")) label=label.substring("rivecore:".length());
        return allowed.contains(label)?label:"";
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void observe(PlayerCommandPreprocessEvent event) {
        if (watching.isEmpty()) return;
        var subject=event.getPlayer();
        String label=label(event.getMessage(),labels);
        if (label.isEmpty() || !app.routes.enabled(label)) return;
        var view=app.identity.get(subject.getUniqueId());
        if (view==null) return;
        for (var it=watching.iterator();it.hasNext();) {
            var viewer=Bukkit.getPlayer(it.next());
            if (viewer==null || !app.routes.available(viewer,"commandspy")) {it.remove();continue;}
            if (viewer!=subject && app.routes.visible(viewer,subject))
                viewer.sendMessage(app.cfg.text("command-spy",view.named().append(net.kyori.adventure.text.Component.text(" • /"+label))));
        }
    }
    @EventHandler public void quit(PlayerQuitEvent event) {watching.remove(event.getPlayer().getUniqueId());}
}
