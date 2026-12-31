package dev.rive.paper;

import dev.rive.common.Settings;
import dev.rive.common.Inputs;
import java.io.*;
import java.nio.file.*;
import java.util.concurrent.*;
import java.util.*;
import org.bukkit.configuration.file.YamlConfiguration;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;

final class Config {
    private final RiveCore plugin;
    final YamlConfiguration root, modules;
    final Settings settings;
    final Set<String> protectedIds;
    final Map<String,String> permissions;
    private volatile YamlConfiguration messages;
    private CompletableFuture<YamlConfiguration> pending;
    private final String locale;
    private final Path translations;
    private final String bundledEnglish, previousEnglish;
    Config(RiveCore plugin) {
        this.plugin = plugin;
        Path file=plugin.getDataFolder().toPath().resolve("config.yml");
        if (!Files.exists(file,LinkOption.NOFOLLOW_LINKS)) plugin.saveResource("config.yml",false);
        byte[] source;
        try {
            source=Files.readAllBytes(file);
            root=ConfigUpgrade.parse(source);
        } catch (Exception error) { throw new IllegalStateException("Invalid config.yml",error); }
        locale=root.getString("locale","en_US");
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
        translations=file.getParent().resolve("lang");
        if (!Files.exists(translations.resolve("en_US.yml"))) plugin.saveResource("lang/en_US.yml",false);
        try (var stream=Objects.requireNonNull(plugin.getResource("lang/en_US.yml"))) {
            bundledEnglish=new String(stream.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);
        } catch (IOException error) { throw new IllegalStateException("Missing bundled translations",error); }
        try (var stream=Objects.requireNonNull(plugin.getResource("lang/previous.yml"))) {
            previousEnglish=new String(stream.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);
        } catch (IOException error) {throw new IllegalStateException("previous translations",error);}
        messages=loadMessages();
        try {
            ConfigUpgrade.finish(file,source,root).ifPresent(backup->
                    plugin.getLogger().info("Upgraded config.yml to v2. Previous file saved as "+backup.getFileName()));
        } catch (Exception error) { throw new IllegalStateException("Cannot upgrade config.yml",error); }
    }
    YamlConfiguration load(String name) {
        var file = new File(plugin.getDataFolder(), name + ".yml");
        if (!file.isFile()) plugin.saveResource(name + ".yml", false);
        try {
            var config = new YamlConfiguration();
            config.load(file);
            if (config.getInt("version") != 1) throw new IllegalStateException("Unsupported version " + name);
            if (name.equals("menus")) {
                try (var stream=Objects.requireNonNull(plugin.getResource("menus.yml"))) {
                    var defaults=new YamlConfiguration();
                    defaults.load(new InputStreamReader(stream,java.nio.charset.StandardCharsets.UTF_8));
                    config.setDefaults(defaults);
                }
            }
            return config;
        } catch (Exception e) { throw new IllegalStateException("Invalid file " + name, e); }
    }
    private YamlConfiguration loadMessages() {
        try {
            var bundled=translations(bundledEnglish);
            var defaults=translations(Files.readString(translations.resolve("en_US.yml")));
            upgradeDefaults(defaults,translations(previousEnglish),bundled);
            if (locale.equals("en_US")) return defaults;
            var next=translations(Files.readString(translations.resolve(locale+".yml")));
            next.setDefaults(defaults);
            return next;
        } catch (IOException | org.bukkit.configuration.InvalidConfigurationException error) {
            throw new IllegalArgumentException("invalid",error);
        }
    }
    // Keep local translations, including partial files. Old shipped values inherit the new defaults.
    static void upgradeDefaults(YamlConfiguration local,YamlConfiguration previous,YamlConfiguration bundled) {
        for (String key:previous.getKeys(false))
            if (!key.equals("version") && Objects.equals(local.getString(key),previous.getString(key)))
                local.set(key,null);
        local.setDefaults(bundled);
    }
    static YamlConfiguration translations(String source) throws org.bukkit.configuration.InvalidConfigurationException {
        var next=new YamlConfiguration();
        next.loadFromString(source);
        if (!next.isInt("version") || next.getInt("version")!=1) throw new IllegalArgumentException("version");
        for (var key : next.getKeys(false)) {
            if (key.equals("version")) continue;
            if (!next.isString(key)) throw new IllegalArgumentException("invalid");
            MiniMessage.miniMessage().deserialize(Texts.markup(next.getString(key, "")));
        }
        return next;
    }
    CompletableFuture<YamlConfiguration> prepareMessages() {
        if (pending!=null && !pending.isDone()) throw new IllegalArgumentException("limit");
        var stage=new CompletableFuture<YamlConfiguration>();
        org.bukkit.Bukkit.getScheduler().runTaskAsynchronously(plugin,()->{
            try {stage.complete(loadMessages());}
            catch (RuntimeException failure) {stage.completeExceptionally(failure);}
        });
        pending=stage;
        return stage;
    }
    void activateMessages(YamlConfiguration next) {
        if (pending==null || pending.getNow(null)!=next) throw new IllegalArgumentException("conflict");
        messages=next;
        pending=null;
    }
    Component text(String key,Object value) {return text(key,value,"");}
    Component text(String key,Object value,Object detail) {
        return Texts.render(messages,true,key,value,detail);
    }
    Component fragment(String key,Object value) {return Texts.render(messages,false,key,value,"");}
    Component fragment(String key,Object value,Object detail) {return Texts.render(messages,false,key,value,detail);}
    Component action(String key,String command) {
        return fragment("button-"+key,"").hoverEvent(fragment("hint-"+key,""))
                .clickEvent(net.kyori.adventure.text.event.ClickEvent.runCommand("/rivecore:"+command));
    }
    boolean enabled(String feature) { return feature.equals("core") || modules.getBoolean(feature); }
}
