package dev.rive.paper;

import static dev.rive.common.Inputs.*;
import dev.rive.storage.Database.Delta;
import dev.rive.storage.CommandUses.Rule;
import dev.rive.storage.Ledger;
import java.util.*;
import java.util.concurrent.*;
import net.kyori.adventure.text.Component;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.*;
import org.bukkit.potion.PotionEffect;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;

final class Utilities implements Listener {
    private final RiveCore app;
    private final Map<String,Rule> rules;
    private final YamlConfiguration config;
    private final Set<UUID> god=new HashSet<>(), afk=new HashSet<>();
    private static final Map<String,GameMode> MODES=Map.of("gmc",GameMode.CREATIVE,"gms",GameMode.SURVIVAL,
            "gma",GameMode.ADVENTURE,"gmsp",GameMode.SPECTATOR);
    private static final Map<String,MenuType.Typed<?,?>> BENCH=Map.of("workbench",MenuType.CRAFTING,
            "anvil",MenuType.ANVIL,"grindstone",MenuType.GRINDSTONE,"smithing",MenuType.SMITHING,
            "loom",MenuType.LOOM,"cartographytable",MenuType.CARTOGRAPHY_TABLE,"stonecutter",MenuType.STONECUTTER);
    Utilities(RiveCore app) {
        this.app=app;
        config=app.cfg.load("essentials");
        Bukkit.getPluginManager().registerEvents(this,app);
        var r=app.routes;
        var eligible=new HashSet<>(BENCH.keySet());
        r.secondary("rivecore.bypass.cooldown","Bypass configured utility cooldowns");
        for (var mode:MODES.values())
            r.secondary("rivecore.command.gamemode."+mode.name().toLowerCase(Locale.ROOT),"Choose this game mode");
        for (String key:List.of("fly","god","feed","heal","extinguish","repair","repairall","hat","clearinventory",
                "enderchest","invsee","gamemode","gmc","gms","gma","gmsp","speed","walkspeed","flyspeed","ping","give","effect")) {
            String usage=switch (key) {
                case "give" -> "<player> <material> [count]";
                case "effect" -> "<player> <effect> [seconds] [level]";
                case "gamemode" -> "<mode> [player]";
                case "speed","walkspeed","flyspeed" -> "<0-10> [player]";
                default -> "[player]";
            };
            if (!key.equals("ping")) eligible.add(key);
            r.secondary("rivecore.command."+key+".others","/"+key+" for another player");
            r.add("essentials",key,"command."+key,usage,this::target,c -> {
                if (key.equals("gamemode") && c.args.length<=1)
                    return MODES.values().stream().map(v->v.name().toLowerCase(Locale.ROOT)).filter(v->c.can("rivecore.command.gamemode."+v)).toList();
                if (key.equals("give") && c.args.length==2) return materials();
                return c.can("rivecore.command."+key+".others") ? c.names() : List.of();
            });
        }
        for (String key:BENCH.keySet()) r.add("essentials",key,"command."+key,"",c -> {
            var p=c.player();
            perform(c,p,false,() -> {
                var builder=BENCH.get(key).builder();
                builder.validator(who -> who==p);
                var view=builder.build(p);
                p.openInventory(view);
                if (p.getOpenInventory()!=view) throw new IllegalArgumentException("conflict");
            });
        },c -> List.of());
        for (String key:List.of("suicide","near","enchant","item","more","skull","itemname","itemlore","potion",
                "time","day","night","weather","sun","rain","thunder","difficulty","gamerule","setworldspawn","mobkill",
                "lightning","fireball","tree","tps","mspt","ram","uptime","serverinfo","list","afk","gc","restart","shutdown",
                "whitelist","sudo","kit","kits","createkit","deletekit")) {
            String usage=switch (key) {
                case "kit","createkit","deletekit","skull","time","weather","difficulty","whitelist" -> "<value>";
                case "sudo" -> "<player> <command>";
                case "item" -> "<material> [count]";
                case "itemname","itemlore" -> "<text>";
                case "potion" -> "<effect> [seconds] [level]";
                case "gamerule" -> "<rule> <value>";
                case "enchant" -> "<enchantment> [level]";
                default -> "";
            };
            if (!Set.of("tps","mspt","uptime","ram","serverinfo","list","gc","restart","shutdown","whitelist",
                    "sudo","kit","kits","createkit","deletekit").contains(key)) eligible.add(key);
            r.add("essentials",key,"command."+key,usage,this::other,c -> switch(key) {
                case "item" -> materials();
                case "weather" -> List.of("sun","rain","thunder");
                case "difficulty" -> List.of("peaceful","easy","normal","hard");
                case "whitelist" -> List.of("on","off","list");
                default -> List.of();
            });
        }
        rules=UtilityActions.rules(config,eligible,app.economy==null?null:app.economy.ledger,
                app.economy==null?"":app.economy.base);
    }

    private void perform(Routes.Call c,Player target,boolean audit,Runnable action) {
        var rule=rules.get(c.label());
        if (rule==null || !(c.sender instanceof Player sender)) {
            if (audit) c.intent(target,action);
            else action.run();
            return;
        }
        boolean bypass=c.can("rivecore.bypass.cooldown");
        c.await(app.utilities.run(c.actor(),target.getUniqueId(),c.label(),c.entry.node(),rule,bypass,() -> {
            if (!app.ready || !sender.isOnline() || !target.isOnline() || target.isDead() || !c.visible(target)
                    || Bukkit.getPlayer(sender.getUniqueId())!=sender || Bukkit.getPlayer(target.getUniqueId())!=target)
                throw new IllegalArgumentException("unavailable");
            c.require(c.entry.node());
            if (bypass) c.require("rivecore.bypass.cooldown");
            if (rule.external()) {
                if (!Bukkit.getPluginManager().isPluginEnabled("Vault")) throw new IllegalArgumentException("unavailable");
                VaultPayments.perform(sender,rule,action);
            } else action.run();
        }),ignored -> {
            if (rule.cost()>0) c.say("command-paid",Ledger.format(rule.cost())+" "+(rule.external()?rule.vaultProvider():rule.currency()));
        });
    }

    private static List<String> materials() {
        return Arrays.stream(Material.values()).filter(Material::isItem).map(Material::name).toList();
    }
    @EventHandler public void hurt(EntityDamageEvent e) {
        if (god.contains(e.getEntity().getUniqueId())) e.setCancelled(true);
    }
    @EventHandler public void quit(PlayerQuitEvent e) {
        app.kits.quit(e.getPlayer().getUniqueId());
        app.utilities.quit(e.getPlayer().getUniqueId());
        god.remove(e.getPlayer().getUniqueId());
        afk.remove(e.getPlayer().getUniqueId());
    }
    private void target(Routes.Call c) {
        String key=c.label();
        int i=key.equals("gamemode") || key.endsWith("speed") ? 1:0;
        Player p=c.args.length>i ? c.online(c.arg(i)) : c.player();
        if (p!=c.sender) c.require("rivecore.command."+key+".others");
        if (key.equals("ping")) { c.line(p.getPing()); return; }
        perform(c,p,true,()->{
            if (p!=c.sender) c.require("rivecore.command."+key+".others");
            var inv=p.getInventory();
            switch(key) {
                case "fly" -> p.setAllowFlight(!p.getAllowFlight());
                case "feed" -> {p.setFoodLevel(20);p.setSaturation(20);}
                case "heal" -> p.setHealth(Objects.requireNonNull(p.getAttribute(Attribute.MAX_HEALTH)).getValue());
                case "extinguish" -> p.setFireTicks(0);
                case "god" -> toggle(god,p);
                case "gamemode","gmc","gms","gma","gmsp" -> {
                    var gm=key.equals("gamemode") ? GameMode.valueOf(c.arg(0).toUpperCase(Locale.ROOT)):MODES.get(key);
                    c.require("rivecore.command.gamemode."+gm.name().toLowerCase(Locale.ROOT));
                    p.setGameMode(gm);
                    if (p.getGameMode()!=gm) throw new IllegalArgumentException("conflict");
                }
                case "speed","flyspeed","walkspeed" -> {
                    float speed=number(c.arg(0),0,10)/10f;
                    if (key.equals("flyspeed") || key.equals("speed") && p.isFlying()) p.setFlySpeed(speed);
                    else p.setWalkSpeed(speed);
                }
                case "clearinventory" -> inv.clear();
                case "enderchest","invsee" -> {
                    if (c.player().openInventory(key.equals("invsee")?inv:p.getEnderChest())==null)
                        throw new IllegalArgumentException("conflict");
                }
                case "repair" -> {
                    if (!repair(inv.getItemInMainHand())) throw new IllegalArgumentException("invalid");
                }
                case "repairall" -> {
                    boolean repaired=false;
                    for (var item:inv.getContents()) repaired|=repair(item);
                    if (!repaired) throw new IllegalArgumentException("invalid");
                }
                case "hat" -> {
                    var item=inv.getItemInMainHand().clone();
                    inv.setItemInMainHand(inv.getHelmet());
                    inv.setHelmet(item);
                }
                case "give" -> give(p,item(c,1));
                case "effect" -> { if (!p.addPotionEffect(effect(c,1))) throw new IllegalArgumentException("conflict"); }
                default -> throw new IllegalArgumentException("usage");
            }
            c.done();
        });
    }
    private static void toggle(Set<UUID> set,Player p) { if (!set.add(p.getUniqueId())) set.remove(p.getUniqueId()); }
    private static boolean repair(ItemStack stack) {
        if (stack==null || !(stack.getItemMeta() instanceof org.bukkit.inventory.meta.Damageable meta)
                || !meta.hasDamage()) return false;
        meta.setDamage(0);
        return stack.setItemMeta(meta);
    }
    static int number(String s,int min,int max) {
        int n=Integer.parseInt(s);
        if(n<min || n>max) throw new IllegalArgumentException("invalid");
        return n;
    }
    private static ItemStack item(Routes.Call c,int i) {
        var mat=Optional.ofNullable(Material.matchMaterial(c.arg(i))).filter(Material::isItem).orElseThrow();
        return ItemStack.of(mat,number(c.opt(i+1,"1"),1,mat.getMaxStackSize()));
    }
    private static void give(Player p,ItemStack... items) {
        var inv=p.getInventory();
        long free=Arrays.stream(inv.getStorageContents()).filter(item -> item==null || item.isEmpty()).count();
        if (items.length>free) throw new IllegalArgumentException("limit");
        for(var stack:items) inv.setItem(inv.firstEmpty(),stack);
    }
    private static PotionEffect effect(Routes.Call c,int i) {
        var type=Optional.ofNullable(Registry.MOB_EFFECT.get(NamespacedKey.minecraft(name(c.arg(i))))).orElseThrow();
        return new PotionEffect(type,number(c.opt(i+1,"60"),1,86400)*20,number(c.opt(i+2,"1"),1,255)-1);
    }
    private void other(Routes.Call c) {
        var runtime=Runtime.getRuntime();
        switch(c.label()) {
            case "tps" -> c.line(Arrays.toString(Bukkit.getTPS()));
            case "mspt" -> c.line(Bukkit.getAverageTickTime());
            case "uptime" -> c.line(java.time.Duration.ofMillis(java.lang.management.ManagementFactory.getRuntimeMXBean().getUptime()));
            case "ram" -> c.line((runtime.totalMemory()-runtime.freeMemory())/1048576+" / "+runtime.maxMemory()/1048576+" MiB");
            case "serverinfo" -> c.line(Bukkit.getVersion());
            case "list" -> c.line(c.names());
            case "near" -> perform(c,c.player(),false,() -> c.line(c.player().getWorld().getNearbyPlayers(c.player().getLocation(),config.getInt("near-range"))
                    .stream().filter(p->p!=c.sender && c.visible(p)).map(Player::getName).toList()));
            case "kit","kits","createkit","deletekit" -> kit(c);
            case "afk" -> perform(c,c.player(),false,() -> {toggle(afk,c.player()); c.line(afk.contains(c.player().getUniqueId()));});
            case "gc","restart","shutdown","whitelist","sudo" -> c.intent(null,()->server(c));
            default -> perform(c,c.player(),true,()->utility(c,c.player()));
        }
    }
    private void server(Routes.Call c) {
        switch(c.label()) {
            case "restart" -> Bukkit.getServer().restart();
            case "shutdown" -> Bukkit.shutdown();
            case "gc" -> {System.gc(); c.done();}
            case "whitelist" -> {
                switch(c.arg(0)) {
                    case "on","off" -> Bukkit.setWhitelist(c.arg(0).equals("on"));
                    case "list" -> c.line(Bukkit.getWhitelistedPlayers().stream().map(OfflinePlayer::getName).toList());
                    default -> throw new IllegalArgumentException("usage");
                }
            }
            case "sudo" -> {
                if (!c.actor().console()) throw new IllegalArgumentException("denied");
                var p=c.online(c.arg(0));
                String cmd=c.arg(1);
                if (!List.of("ping","playtime","profile").contains(cmd) || !config.getStringList("sudo").contains(cmd)
                        || c.args.length!=2 || !app.routes.allowed(p,"rivecore.command."+cmd)) throw new IllegalArgumentException("denied");
                p.performCommand("rivecore:"+cmd);
                c.done();
            }
            default -> throw new IllegalArgumentException("usage");
        }
    }
    private <T> void rule(World world,GameRule<T> key,String input) {
        Object value=key.getType()==Boolean.class?bool(input):Integer.valueOf(input);
        if (!world.setGameRule(key,key.getType().cast(value))) throw new IllegalArgumentException("invalid");
    }
    private void utility(Routes.Call c,Player p) {
        String k=c.label();
        var w=p.getWorld();
        var held=p.getInventory().getItemInMainHand();
        if (held.isEmpty() && Set.of("more","enchant","itemname","itemlore").contains(k))
            throw new IllegalArgumentException("invalid");
        switch(k) {
            case "suicide" -> p.setHealth(0);
            case "item" -> give(p,item(c,0));
            case "more" -> {
                if (held.getAmount()>=held.getMaxStackSize()) throw new IllegalArgumentException("invalid");
                held.setAmount(held.getMaxStackSize());
            }
            case "enchant" -> held.addEnchantment(Optional.ofNullable(RegistryAccess.registryAccess().getRegistry(RegistryKey.ENCHANTMENT)
                    .get(NamespacedKey.minecraft(name(c.arg(0))))).orElseThrow(),number(c.opt(1,"1"),1,255));
            case "skull" -> {
                var head=ItemStack.of(Material.PLAYER_HEAD);
                head.editMeta(SkullMeta.class,m->m.setOwningPlayer(c.online(c.arg(0))));
                give(p,head);
            }
            case "itemname" -> held.editMeta(meta->meta.displayName(Component.text(text(c.tail(0)))));
            case "itemlore" -> held.editMeta(meta->meta.lore(List.of(Component.text(text(c.tail(0))))));
            case "potion" -> {
                var potion=ItemStack.of(Material.POTION);
                potion.editMeta(PotionMeta.class,meta->meta.addCustomEffect(effect(c,0),true));
                give(p,potion);
            }
            case "time" -> w.setTime(number(c.arg(0),0,23999));
            case "day","night" -> w.setTime(k.equals("day")?1000:13000);
            case "weather","sun","rain","thunder" -> {
                String weather=k.equals("weather")?c.arg(0):k;
                if (!List.of("sun","rain","thunder").contains(weather)) throw new IllegalArgumentException("usage");
                w.setStorm(!weather.equals("sun"));
                w.setThundering(weather.equals("thunder"));
            }
            case "difficulty" -> w.setDifficulty(Difficulty.valueOf(c.arg(0).toUpperCase(Locale.ROOT)));
            case "gamerule" -> rule(w,Optional.ofNullable(Registry.GAME_RULE.get(NamespacedKey.minecraft(name(c.arg(0))))).orElseThrow(),c.arg(1));
            case "setworldspawn" -> w.setSpawnLocation(p.getLocation());
            case "mobkill" -> {
                int r=config.getInt("mob-radius");
                p.getNearbyEntities(r,r,r).stream().filter(e->e instanceof Monster && e.customName()==null).forEach(Entity::remove);
            }
            case "lightning" -> w.strikeLightning(Optional.ofNullable(p.getTargetBlockExact(75)).orElseThrow().getLocation());
            case "fireball" -> p.launchProjectile(Fireball.class);
            case "tree" -> { if (!w.generateTree(p.getLocation(),ThreadLocalRandom.current(),TreeType.TREE)) throw new IllegalArgumentException("unsafe"); }
            default -> throw new IllegalArgumentException("usage");
        }
        c.done();
    }
    private void deliverKit(Routes.Call c,String key,Player p,ItemStack[] items,boolean apply) {
        if (!app.ready || !p.isOnline() || p.isDead() || Bukkit.getPlayer(p.getUniqueId())!=p)
            throw new IllegalArgumentException("unavailable");
        c.require(c.entry.node());
        c.require("rivecore.kit."+key);
        var inventory=p.getInventory();
        var before=inventory.getStorageContents();
        var after=KitDeliveries.plan(before,items,item->item==null || item.isEmpty());
        if (!apply) return;
        try {inventory.setStorageContents(after);}
        catch (RuntimeException ex) {
            try {inventory.setStorageContents(before);}
            catch (RuntimeException rollback) {
                ex.addSuppressed(rollback);
                app.getLogger().severe("Kit inventory recovery failed for "+p.getUniqueId()+" kit "+key);
                throw new KitDeliveries.UncertainInventory(ex);
            }
            throw ex;
        }
    }
    private void kit(Routes.Call c) {
        if (c.label().equals("kits")) {
            var p=c.player();
            c.await(app.db.read(tx->tx.rows("SELECT id FROM kits ORDER BY id",r->r.getString(1))),rows->
                    app.menus.select(p,"kits",rows.stream().filter(k->c.can("rivecore.kit."+k)).toList(),k->p.performCommand("kit "+k)));
            return;
        }
        String key=name(c.arg(0));
        if (c.label().equals("kit")) {
            c.require("rivecore.kit."+key);
            var p=c.player();
            c.await(app.kits.claim(p.getUniqueId(),key,bytes->{
                ItemStack[] items;
                try {items=ItemStack.deserializeItemsFromBytes(bytes);}
                catch (RuntimeException ex) {throw new IllegalArgumentException("invalid",ex);}
                deliverKit(c,key,p,items,false);
                return ()->deliverKit(c,key,p,items,true);
            }),unused->c.done());
            return;
        }
        boolean create=c.label().equals("createkit");
        String data=create?Base64.getEncoder().encodeToString(ItemStack.serializeItemsAsBytes(
                Arrays.stream(c.player().getInventory().getStorageContents()).filter(s->s!=null && !s.isEmpty()).toList())):"";
        if (create) dev.rive.storage.KitClaims.bytes(data);
        long cooldown=until(config.getString("kit-cooldown","1d"),0);
        c.await(app.db.change(c.actor(),key,c.label(),"",tx->{
            if (create) tx.update("INSERT INTO kits VALUES (?,?,?)",key,data,cooldown);
            else dev.rive.storage.KitClaims.delete(tx,key);
            return new Delta<>(key,"",key);
        }),c::line);
    }
}
