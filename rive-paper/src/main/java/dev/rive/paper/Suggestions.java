package dev.rive.paper;

import dev.rive.storage.migration.Migrations;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.*;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.entity.Player;

/** Completion providers see the current argument only. Raw text, opaque IDs and secrets have no fallback. */
final class Suggestions {
    private final RiveCore app;
    private record Saved(long expires,CompletableFuture<List<String>> names) {}
    private final Map<String,Saved> saved=new HashMap<>();
    static final List<String> TIMES=List.of("30m","1d","7d","permanent");
    static final List<String> BOOL=List.of("true","false");
    static final List<String> COLORS=List.of("#ff5555","#ffaa00","#ffff55","#55ff55","#55ffff","#5555ff","#ff55ff","#ffffff","off");
    Suggestions(RiveCore app) {this.app=app;}

    Collection<String> forCall(Routes.Call c) {
        int i=Math.max(0,c.args.length-1);
        boolean group=app.routes.guide.grouped(c.label());
        if (group && i>0 && c.args[0].equalsIgnoreCase("help"))
            return i==1?app.routes.guide.pageNumbers(c):List.of();
        Collection<String> choices;
        if (c.label().equals("rivecore") || c.label().equals("permission") || c.label().equals("rank") ||
                c.label().equals("audit") || c.label().equals("tag") || c.label().equals("tags"))
            choices=c.entry.options().apply(c);
        else if (c.entry.syntax().isBlank() || i>=c.entry.syntax().split(" ").length) choices=List.of();
        else choices=c.entry.options().apply(c);
        if (!group || i!=0 || choices.contains("help")) return choices;
        var combined=new ArrayList<>(choices);
        combined.add("help");
        return combined;
    }

    static Collection<String> formats(Routes.Call c) {
        if (c.args.length==2 && c.sender instanceof ConsoleCommandSender &&
                (c.args[0].equals("migrate") || c.args[0].equals("import")))
            return Arrays.stream(Migrations.Format.values()).map(f->f.name().toLowerCase(Locale.ROOT)).toList();
        return List.of();
    }

    Collection<String> standard(Routes.Call c) {
        int i=Math.max(0,c.args.length-1);
        String first=i==0?"":c.args[0];
        return switch(c.label()) {
            case "maintenance","networkwhitelist","mail" -> {
                if (i==0) yield app.routes.guide.actions(c);
                if (i!=1) yield List.of();
                if (first.equals("send")) yield c.names();
                if (first.equals("add") || first.equals("remove"))
                    yield Bukkit.getOnlinePlayers().stream().filter(c::visible).map(p->p.getUniqueId().toString()).toList();
                yield List.of();
            }
            case "audit" -> {
                if (i==0) yield Stream.concat(c.names().stream(),Stream.of("player","staff","action","server","from=","until=")).toList();
                if (i==1 && Set.of("player","staff").contains(first)) yield c.names();
                if (i==1 && first.equals("server")) yield List.of(app.db.server());
                if (i==1 && first.equals("action")) yield List.of("grant.create","permission.user","rank.create","report.create");
                yield i>3?List.of():List.of("from=","until=");
            }
            case "chatcolor","namecolor" -> COLORS;
            case "slowchat" -> List.of("off","3s","5s","10s","30s");
            case "world" -> Bukkit.getWorlds().stream().map(World::getName).toList();
            case "tppos" -> c.sender instanceof Player p?List.of(Integer.toString(switch(i) {
                case 0 -> p.getLocation().getBlockX();
                case 1 -> p.getLocation().getBlockY();
                default -> p.getLocation().getBlockZ();
            })):List.of();
            case "home","delhome" -> c.sender instanceof Player p?saved(p.getUniqueId().toString()):List.of();
            case "warp","delwarp" -> saved("warp");
            case "find" -> c.names();
            case "glist" -> List.of("1");
            default -> i==0 && (c.entry.syntax().startsWith("<player>") || c.entry.syntax().startsWith("[player]"))?
                    c.names():List.of();
        };
    }

    // Main-thread cache, async bounded reads. Never block a completion on JDBC.
    Collection<String> saved(String key) {
        long now=System.currentTimeMillis();
        var value=saved.get(key);
        if (value==null || value.expires()<now) {
            String server=app.db.server();
            var names=app.db.read(tx->key.equals("kits")?
                    tx.rows("SELECT id FROM kits ORDER BY id LIMIT 512",r->r.getString(1)):
                    tx.rows("SELECT label FROM locations WHERE server_name=? AND owner_id=? ORDER BY label LIMIT 512",
                            r->r.getString(1),server,key)).exceptionally(ex->List.of());
            var previous=value;
            value=new Saved(now+60000,names);
            saved.put(key,value);
            if (!names.isDone() && previous!=null) return previous.names().getNow(List.of());
        }
        return value.names().getNow(List.of());
    }
    void refresh(String key) {saved.remove(key);saved(key);}
    void leave(UUID id) {saved.remove(id.toString());}
}
