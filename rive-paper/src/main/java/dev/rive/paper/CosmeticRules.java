package dev.rive.paper;

import dev.rive.common.Inputs;
import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Particle;
import org.bukkit.configuration.ConfigurationSection;

record CosmeticRules(Map<String,Particle> effects,int interval,int killDelay,int shotDelay,
                     int radius,String sound,String killMessage,List<Component> frames,int frameTicks,int pauseTicks) {
    static CosmeticRules read(ConfigurationSection cfg) {
        var options=new TreeMap<String,Particle>();
        if (cfg.getBoolean("particles",true) || cfg.getBoolean("kills") || cfg.getBoolean("projectiles")) {
            for (String key:cfg.getStringList("effects")) {
                var effect=Particle.valueOf(key);
                if (effect.getDataType()!=Void.class) throw new IllegalArgumentException("particle needs extra data");
                options.put(key,effect);
            }
        }
        int interval=Math.max(10,number(cfg,"cooldown-ticks",20,1,72000));
        String sound=cfg.getString("join-sound","");
        if (!sound.isEmpty() && !sound.matches("(?:[a-z0-9._-]+:)?[a-z0-9._/-]{1,128}")) throw new IllegalArgumentException("join-sound");
        String message=cfg.getString("kill-message","");
        var frames=cfg.getStringList("announcements.frames");
        if (frames.size()>120) throw new IllegalArgumentException("announcements");
        return new CosmeticRules(Collections.unmodifiableMap(options),interval,
                number(cfg,"kill-cooldown-ticks",interval,1,72000),number(cfg,"projectile-cooldown-ticks",interval,1,72000),
                number(cfg,"range",24,1,64),sound,message,frames.stream().map(Inputs::text)
                        .map(text->MiniMessage.miniMessage().deserialize(text)).toList(),
                number(cfg,"announcements.frame-ticks",20,5,1200),number(cfg,"announcements.pause-ticks",1200,0,72000));
    }
    private static int number(ConfigurationSection cfg,String path,int fallback,int min,int max) {
        if (cfg.contains(path) && !cfg.isInt(path)) throw new IllegalArgumentException(path);
        int value=cfg.getInt(path,fallback);
        if (value<min || value>max) throw new IllegalArgumentException(path);
        return value;
    }

    static final class Cooldown {
        private final Map<UUID,Integer> last=new HashMap<>();
        boolean claim(UUID id,int tick,int delay) {
            var previous=last.get(id);
            if (previous!=null && Integer.compareUnsigned(tick-previous,delay)<0) return false;
            last.put(id,tick);
            return true;
        }
        void clear(UUID id) {last.remove(id);}
    }
}
