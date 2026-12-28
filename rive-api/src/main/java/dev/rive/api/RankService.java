package dev.rive.api;

import java.util.*;
import java.util.concurrent.CompletionStage;

/** Immutable rank definitions and the primary rank for a contextual policy snapshot. */
public interface RankService {
    record Definition(String id,int weight,String prefix,String suffix,String color,Set<String> parents) {
        public Definition { parents=Set.copyOf(parents); }
    }
    CompletionStage<List<Definition>> ranks();
    CompletionStage<Definition> primary(UUID player,Map<String,String> context);
}
