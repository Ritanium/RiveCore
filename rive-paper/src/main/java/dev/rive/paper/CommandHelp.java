package dev.rive.paper;

import java.util.*;
import java.util.stream.Stream;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import static net.kyori.adventure.text.format.NamedTextColor.*;
import static net.kyori.adventure.text.format.TextDecoration.BOLD;

/** One directory, filtered at request time. Links only suggest commands or request another help page. */
final class CommandHelp {
    private static final Set<String> OPEN=Set.of("rivecore","rank","permission","eco","mail","discord",
            "whitelist","networkwhitelist","maintenance","grant","ogrant","punish","reviewappeal");
    private final RiveCore app;
    private final YamlConfiguration cfg;
    private final Collection<Routes.Entry> entries;
    private final Map<String,List<Row>> groups=new HashMap<>();
    private final int size;
    private final Component bar;

    record Row(String label,String sub,String args,String description) {
        static Row parse(String label,String line) {
            int cut=line.indexOf(" | ");
            if (cut<1) throw new IllegalArgumentException("help."+label);
            String syntax=line.substring(0,cut);
            String[] parts=syntax.split(" ",2);
            boolean literal=parts[0].matches("[a-z-]+");
            return new Row(label,literal?parts[0]:"",!literal?syntax:parts.length==1?"":parts[1],line.substring(cut+3));
        }
        Component render(String hint) {
            Component row=Component.text("/"+label,GRAY);
            if (!sub.isEmpty()) row=row.append(Component.text(" "+sub,WHITE));
            if (!args.isEmpty()) row=row.append(Component.text(" "+args,YELLOW));
            return row.append(Component.text(" - ",DARK_GRAY)).append(Component.text(description,GOLD))
                    .hoverEvent(Component.text(hint,YELLOW))
                    .clickEvent(ClickEvent.suggestCommand("/rivecore:"+label+" "+(sub.isEmpty()?"":sub+" ")));
        }
    }

    CommandHelp(RiveCore app,Collection<Routes.Entry> entries) {
        this.app=app;
        this.entries=entries;
        cfg=app.cfg.load("help");
        size=Math.clamp(cfg.getInt("page-size",7),1,12);
        bar=MiniMessage.miniMessage().deserialize(Texts.markup(cfg.getString("line"," &6&l&m----------&r")));
        for (String key:Objects.requireNonNull(cfg.getConfigurationSection("groups")).getKeys(false)) {
            var rows=cfg.getStringList("groups."+key+".entries");
            if (key.equals("permission") && rows.stream().noneMatch(row->row.startsWith("proxy ")))
                rows.add(0,"proxy | List Velocity permissions");
            groups.put(key,rows.stream().map(s->Row.parse(key,s)).toList());
        }
    }

    private static String key(String label) {return label.equals("tags")?"tag":label;}
    boolean grouped(String label) {return groups.containsKey(key(label));}
    private boolean visible(Routes.Call c,Row row) {
        boolean console=c.sender instanceof ConsoleCommandSender;
        if (row.label().equals("rivecore") || row.label().equals("permission")) return switch(row.sub()) {
            case "migrate","import","export" -> console;
            case "reload" -> c.can("rivecore.admin.reload");
            case "diagnostics","debug","status" -> c.can("rivecore.admin.status");
            case "editor" -> !console && app.integrations.enabled() && c.can("rivecore.admin.editor");
            case "verbose","menu" -> !console;
            default -> true;
        };
        if (row.label().equals("rank") && row.sub().equals("editor")) return !console;
        if (row.label().equals("profile") && row.sub().equals("--menu")) return !console;
        return !row.label().equals("grant") || !console || !row.args().equals("<player>");
    }
    private Stream<Row> rows(Routes.Call c) {
        var specific=groups.getOrDefault(key(c.label()),List.of()).stream().filter(r->visible(c,r))
                .map(r->new Row(c.label(),r.sub(),r.args(),r.description()));
        if (!c.label().equals("rivecore")) return specific;
        var directory=entries.stream().filter(e->!e.label().equals("rivecore") && c.can(e.node()))
                .filter(e->!e.label().equals("sudo") || c.sender instanceof ConsoleCommandSender)
                .sorted(Comparator.comparing(Routes.Entry::label)).map(e->{
                    String usage=e.usage();
                    if (usage.startsWith("/")) usage=usage.substring(1);
                    if (usage.equals(e.label()) || usage.startsWith(e.label()+" ")) usage=usage.substring(e.label().length()).strip();
                    String description=cfg.getString("commands."+e.label(),e.module());
                    return new Row(e.label(),"",usage,description);
                });
        return Stream.concat(specific,directory);
    }
    Collection<String> actions(Routes.Call c) {
        return groups.getOrDefault(key(c.label()),List.of()).stream().filter(row->visible(c,row))
                .map(Row::sub).filter(s->!s.isEmpty()).distinct().toList();
    }
    private int pages(int count) {return Math.max(1,(count+size-1)/size);}
    Collection<String> pageNumbers(Routes.Call c) {
        return java.util.stream.IntStream.rangeClosed(1,pages((int)rows(c).count())).mapToObj(Integer::toString).toList();
    }
    boolean show(Routes.Call c) {
        if (!grouped(c.label())) return false;
        if (c.args.length==0) {
            if (!OPEN.contains(c.label())) return false;
        } else if (!c.arg(0).equalsIgnoreCase("help")) return false;
        if (c.args.length>2) throw new IllegalArgumentException("usage");
        List<Row> rows=rows(c).toList();
        int pages=pages(rows.size());
        int page=Utilities.number(c.opt(1,"1"),1,pages);
        var title=cfg.getString("groups."+key(c.label())+".title",c.label());
        c.sender.sendMessage(Component.empty().append(bar).append(Component.text(" "+title,YELLOW,BOLD)).append(bar));
        int start=(page-1)*size;
        for (Row row:rows.subList(start,Math.min(rows.size(),start+size)))
            c.sender.sendMessage(row.render(cfg.getString("suggest","")));
        String count=cfg.getString("page","Page {page} of {pages}").replace("{page}",""+page).replace("{pages}",""+pages);
        c.sender.sendMessage(Component.empty().append(page>1?link(c,page-1,"previous"):bar)
                .append(Component.text(" "+count,GRAY)).append(page<pages?link(c,page+1,"next"):bar));
        return true;
    }
    private Component link(Routes.Call c,int page,String key) {
        return bar.hoverEvent(Component.text(cfg.getString(key,"")+" · "+page,YELLOW))
                .clickEvent(ClickEvent.runCommand("/rivecore:"+c.label()+" help "+page));
    }
}
