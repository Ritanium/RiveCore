package dev.rive.paper;

import dev.rive.common.Settings;
import dev.rive.common.Inputs;
import java.io.*;
import java.util.*;
import org.bukkit.configuration.file.YamlConfiguration;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;

final class Config {
    private final RiveCore plugin;
    final YamlConfiguration root, modules;
    final Settings settings;
    final Set<String> protectedIds;
    final Map<String,String> permissions;
    private volatile YamlConfiguration messages;
    Config(RiveCore plugin) {
        this.plugin = plugin;
        root = load("config");
        modules = load("modules");
        var sql = load("database");
        var env = System.getenv();
        settings = new Settings(root.getString("server", ""),
                env.getOrDefault("RIVE_JDBC_URL", "jdbc:sqlite:" + new File(plugin.getDataFolder(), "core.db")),
                env.getOrDefault("RIVE_DB_USER", ""), env.getOrDefault("RIVE_DB_PASSWORD", ""), sql.getInt("workers"));
        for (var key : modules.getKeys(false))
            if (!key.equals("version") && !modules.isBoolean(key)) throw new IllegalArgumentException("modules." + key);
        if (root.contains("protected") && !root.isList("protected")) throw new IllegalArgumentException("protected");
        protectedIds = Inputs.protectedIds(root.getList("protected", List.of()));
        var overrides = new TreeMap<String,String>();
        if (root.contains("permissions")) {
            var section = root.getConfigurationSection("permissions");
            if (section==null) throw new IllegalArgumentException("permissions");
            section.getValues(false).forEach((label,value)->overrides.put(label,Inputs.commandNode(value)));
        }
        permissions = Map.copyOf(overrides);
        reload();
    }
    YamlConfiguration load(String name) {
        var file = new File(plugin.getDataFolder(), name + ".yml");
        if (!file.isFile()) plugin.saveResource(name + ".yml", false);
        try {
            var config = new YamlConfiguration();
            config.load(file);
            if (config.getInt("version") != 1) throw new IllegalStateException("Unsupported version " + name);
            if (name.equals("lang/en_US")) {
                // Fill keys added since the last installation without replacing custom translations.
                try (var reader = new InputStreamReader(Objects.requireNonNull(plugin.getResource(name + ".yml")),
                        java.nio.charset.StandardCharsets.UTF_8)) {
                    var bundled = new YamlConfiguration();
                    bundled.load(reader);
                    config.setDefaults(bundled);
                }
            }
            return config;
        } catch (Exception e) { throw new IllegalStateException("Invalid file " + name, e); }
    }
    void reload() {
        var defaults = load("lang/en_US");
        String locale = root.getString("locale", "en_US");
        if (!locale.matches("[A-Za-z_]+")) throw new IllegalArgumentException("locale");
        var next = locale.equals("en_US") ? defaults : load("lang/" + locale);
        if (next != defaults) next.setDefaults(defaults);
        for (var key : next.getKeys(false))
            if (!key.equals("version")) MiniMessage.miniMessage().deserialize(next.getString(key, ""));
        messages = next;
    }
    Component text(String key, Object value) {
        var lang = messages;
        // An explicit default passed to getString(path, default) bypasses Bukkit's bundled defaults.
        String prefix=Objects.toString(lang.getString("prefix"),"");
        String template=Objects.toString(lang.getString(key),"<red>"+key);
        return MiniMessage.miniMessage().deserialize(prefix+template,
                Placeholder.unparsed("value", String.valueOf(value)));
    }
    boolean enabled(String feature) { return feature.equals("core") || modules.getBoolean(feature); }
}
