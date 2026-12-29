package dev.rive.paper;

import dev.rive.common.Inputs;
import java.util.*;
import java.util.function.Predicate;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.configuration.ConfigurationSection;

final class TagCatalog {
    record Tag(String id,String category,Component display) {
        String permission() {return "rivecore.tag."+id;}
    }
    private final Map<String,Tag> tags=new TreeMap<>();

    TagCatalog(ConfigurationSection entries) {
        if (entries==null) return;
        for (String id:entries.getKeys(false)) {
            if (!id.equals(Inputs.name(id)) || Set.of("off","preview").contains(id)) throw new IllegalArgumentException("tag id");
            String category=entries.getString(id+".category","");
            String path=entries.isConfigurationSection(id)?id+".display":id;
            if (!entries.isString(path)) throw new IllegalArgumentException("tag display");
            var component=MiniMessage.miniMessage().deserialize(Inputs.text(entries.getString(path,"")));
            tags.put(id,new Tag(id,category.isEmpty()?"":Inputs.text(category),component));
        }
    }
    Collection<Tag> all() {return tags.values();}
    List<Tag> available(Predicate<String> allowed) {
        return tags.values().stream().filter(tag->allowed.test(tag.permission())).toList();
    }
    Tag get(String id,Predicate<String> allowed) {
        var tag=tags.get(id);
        return tag!=null && allowed.test(tag.permission())?tag:null;
    }
    Map<String,List<Tag>> groups(Predicate<String> allowed) {
        var result=new TreeMap<String,List<Tag>>();
        for (var tag:available(allowed)) result.computeIfAbsent(tag.category(),ignored->new ArrayList<>()).add(tag);
        return result;
    }
}
