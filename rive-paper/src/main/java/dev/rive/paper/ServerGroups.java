package dev.rive.paper;

import dev.rive.api.NetworkService.Server;
import dev.rive.common.Inputs;
import java.util.*;
import org.bukkit.configuration.ConfigurationSection;

/** Groups can narrow the configured Velocity destination list, never enlarge it. */
final class ServerGroups {
    private final Set<String> servers;
    private final Map<String,Set<String>> groups=new TreeMap<>();
    ServerGroups(ConfigurationSection config) {
        servers=names(config,"servers");
        if (!config.contains("groups")) return;
        var definitions=config.getConfigurationSection("groups");
        if (definitions==null) throw new IllegalArgumentException("groups");
        for (String key:definitions.getKeys(false)) {
            var members=names(definitions,key);
            if (members.isEmpty() || !servers.containsAll(members) || groups.put("#"+Inputs.name(key),members)!=null)
                throw new IllegalArgumentException("groups");
        }
    }
    private static Set<String> names(ConfigurationSection config,String key) {
        var values=config.getList(key);
        if (values==null) throw new IllegalArgumentException("servers");
        var names=new TreeSet<String>();
        for (var value:values)
            if (!(value instanceof String text) || !names.add(Inputs.name(text))) throw new IllegalArgumentException("servers");
        return Collections.unmodifiableSet(names);
    }
    List<String> choices(String exclude) {
        var result=new ArrayList<>(servers);
        result.remove(exclude);
        groups.forEach((name,members)->{
            if (members.stream().anyMatch(id->!id.equals(exclude))) result.add(name);
        });
        return List.copyOf(result);
    }
    Set<String> members(String selector) {
        if (selector.startsWith("#")) {
            var group=groups.get("#"+Inputs.name(selector.substring(1)));
            if (group!=null) return group;
        } else {
            String id=Inputs.name(selector);
            if (servers.contains(id)) return Set.of(id);
        }
        throw new IllegalArgumentException("server-unknown");
    }
    String select(String selector,String source,List<Server> live) {
        var allowed=members(selector);
        if (!selector.startsWith("#")) {
            String direct=allowed.iterator().next();
            if (direct.equals(source)) throw new IllegalArgumentException("server-here");
            return direct;
        }
        return live.stream().filter(s->!s.id().equals(source) && allowed.contains(s.id())
                        && s.online()>=0 && s.online()<s.capacity())
                .min(Comparator.comparingDouble((Server s)->(double)s.online()/s.capacity())
                        .thenComparing(Server::id))
                .map(Server::id).orElseThrow(()->new IllegalArgumentException("server-unavailable"));
    }
}
