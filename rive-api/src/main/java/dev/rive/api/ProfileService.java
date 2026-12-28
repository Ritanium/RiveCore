package dev.rive.api;

import java.util.*;
import java.util.concurrent.CompletionStage;

public interface ProfileService {
    record Profile(UUID id, String name, long firstJoin, long lastSeen, long playedMillis) {}
    CompletionStage<Optional<Profile>> find(UUID id);
    CompletionStage<Optional<Profile>> lookup(String nameOrUuid);
}
