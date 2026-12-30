package dev.rive.paper;

import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.*;
import org.bukkit.configuration.ConfigurationSection;

/** Layers are evaluated at startup, including the original flat world line lists. */
record DisplayLayout(Frame title,List<Frame> lines,Frame header,Frame footer) {
    record Frame(List<String> variants) {
        Frame(String value) {this(List.of(value.split("\\|",-1)));}
        Component render(int step,TagResolver tags) {
            return MiniMessage.miniMessage().deserialize(variants.get(Math.floorMod(step,variants.size())),tags);
        }
    }
    record Options(boolean sidebar,boolean tablist,boolean nametags,boolean below) {
        static final List<String> KEYS=List.of("sidebar","tablist","nametags","below-name");
        static final String DEFAULT="true";
        static Options read(Map<String,String> saved) {
            return new Options(on(saved,"sidebar"),on(saved,"tablist"),on(saved,"nametags"),on(saved,"below-name"));
        }
        static boolean on(Map<String,String> saved,String key) {return Boolean.parseBoolean(saved.getOrDefault(key,DEFAULT));}
        enum Change {
            ON, OFF, TOGGLE;
            String apply(String previous) {
                return switch (this) {
                    case ON -> "true";
                    case OFF -> "false";
                    case TOGGLE -> Boolean.toString(!Boolean.parseBoolean(previous));
                };
            }
        }
        static Change change(String key,String value) {
            if (!KEYS.contains(key)) throw new IllegalArgumentException("usage");
            return switch (value) {
                case "on" -> Change.ON;
                case "off" -> Change.OFF;
                case "toggle" -> Change.TOGGLE;
                default -> throw new IllegalArgumentException("usage");
            };
        }
    }
    record Templates(DisplayLayout fallback,Map<String,DisplayLayout> worlds) {
        DisplayLayout forWorld(String name) {return worlds.getOrDefault(name,fallback);}
    }
    static Templates load(ConfigurationSection cfg,String server) {
        var empty=new Frame("");
        var root=new DisplayLayout(empty,List.of(),empty,empty).overlay(cfg);
        var local=cfg.getConfigurationSection("servers."+server);
        var base=local==null?root:root.overlay(local);
        var layouts=new HashMap<String,DisplayLayout>();
        overlayWorlds(layouts,base,cfg.getConfigurationSection("worlds"));
        if (local!=null) overlayWorlds(layouts,base,local.getConfigurationSection("worlds"));
        return new Templates(base,Map.copyOf(layouts));
    }
    private static void overlayWorlds(Map<String,DisplayLayout> layouts,DisplayLayout base,ConfigurationSection worlds) {
        if (worlds==null) return;
        worlds.getValues(false).forEach((key,value)->{
            var parent=layouts.getOrDefault(key,base);
            if (value instanceof ConfigurationSection section) layouts.put(key,parent.overlay(section));
            else if (value instanceof List<?> lines) layouts.put(key,new DisplayLayout(parent.title,parse(lines),parent.header,parent.footer));
            else throw new IllegalArgumentException("worlds."+key);
        });
    }
    private static List<Frame> parse(List<?> lines) {
        if (lines.size()>15 || lines.stream().anyMatch(item->!(item instanceof String)))
            throw new IllegalArgumentException("scoreboard lines");
        return lines.stream().map(item->new Frame((String)item)).toList();
    }
    private static Frame field(ConfigurationSection cfg,String key,Frame fallback) {
        if (!cfg.contains(key)) return fallback;
        if (!cfg.isString(key)) throw new IllegalArgumentException("scoreboard "+key);
        return new Frame(cfg.getString(key,""));
    }
    private DisplayLayout overlay(ConfigurationSection cfg) {
        var content=cfg.contains("lines")?parse(Objects.requireNonNull(cfg.getList("lines"))):lines;
        return new DisplayLayout(field(cfg,"title",title),content,field(cfg,"header",header),field(cfg,"footer",footer));
    }
}
