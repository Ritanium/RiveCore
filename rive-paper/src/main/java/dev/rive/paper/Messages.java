package dev.rive.paper;

import static dev.rive.common.Inputs.text;
import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.PlayerQuitEvent;

final class Messages implements Listener {
    private final RiveCore app;
    private final Map<UUID,UUID> replies=new HashMap<>();
    private record Clear(UUID token,long cutoff) {}
    private final Map<UUID,Clear> clearing=new HashMap<>();
    private final Set<UUID> spies=new HashSet<>();
    Messages(RiveCore app) {
        this.app=app;
        Bukkit.getPluginManager().registerEvents(this,app);
        var r=app.routes;
        r.add("essentials","msg","<player> <message>",c->send(c,c.online(c.arg(0)),text(c.tail(1))));
        r.add("essentials","reply","<message>",c->{
            var id=replies.get(c.player().getUniqueId());
            if (id==null || Bukkit.getPlayer(id)==null) throw new IllegalArgumentException("unknown");
            send(c,Bukkit.getPlayer(id),text(c.tail(0)));
        });
        r.add("essentials","socialspy","",c->{
            var id=c.player().getUniqueId();
            c.intent(c.player(),()->{
                if (!spies.add(id)) spies.remove(id);
                c.toggle(spies.contains(id));
            });
        });
        r.add("essentials","ignore","<player>",c->{
            UUID id=c.player().getUniqueId();
            c.await(app.profiles.resolve(c.arg(0)),target->c.await(app.db.write(tx->{
                if (tx.update("DELETE FROM ignored_players WHERE player=? AND ignored=?",id,target)>0) return false;
                tx.update("INSERT INTO ignored_players VALUES (?,?)",id,target);
                return true;
            }),on->c.about(on?"ignored":"unignored",target,c.arg(0),"")));
        });
        r.add("essentials","mail","<read|clear|send> [player] [message]",c->{
            UUID id=c.player().getUniqueId();
            switch(c.arg(0)) {
                case "read" -> c.await(app.db.read(tx->tx.rows("SELECT sender,message FROM mail WHERE recipient=? ORDER BY sent DESC LIMIT 25",
                        row->Map.entry(UUID.fromString(row.getString(1)),row.getString(2)),id)),rows->{
                    if (rows.isEmpty()) {c.say("mail-empty","");return;}
                    c.await(app.identity.resolve(rows.stream().map(Map.Entry::getKey).toList()),names->{
                        for (var row:rows) {
                            var author=names.get(row.getKey());
                            c.say("mail-from",author==null?Component.text(row.getKey().toString()):author.display(app.identity),row.getValue());
                        }
                    });
                });
                case "clear" -> clear(c,id);
                case "send" -> {
                    String message=text(c.tail(2));
                    c.await(app.profiles.resolve(c.arg(1)),target->c.await(app.db.write(tx->{
                        if (ignored(tx,id,target)) throw new IllegalArgumentException("denied");
                        return tx.update("INSERT INTO mail VALUES (?,?,?,?,?)",UUID.randomUUID(),id,target,message,System.currentTimeMillis());
                    }),n->c.about("mail-sent",target,c.arg(1),"")));
                }
                default -> throw new IllegalArgumentException("usage");
            }
        });
    }
    private void clear(Routes.Call c,UUID id) {
        long now=System.currentTimeMillis();
        if (c.args.length==1) {
            var prompt=new Clear(UUID.randomUUID(),now);
            clearing.put(id,prompt);
            c.sender.sendMessage(app.cfg.text("mail-clear","")
                    .appendSpace().append(app.cfg.action("confirm","mail clear confirm "+prompt.token()))
                    .appendSpace().append(app.cfg.action("cancel","mail clear cancel "+prompt.token())));
            return;
        }
        var prompt=clearing.get(id);
        if (prompt==null || c.args.length!=3 || !prompt.token().toString().equals(c.arg(2)) ||
                now-prompt.cutoff()>30000) throw new IllegalArgumentException("confirmation-expired");
        clearing.remove(id);
        if (c.arg(1).equals("cancel")) {c.say("mail-kept","");return;}
        if (!c.arg(1).equals("confirm")) throw new IllegalArgumentException("usage");
        c.await(app.db.write(tx->tx.update("DELETE FROM mail WHERE recipient=? AND sent<=?",id,prompt.cutoff())),
                count->c.say("mail-cleared",count));
    }
    @EventHandler public void quit(PlayerQuitEvent e) {
        var id=e.getPlayer().getUniqueId();
        replies.remove(id); spies.remove(id); clearing.remove(id);
    }
    private boolean ignored(dev.rive.storage.Sql tx,UUID from,UUID to) throws java.sql.SQLException {
        return tx.first("SELECT ignored FROM ignored_players WHERE player=? AND ignored=?",r->r.getString(1),to,from).isPresent();
    }
    private void send(Routes.Call c,Player to,String message) {
        var from=c.player();
        var a=from.getUniqueId();
        var b=to.getUniqueId();
        c.await(app.db.read(tx->ignored(tx,a,b)),ignore->{
            if (ignore || Bukkit.getPlayer(a)!=from || Bukkit.getPlayer(b)!=to
                    || !c.visible(to) || !app.routes.visible(to,from)) throw new IllegalArgumentException("unknown");
            var body=app.identity.name(from).append(Component.text(" → ")).append(app.identity.name(to)).append(Component.text(" • "+message));
            var msg=app.cfg.text("private",body);
            replies.put(a,b); replies.put(b,a);
            from.sendMessage(msg);
            to.sendMessage(app.routes.available(to,"reply")?msg.hoverEvent(app.cfg.fragment("hint-reply",""))
                    .clickEvent(ClickEvent.suggestCommand("/rivecore:reply ")):msg);
            for (var it=spies.iterator();it.hasNext();) {
                var spy=Bukkit.getPlayer(it.next());
                if (spy==null || !app.routes.available(spy,"socialspy")) {
                    it.remove();
                    continue;
                }
                if (spy!=from && spy!=to && app.routes.visible(spy,from) && app.routes.visible(spy,to))
                    spy.sendMessage(msg);
            }
        });
    }
}
