package dev.rive.paper;

import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;
import org.bukkit.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.*;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

final class Menus implements Listener {
    record Button(Component title, Material icon, Runnable action) {
        Button(String title,Material icon,Runnable action) {this(Component.text(title),icon,action);}
    }
    private record Prompt(long expiry, Consumer<String> answer) {}
    private static final class View implements InventoryHolder {
        private final Map<Integer,Runnable> actions = new HashMap<>();
        private final UUID owner;
        private Inventory inventory;
        private boolean used;
        View(UUID owner) { this.owner = owner; }
        @Override public Inventory getInventory() { return inventory; }
        void put(int slot,Button b) {
            var item = ItemStack.of(b.icon());
            item.editMeta(meta -> meta.displayName(b.title()));
            inventory.setItem(slot,item);
            actions.put(slot,b.action());
        }
    }
    final YamlConfiguration config;
    private final RiveCore app;
    private final ConcurrentMap<UUID,Prompt> prompts = new ConcurrentHashMap<>();
    Menus(RiveCore app) {
        this.app = app;
        config = app.cfg.load("menus");
        Bukkit.getPluginManager().registerEvents(this,app);
    }
    String label(String key) { return Objects.toString(config.getString(key),key); }
    void show(Player p,String key,List<Button> buttons,int page) {
        if (!p.isOnline()) return;
        prompts.remove(p.getUniqueId());
        var view = new View(p.getUniqueId());
        var title = MiniMessage.miniMessage().deserialize(label("title"),Placeholder.unparsed("value",label(key)));
        view.inventory = Bukkit.createInventory(view,54,title);
        int start = page*45;
        for (int i=start;i<Math.min(start+45,buttons.size());i++) view.put(i-start,buttons.get(i));
        if (page>0) view.put(45,new Button(label("previous"),Material.ARROW,()->show(p,key,buttons,page-1)));
        if (start+45<buttons.size()) view.put(53,new Button(label("next"),Material.ARROW,()->show(p,key,buttons,page+1)));
        view.put(49,new Button(label("cancel"),Material.BARRIER,p::closeInventory));
        p.openInventory(view.inventory);
    }
    void select(Player p,String key,Collection<String> choices,Consumer<String> next) {
        var icon = Material.valueOf(label("select"));
        show(p,key,choices.stream().map(v -> new Button(v,icon,()->next.accept(v))).toList(),0);
    }
    void confirm(Player p,String info,Runnable yes) {
        show(p,"confirm",List.of(new Button(label("confirm")+" "+info,Material.LIME_DYE,yes)),0);
    }
    void input(Player p,String key,Consumer<String> next) {
        p.closeInventory();
        prompts.put(p.getUniqueId(),new Prompt(System.currentTimeMillis()+60000,next));
        p.sendMessage(app.cfg.text("line",label(key)));
    }
    @EventHandler(priority=EventPriority.LOWEST)
    public void chat(AsyncChatEvent e) {
        var p = e.getPlayer();
        var prompt = prompts.remove(p.getUniqueId());
        if (prompt==null) return;
        e.setCancelled(true);
        if (prompt.expiry()<System.currentTimeMillis()) {
            app.main(() -> { if (p.isOnline()) p.sendMessage(app.cfg.text("prompt-expired","")); });
            return;
        }
        String text = PlainTextComponentSerializer.plainText().serialize(e.originalMessage());
        if (!text.equalsIgnoreCase("cancel")) app.main(() -> {
            if (p.isOnline()) invoke(p,() -> prompt.answer().accept(text));
        });
    }
    private void invoke(Player p,Runnable task) {
        try { task.run(); }
        catch (IllegalArgumentException ex) { p.sendMessage(app.cfg.text("invalid","")); }
    }
    @EventHandler public void quit(PlayerQuitEvent e) { prompts.remove(e.getPlayer().getUniqueId()); }
    @EventHandler public void drag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof View) e.setCancelled(true);
    }
    @EventHandler public void click(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder() instanceof View view)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p) || !view.owner.equals(p.getUniqueId()) || view.used
                || app.staff!=null && app.staff.frozen(p.getUniqueId())
                || e.getClick()!=ClickType.LEFT || !view.actions.containsKey(e.getRawSlot())) return;
        view.used = true;
        var action = view.actions.get(e.getRawSlot());
        app.main(() -> {
            if (!p.isOnline() || p.getOpenInventory().getTopInventory().getHolder()!=view) return;
            p.closeInventory();
            invoke(p,action);
        });
    }
}
