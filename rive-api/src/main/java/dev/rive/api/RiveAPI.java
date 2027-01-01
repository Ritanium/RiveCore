package dev.rive.api;

import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

public interface RiveAPI {
    record Change(UUID correlation, String action, String subject, long timestamp, String server) {}
    ProfileService profiles();
    /** Immutable local server context, available on any thread. */
    Map<String,String> serverContext();
    /**
     * Local commits and observed lifecycle changes on a background worker. Close on disable.
     * Observation actions include profile.load, vanish.enable, vanish.disable, network.online,
     * network.offline, grant.expire and punish.expire. Expiry uses the grant or case ID as
     * correlation and its end time as timestamp. Delivery is best effort and unordered.
     */
    AutoCloseable subscribe(Consumer<Change> listener);
}
