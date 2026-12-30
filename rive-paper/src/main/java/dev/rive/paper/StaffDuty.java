package dev.rive.paper;

import dev.rive.common.Actor;
import dev.rive.storage.DutySessions;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BiConsumer;
import org.bukkit.*;
import org.bukkit.entity.Player;

/** The session and pending-return maps change only on the Paper thread. No copies of player gear are stored. */
final class StaffDuty {
    private final RiveCore app;
    private final DutySessions sessions;
    private final Set<String> unsafe;
    private final Map<UUID,DutySessions.Session> active=new ConcurrentHashMap<>();
    private final Map<UUID,UUID> changing=new HashMap<>();
    private final BiConsumer<Player,String> announce;

    StaffDuty(RiveCore app,BiConsumer<Player,String> announce,Set<String> unsafe) {
        this.app=app;
        this.announce=announce;
        sessions=new DutySessions(app.db);
        this.unsafe=unsafe;
    }
    boolean active(UUID id) {return active.containsKey(id);}
    private UUID visibleSession(Routes.Call call,UUID id) {
        var session=active.get(id);
        if (session==null) return null;
        var target=Bukkit.getPlayer(id);
        if (target==null || !call.visible(target)) return null;
        if (call.sender instanceof Player viewer && !id.equals(viewer.getUniqueId())
                && app.staff.vanished(id) && !call.can("rivecore.staff.vanish.see")) return null;
        return session.id();
    }

    void statistics(Routes.Call call,UUID id) {
        var session=visibleSession(call,id);
        call.sensitive(id,sessions.statistics(id,session),stats->{
            // Visibility and duty ownership can change while waiting for the read audit to commit.
            boolean live=session!=null && session.equals(visibleSession(call,id));
            long millis=live?stats.dutyMillis(System.currentTimeMillis()):stats.completedMillis();
            call.line(Map.of("duty_ms",millis,"reports",stats.reports(),"punishments",stats.punishments()));
        });
    }

    private Actor actor(Player p) {return new Actor(p.getUniqueId().toString(),p.getName());}
    private UUID start(Player p) {
        var token=UUID.randomUUID();
        if (changing.putIfAbsent(p.getUniqueId(),token)!=null) throw new IllegalArgumentException("limit");
        return token;
    }
    private boolean current(Player p,UUID token) {
        return token.equals(changing.get(p.getUniqueId())) && app.ready && p.isOnline() && !p.isDead()
                && Bukkit.getPlayer(p.getUniqueId())==p;
    }
    void enter(Routes.Call call,Player p,Runnable menu) {
        var location=p.getLocation();
        var origin=new DutySessions.Origin(location.getWorld().getUID(),location.getX(),location.getY(),
                location.getZ(),location.getYaw(),location.getPitch());
        var id=p.getUniqueId();
        var who=actor(p);
        var token=start(p);
        sessions.enter(who,origin).whenComplete((session,error)->app.main(()->{
            boolean valid=current(p,token);
            changing.remove(id,token);
            if (error!=null) {
                if (valid) call.error(error);
                return;
            }
            if (!valid) {end(who,session);return;}
            if (!call.can(call.entry.node()) || !call.can("rivecore.staff.mode")) {
                end(who,session);
                recover(p,false);
                return;
            }
            active.put(id,session);
            announce.accept(p,"staff-enter");
            menu.run();
        }));
    }
    private CompletableFuture<Boolean> end(Actor actor,DutySessions.Session session) {
        return sessions.end(actor,session.id()).whenComplete((ok,error)->{
            if (error!=null) app.getLogger().warning("Could not close duty interval "+session.id());
        });
    }
    void interrupt(Player p) {
        var id=p.getUniqueId();
        changing.remove(id);
        var session=active.remove(id);
        if (session==null) return;
        announce.accept(p,"staff-leave");
        end(actor(p),session);
    }
    void finish(Player p) {
        var id=p.getUniqueId();
        var session=active.remove(id);
        if (session==null) return;
        var token=start(p);
        announce.accept(p,"staff-leave");
        end(actor(p),session).whenComplete((ok,error)->app.main(()->{
            if (!current(p,token)) return;
            if (error!=null) failed(p,token);
            else restore(p,token,session);
        }));
    }
    void recover(Player p,boolean manual) {
        UUID id=p.getUniqueId();
        if (active(id) || changing.containsKey(id) || !p.isOnline() || p.isDead()) {
            if (manual) throw new IllegalArgumentException("limit");
            return;
        }
        UUID token=start(p);
        sessions.pending(id).whenComplete((pending,error)->app.main(()->{
            if (!current(p,token)) return;
            if (error!=null) {failed(p,token);return;}
            if (pending.isEmpty()) {
                changing.remove(id,token);
                if (manual) p.sendMessage(app.cfg.text("staff-return-none",""));
            } else restore(p,token,pending.get());
        }));
    }
    private void failed(Player p,UUID token) {
        if (changing.remove(p.getUniqueId(),token)) {
            p.sendMessage(app.cfg.text("staff-return-failed",""));
            app.getLogger().warning("Staff return pending for "+p.getUniqueId());
        }
    }
    private void restore(Player p,UUID token,DutySessions.Session session) {
        var origin=session.origin();
        World world=Bukkit.getWorld(origin.world());
        if (world==null) {failed(p,token);return;}
        var to=new Location(world,origin.x(),origin.y(),origin.z(),origin.yaw(),origin.pitch());
        CompletableFuture<Void> loaded;
        try { loaded=Landing.load(to,false); }
        catch (RuntimeException ex) {failed(p,token);return;}
        loaded.whenComplete((ignored,error)->app.main(()->{
            if (!current(p,token)) return;
            try {
                if (error!=null || !Landing.safe(to,unsafe)) {failed(p,token);return;}
                p.teleportAsync(to).whenComplete((ok,problem)->app.main(()->{
                    if (!current(p,token)) return;
                    if (problem!=null || !Boolean.TRUE.equals(ok) || p.getWorld()!=world ||
                            p.getLocation().distanceSquared(to)>1) {failed(p,token);return;}
                    sessions.returned(actor(p),session.id()).whenComplete((updated,err)->app.main(()->{
                        if (!current(p,token)) return;
                        if (err!=null || !updated) {failed(p,token);return;}
                        changing.remove(p.getUniqueId(),token);
                        p.sendMessage(app.cfg.text("staff-returned",""));
                    }));
                }));
            } catch (RuntimeException ex) {failed(p,token);}
        }));
    }
}
