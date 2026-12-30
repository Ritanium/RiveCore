package dev.rive.paper;

import dev.rive.storage.ProfileRetention;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

/** The root config has its own schema. Modules and translations version independently. */
final class ConfigUpgrade {
    private ConfigUpgrade() { throw new AssertionError(); }

    static YamlConfiguration parse(byte[] source) throws InvalidConfigurationException {
        var yaml=new YamlConfiguration();
        String text=new String(source,StandardCharsets.UTF_8);
        if (!Arrays.equals(source,text.getBytes(StandardCharsets.UTF_8))) throw new IllegalArgumentException("encoding");
        yaml.loadFromString(text);
        if (!yaml.isInt("version") || !Set.of(1,2).contains(yaml.getInt("version")))
            throw new IllegalArgumentException("version");
        if (!yaml.isString("server") || !yaml.getString("server","").matches("[a-z0-9_-]{1,48}"))
            throw new IllegalArgumentException("server");
        if (yaml.contains("locale") && (!yaml.isString("locale") || !yaml.getString("locale","").matches("[A-Za-z_]+")))
            throw new IllegalArgumentException("locale");
        if ((yaml.getInt("version")==2 || yaml.contains("generate-reference")) && !yaml.isBoolean("generate-reference"))
            throw new IllegalArgumentException("generate-reference");
        if (yaml.contains("profile-history")) {
            var history=yaml.getConfigurationSection("profile-history");
            if (history==null) throw new IllegalArgumentException("profile-history");
            for (var key:history.getKeys(false)) {
                boolean valid=switch (key) {
                    case "names","sessions" -> history.isBoolean(key);
                    case "name-retention-days","session-retention-days" -> history.isInt(key)
                            && history.getInt(key)>=0 && history.getInt(key)<=ProfileRetention.MAX_DAYS;
                    default -> false;
                };
                if (!valid) throw new IllegalArgumentException("profile-history."+key);
            }
        }
        if (yaml.contains("disabled-commands")) labels(yaml.get("disabled-commands"));
        for (String section:List.of("aliases","usage")) {
            if (!yaml.contains(section)) continue;
            var entries=yaml.getConfigurationSection(section);
            if (entries==null) throw new IllegalArgumentException(section);
            entries.getValues(false).forEach((label,value)->{
                if (section.equals("aliases")) labels(value);
                else if (!(value instanceof String usage) || usage.isBlank() || usage.chars().anyMatch(Character::isISOControl))
                    throw new IllegalArgumentException("usage");
            });
        }
        return yaml;
    }

    private static void labels(Object raw) {
        if (!(raw instanceof List<?> list) || list.stream().anyMatch(v->
                !(v instanceof String name) || name.isEmpty() || name.chars().anyMatch(ch->Character.isWhitespace(ch) || Character.isISOControl(ch) || ch==':')))
            throw new IllegalArgumentException("command");
    }

    /** Invoke only after validating the complete input, including protected IDs and permission overrides. */
    static Optional<Path> finish(Path path,byte[] source,YamlConfiguration root) throws IOException,InvalidConfigurationException {
        if (root.getInt("version")==2) return Optional.empty();
        if (!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)) throw new IOException("Unsafe config path");
        if (!root.contains("generate-reference")) {
            root.set("generate-reference",true);
            root.setComments("generate-reference",List.of("Generate REFERENCE.md at Paper command registration."));
        }
        root.set("version",2);
        byte[] upgraded=root.saveToString().getBytes(StandardCharsets.UTF_8);
        var check=parse(upgraded);
        if (!check.getKeys(true).equals(root.getKeys(true))) throw new IOException("Changed YAML keys");
        for (var key:root.getKeys(true))
            if (!root.isConfigurationSection(key) && !Objects.equals(root.get(key),check.get(key)))
                throw new IOException("Changed YAML value");
        Path folder=path.toAbsolutePath().getParent();
        Path draft=Files.createTempFile(folder,"config-v2-",".tmp");
        try {
            Files.write(draft,upgraded);
            if (!Arrays.equals(source,Files.readAllBytes(path))) throw new IOException("Configuration changed during upgrade");
            Path backup=Files.createTempFile(folder,"config-v1-",".bak");
            Files.write(backup,source);
            if (Files.mismatch(path,backup)!=-1) throw new IOException("Backup differs from source");
            Files.move(draft,path,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            return Optional.of(backup);
        } finally {
            Files.deleteIfExists(draft);
        }
    }
}
