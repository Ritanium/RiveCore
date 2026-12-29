package dev.rive.paper;

import java.util.Objects;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;

final class ViewerTab {
    private final Component originalName,originalHeader,originalFooter;
    private final int originalOrder;
    private Component name,header,footer;
    private int order;

    ViewerTab(Player p) {
        originalName=p.playerListName();
        originalHeader=Objects.requireNonNullElse(p.playerListHeader(),Component.empty());
        originalFooter=Objects.requireNonNullElse(p.playerListFooter(),Component.empty());
        originalOrder=p.getPlayerListOrder();
    }
    void presentation(Player p,Identity.View v,int sort) {
        var next=v.prefix().append(v.display()).append(v.suffix());
        if (!next.equals(name)) {p.playerListName(next);name=next;}
        if (sort!=order) {p.setPlayerListOrder(sort);order=sort;}
    }
    void banner(Player p,Component top,Component bottom) {
        if (top.equals(header) && bottom.equals(footer)) return;
        p.sendPlayerListHeaderAndFooter(top,bottom);
        header=top;
        footer=bottom;
    }
    void clear(Player p) {
        if (header==null) return;
        if (header.equals(Objects.requireNonNullElse(p.playerListHeader(),Component.empty()))
                && footer.equals(Objects.requireNonNullElse(p.playerListFooter(),Component.empty())))
            p.sendPlayerListHeaderAndFooter(originalHeader,originalFooter);
        header=null;
        footer=null;
    }
    void restore(Player p) {
        clear(p);
        if (name!=null && name.equals(p.playerListName())) p.playerListName(originalName);
        if (p.getPlayerListOrder()==order) p.setPlayerListOrder(originalOrder);
    }
}
