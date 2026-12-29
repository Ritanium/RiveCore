package dev.rive.paper;

import com.destroystokyo.paper.profile.PlayerProfile;
import com.destroystokyo.paper.profile.ProfileProperty;
import dev.rive.common.Inputs;
import java.net.*;
import java.util.*;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.profile.PlayerTextures.SkinModel;

/** Operator-provided texture identifiers only. No player-supplied URLs or network requests. */
final class SkinCatalog {
    record Skin(URL url,SkinModel model) {}
    private record Applied(String key,List<ProfileProperty> original,List<ProfileProperty> applied) {}
    private final Map<String,Skin> options=new TreeMap<>();
    private final Map<UUID,Applied> active=new HashMap<>();

    SkinCatalog(ConfigurationSection skins) {
        if (skins==null) return;
        for (String key:skins.getKeys(false)) {
            if (key.equals("off") || !Inputs.name(key).equals(key)) throw new IllegalArgumentException("skin key");
            var section=Objects.requireNonNull(skins.getConfigurationSection(key));
            String hash=section.getString("hash","");
            if (!hash.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("skin hash");
            var model=SkinModel.valueOf(section.getString("model","classic").toUpperCase(Locale.ROOT));
            try {options.put(key,new Skin(URI.create("https://textures.minecraft.net/texture/"+hash).toURL(),model));}
            catch (MalformedURLException ex) {throw new IllegalArgumentException("skin hash",ex);}
        }
    }
    Set<String> keys() {return Collections.unmodifiableSet(options.keySet());}
    String current(UUID id) {
        var applied=active.get(id);
        return applied==null?null:applied.key();
    }
    void leave(UUID id) {active.remove(id);}
    private static List<ProfileProperty> textures(PlayerProfile profile) {
        return profile.getProperties().stream().filter(p->p.getName().equals("textures")).toList();
    }
    void apply(Player player,String key) {
        UUID id=player.getUniqueId();
        var old=active.get(id);
        if (old==null && key.equals("off")) return;
        var profile=player.getPlayerProfile();
        var current=textures(profile);
        if (old!=null && !old.applied().equals(current)) {
            // Another plugin replaced our selection. Relinquish ownership.
            active.remove(id);
            old=null;
        }
        if (key.equals("off")) {
            if (old==null) return;
            profile.removeProperty("textures");
            profile.setProperties(old.original());
            player.setPlayerProfile(profile);
            active.remove(id);
        } else {
            var option=Objects.requireNonNull(options.get(key));
            var texture=profile.getTextures();
            texture.setSkin(option.url(),option.model());
            profile.setTextures(texture);
            player.setPlayerProfile(profile);
            active.put(id,new Applied(key,old==null?current:old.original(),textures(player.getPlayerProfile())));
        }
    }
}
