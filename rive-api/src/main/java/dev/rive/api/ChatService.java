package dev.rive.api;

import java.util.*;

/** A cached, local view. Offline, hidden and loading players have no snapshot. */
public interface ChatService {
    record Appearance(String displayName,String channel,String color) {}
    Optional<Appearance> appearance(UUID player);
}
