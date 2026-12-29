package dev.rive.paper;

import java.util.*;
import org.bukkit.configuration.ConfigurationSection;

/** Main-thread preferences. The silent list is available before permissions finish loading. */
final class StaffAlerts {
    private final Set<UUID> silent;
    private final Set<UUID> muted=new HashSet<>();

    StaffAlerts(ConfigurationSection cfg) {
        var configured=cfg.getList("silent-players",List.of());
        if (cfg.contains("silent-players") && !cfg.isList("silent-players")) throw new IllegalArgumentException("silent-players");
        var ids=new HashSet<UUID>();
        for (var item:Objects.requireNonNull(configured)) {
            if (!(item instanceof String value)) throw new IllegalArgumentException("silent-players");
            var id=UUID.fromString(value);
            if (!id.toString().equalsIgnoreCase(value) || !ids.add(id)) throw new IllegalArgumentException("silent-players");
        }
        silent=Set.copyOf(ids);
    }

    boolean silent(UUID id) {return silent.contains(id);}
    boolean enabled(UUID id) {return !muted.contains(id);}
    boolean toggle(UUID id) {
        if (!muted.add(id)) muted.remove(id);
        return enabled(id);
    }
    void leave(UUID id) {muted.remove(id);}
    boolean receives(UUID viewer,UUID subject,boolean hidden,boolean canSeeHidden) {
        return enabled(viewer) && (viewer.equals(subject) || canSeeHidden || !hidden && !silent(subject));
    }
}
