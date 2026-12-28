package dev.rive.api;

import java.util.UUID;
import java.util.function.Consumer;

public interface RiveAPI {
    record Change(UUID correlation, String action, String subject, long timestamp, String server) {}
    ProfileService profiles();
    /** Notifications after commit on a background worker. Close the subscription on disable. */
    AutoCloseable subscribe(Consumer<Change> listener);
}
