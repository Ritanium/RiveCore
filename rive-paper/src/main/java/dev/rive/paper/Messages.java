package dev.rive.paper;

import static dev.rive.common.Inputs.text;
import java.util.*;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.PlayerQuitEvent;

final class Messages implements Listener {
    private final RiveCore app;
    private final Map<UUID,UUID> replies=new HashMap<>();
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
                c.line(spies.contains(id));
            });
        });
        r.add("essentials","ignore","<player>",c->{
            UUID id=c.player().getUniqueId();
            c.await(app.profiles.resolve(c.arg(0)),target->c.await(app.db.write(tx->{
                if (tx.update("DELETE FROM ignored_players WHERE player=? AND ignored=?",id,target)>0) return false;
                tx.update("INSERT INTO ignored_players VALUES (?,?)",id,target);
                return true;
            }),c::line));
        });
        r.add("essentials","mail","<read|clear|send> [player] [message]",c->{
            UUID id=c.player().getUniqueId();
            switch(c.arg(0)) {
                case "read" -> c.await(app.db.read(tx->tx.rows("SELECT sender,message FROM mail WHERE recipient=? ORDER BY sent DESC LIMIT 25",
                        row->row.getString(1)+" "+row.getString(2),id)),rows->rows.forEach(c::line));
                case "clear" -> c.await(app.db.write(tx->tx.update("DELETE FROM mail WHERE recipient=?",id)),c::line);
                case "send" -> {
                    String message=text(c.tail(2));
                    c.await(app.profiles.resolve(c.arg(1)),target->c.await(app.db.write(tx->{
                        if (ignored(tx,id,target)) throw new IllegalArgumentException("denied");
                        return tx.update("INSERT INTO mail VALUES (?,?,?,?,?)",UUID.randomUUID(),id,target,message,System.currentTimeMillis());
                    }),n->c.done()));
                }
                default -> throw new IllegalArgumentException("usage");
            }
        });
    }
    @EventHandler public void quit(PlayerQuitEvent e) {
        var id=e.getPlayer().getUniqueId();
        replies.remove(id); spies.remove(id);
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
            var msg=app.cfg.text("private",from.getName()+" → "+to.getName()+" "+message);
            replies.put(a,b); replies.put(b,a);
            from.sendMessage(msg); to.sendMessage(msg);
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
