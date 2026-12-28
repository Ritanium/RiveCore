package dev.rive.api;

import java.util.*;
import java.util.concurrent.CompletionStage;

public interface PermissionService {
    enum Decision { ALLOW, DENY, UNSET }
    record Result(Decision value, String source, String pattern, long validUntil) {
        public boolean allowed() { return value == Decision.ALLOW; }
    }
    CompletionStage<Result> check(UUID player, String node, Map<String,String> context);
}
