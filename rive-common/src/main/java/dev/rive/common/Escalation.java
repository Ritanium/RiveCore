package dev.rive.common;

import java.util.*;

/** One configured action per occurrence. The final action repeats within the rolling window. */
public record Escalation(String key,String reason,long window,List<Step> steps) {
    public record Step(String kind,String duration) {
        public Step {
            switch (kind) {
                case "warn","kick" -> {
                    if (!duration.isEmpty()) throw new IllegalArgumentException("duration");
                }
                case "ban","mute","restrict","shadowmute" -> Inputs.until(duration,0);
                default -> throw new IllegalArgumentException("invalid");
            }
        }
        public static Step parse(String text) {
            String[] parts=Inputs.text(text).strip().split("\\s+",2);
            return new Step(parts[0],parts.length==1 ? "" : parts[1]);
        }
    }
    public Escalation {
        if (!Inputs.name(key).equals(key) || window<1000 || window>31536000000L)
            throw new IllegalArgumentException("invalid");
        Inputs.text(reason);
        steps=List.copyOf(steps);
        if (steps.isEmpty() || steps.size()>16) throw new IllegalArgumentException("invalid");
    }
    public String permission() { return "rivecore.punishment.escalate."+key; }
}
