package dev.rive.common;

import java.util.Locale;
import java.util.Set;

public record Settings(String server, String jdbc, String user, String password, int workers) {
    public Settings {
        if (!server.matches("[a-z0-9_-]{1,48}") || workers < 1 || workers > 32)
            throw new IllegalArgumentException("config");
        String[] parts = jdbc.split(":", 3);
        if (parts.length != 3 || !parts[0].equals("jdbc")
                || !Set.of("sqlite", "mysql", "mariadb", "postgresql").contains(parts[1])
                || jdbc.toLowerCase(Locale.ROOT).contains("password="))
            throw new IllegalArgumentException("jdbc");
    }
    public boolean local() { return jdbc.startsWith("jdbc:sqlite:"); }
    public String driver() {
        return switch (jdbc.split(":")[1]) {
            case "sqlite" -> "org.sqlite.JDBC";
            case "postgresql" -> "org.postgresql.Driver";
            case "mariadb" -> "org.mariadb.jdbc.Driver";
            default -> "com.mysql.cj.jdbc.Driver";
        };
    }
    @Override public String toString() { return server + " (" + driver() + ")"; }
}
