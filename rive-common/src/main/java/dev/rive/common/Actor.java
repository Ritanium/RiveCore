package dev.rive.common;

import java.util.UUID;

public record Actor(String id, String name) {
    public static final Actor CONSOLE = new Actor("console", "console");
    public Actor {
        if (!id.equals("console")) UUID.fromString(id);
        if (name == null || name.length() > 64) throw new IllegalArgumentException("actor");
    }
    public boolean console() { return id.equals("console"); }
}
