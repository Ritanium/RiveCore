package dev.rive.api;

import java.util.*;
import java.util.concurrent.CompletionStage;

/** Read-only grant history. Staff data is intended for trusted server plugins. */
public interface GrantService {
    record Assignment(UUID id,UUID player,String rank,String issuer,String reason,long created,
                      long starts,long ends,String scope,String revokedBy,long revokedAt) {
        public boolean active(long now,String server) {
            return revokedAt==0 && starts<=now && now<ends && (scope.equals("*") || scope.equals(server));
        }
    }
    /** Returns up to 50 grants, most recent first. */
    CompletionStage<List<Assignment>> historyOfGrants(UUID player);
    CompletionStage<Optional<Assignment>> grant(UUID id);
}
