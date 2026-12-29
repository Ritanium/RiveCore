package dev.rive.common;

import java.util.*;

/** Ordered, explicit membership. An inherited rank never counts as a direct grant on a track. */
public record RankTrack(String id,List<String> ranks) {
    public RankTrack {
        id=Inputs.name(id);
        ranks=ranks.stream().map(Inputs::name).toList();
        if (ranks.isEmpty() || ranks.contains("default") || new HashSet<>(ranks).size()!=ranks.size())
            throw new IllegalArgumentException("track");
    }
    public String permission() {return "rivecore.grant.track."+id;}
    public Optional<String> step(Optional<String> current,boolean promote) {
        int index=current.map(ranks::indexOf).orElse(-1);
        if (current.isPresent() && index<0) throw new IllegalArgumentException("track");
        int destination=index+(promote?1:-1);
        if (destination< -1 || destination>=ranks.size()) throw new IllegalArgumentException("track-end");
        return destination<0?Optional.empty():Optional.of(ranks.get(destination));
    }
}
