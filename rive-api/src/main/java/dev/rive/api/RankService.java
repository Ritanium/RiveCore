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
    CompletionStage<List<Definition>> ranks();
    CompletionStage<Definition> primary(UUID player,Map<String,String> context);
}
