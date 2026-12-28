package dev.rive.api;

import java.util.*;

/** Returns the active tag as plain text. Empty if absent, hidden or unavailable. */
public interface TagService {
    Optional<String> tag(UUID player);
}
