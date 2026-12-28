package dev.rive.api;

import java.util.*;
import java.util.concurrent.CompletionStage;

public interface PunishmentService {
    record Case(UUID id,UUID player,String kind,String issuer,String reason,long created,long expires,
                String scope,boolean silent,String revokedBy,long revokedAt,String revocation) {
        public boolean active(long now,String server) {
            return revokedAt==0 && created<=now && now<expires && (scope.equals("*") || scope.equals(server));
        }
        public boolean disconnect() { return Set.of("blacklist","ban","ipban","kick").contains(kind); }
        public boolean mute() { return kind.equals("mute") || kind.equals("shadowmute"); }
    }
    CompletionStage<List<Case>> history(UUID player);
    CompletionStage<Optional<Case>> details(UUID id);
}
