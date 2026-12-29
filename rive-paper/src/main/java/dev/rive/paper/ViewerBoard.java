package dev.rive.paper;

import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.scoreboard.*;

/** One private board per viewer. Only changed lines and changed member details are written. */
final class ViewerBoard {
    record Member(String account,Component prefix,Component suffix,boolean alias,int metric) {}
    private final Scoreboard original,board;
    private final boolean tags;
    private final Component label;
    private final List<Component> lines=new ArrayList<>();
    private Objective sidebar,below;
    private boolean showTags;
    private Component title;

    ViewerBoard(Player player,boolean tags,Component label) {
        original=player.getScoreboard();
        board=Bukkit.getScoreboardManager().getNewScoreboard();
        this.tags=tags;
        this.label=label;
    }
    void attach(Player player) {player.setScoreboard(board);}
    boolean owns(Player player) {return player.getScoreboard()==board;}
    void restore(Player player) {if (owns(player)) player.setScoreboard(original);}

    boolean options(DisplayLayout.Options options) {
        boolean changed=showTags!=options.nametags();
        showTags=options.nametags();
        if (label!=null && options.below() && below==null) {
            below=board.registerNewObjective("rive_below",Criteria.DUMMY,label);
            below.setDisplaySlot(DisplaySlot.BELOW_NAME);
            changed=true;
        } else if (!options.below() && below!=null) {
            below.unregister();
            below=null;
        }
        return changed;
    }
    void sidebar(DisplayLayout layout,int step,TagResolver values) {
        if (layout==null) {
            if (sidebar!=null) {sidebar.unregister();sidebar=null;lines.clear();title=null;}
            return;
        }
        var heading=layout.title().render(step,values);
        if (sidebar==null) {
            sidebar=board.registerNewObjective("rive",Criteria.DUMMY,heading);
            sidebar.setDisplaySlot(DisplaySlot.SIDEBAR);
        } else if (!heading.equals(title)) sidebar.displayName(heading);
        title=heading;
        while (lines.size()>layout.lines().size()) {
            lines.removeLast();
            sidebar.getScore("~rive~"+lines.size()).resetScore();
        }
        for (int index=0;index<layout.lines().size();index++) {
            var text=layout.lines().get(index).render(step,values);
            boolean added=lines.size()==index;
            if (!added && text.equals(lines.get(index))) continue;
            var score=sidebar.getScore("~rive~"+index);
            if (added) {score.setScore(15-index);lines.add(text);}
            else lines.set(index,text);
            score.customName(text);
        }
    }
    void remove(String key) {
        if (tags) {
            var team=board.getTeam(key);
            if (team!=null) team.unregister();
        }
        if (below!=null) below.getScore(key).resetScore();
    }
    void member(Member data) {
        String key=data.account();
        if (tags) {
            var team=board.getTeam(key);
            boolean add=team==null;
            if (add) team=board.registerNewTeam(key);
            boolean hide=data.alias() || !showTags;
            var visibility=hide?Team.OptionStatus.NEVER:Team.OptionStatus.ALWAYS;
            var prefix=hide?Component.empty():data.prefix();
            var suffix=hide?Component.empty():data.suffix();
            if (team.getOption(Team.Option.NAME_TAG_VISIBILITY)!=visibility)
                team.setOption(Team.Option.NAME_TAG_VISIBILITY,visibility);
            if (!team.prefix().equals(prefix)) team.prefix(prefix);
            if (!team.suffix().equals(suffix)) team.suffix(suffix);
            if (add) team.addEntry(key);
        }
        if (below!=null) {
            var score=below.getScore(key);
            if (data.alias() || tags && !showTags) {
                if (score.isScoreSet()) score.resetScore();
            } else if (!score.isScoreSet() || score.getScore()!=data.metric()) score.setScore(data.metric());
        }
    }
}
