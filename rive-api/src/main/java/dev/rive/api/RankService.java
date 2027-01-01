package dev.rive.api;

import java.util.*;
import java.util.concurrent.CompletionStage;

/** Immutable rank definitions and the primary rank for a contextual policy snapshot. */
public interface RankService {
    record Definition(String id,int weight,String prefix,String suffix,String color,Set<String> parents,Map<String,String> metadata) {
        public Definition(String id,int weight,String prefix,String suffix,String color,Set<String> parents) {
            this(id,weight,prefix,suffix,color,parents,Map.of());
        }
        public Definition { parents=Set.copyOf(parents); metadata=Map.copyOf(metadata); }
        public String displayName() { return metadata.getOrDefault("display_name",id); }
        public boolean hidden() { return "true".equals(metadata.get("hidden")); }
        public boolean staff() { return "true".equals(metadata.get("staff")); }
        public boolean donor() { return "true".equals(metadata.get("donor")); }
    }
    /** All definitions, including hidden ranks, ordered by descending weight then ID. */
    CompletionStage<List<Definition>> ranks();
    /** True primary, including hidden ranks. Never use this to format public names. */
    CompletionStage<Definition> primary(UUID player,Map<String,String> context);
    /** Highest visible contextual rank. Missing data loads asynchronously, including for offline UUIDs. */
    CompletionStage<Definition> presentation(UUID player,Map<String,String> context);
    /** Memory only. Empty means that no usable snapshot exists. May include hidden ranks. */
    Optional<Definition> cachedPrimary(UUID player,Map<String,String> context);
    /** Memory only. A visible rank with an empty prefix is a hit. */
    Optional<Definition> cachedPresentation(UUID player,Map<String,String> context);
    /** Immutable, deduplicated visible ranks. Up to 10,000 inputs. A failed lookup fails the batch. */
    CompletionStage<Map<UUID,Definition>> presentations(Collection<UUID> players,Map<String,String> context);
}
