package dev.rive.paper;

import dev.rive.api.ProfileService.Profile;
import java.time.Instant;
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
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.ResolvableProfile;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

final class Menus implements Listener {
    record Button(Component title, Material icon, List<Component> lore, Runnable action) {
        Button(Component title,Material icon,Runnable action) {this(title,icon,List.of(),action);}
        Button(String title,Material icon,Runnable action) {this(Component.text(title),icon,action);}
    }
    record Card(String template,String icon,TagResolver values,Consumer<Runnable> select) {}
    // The chat listener only captures the prompt's identity. Its callback stays on the main thread.
    private static final class Prompt {
        final long expiry=System.currentTimeMillis()+60000;
        Consumer<String> answer;
        Prompt(Consumer<String> answer) {this.answer=answer;}
    }
    private enum State { OPEN, CLICKED, CLOSED }
    private static final class View implements InventoryHolder {
        private final Map<Integer,Runnable> actions = new HashMap<>();
        private final UUID owner;
        private Inventory inventory;
        private final Routes.Call authority;
        private State state=State.OPEN;
        View(Routes.Call authority) {
            this.authority=authority;
            owner=authority.player().getUniqueId();
        }
        @Override public Inventory getInventory() { return inventory; }
        void display(int slot,Material icon,String title,List<String> lore,String value) {
            display(slot,icon,title,lore,value,null);
        }
        void display(int slot,Material icon,String title,List<String> lore,String value,Player head) {
            display(slot,icon,title,lore,Placeholder.unparsed("value",value),head);
        }
        void display(int slot,Material icon,String title,List<String> lore,TagResolver placeholder,Player head) {
            var item=ItemStack.of(icon);
            var mini=MiniMessage.miniMessage();
            item.editMeta(meta->{
                meta.displayName(mini.deserialize(title,placeholder));
                if (!lore.isEmpty()) meta.lore(lore.stream().map(line->mini.deserialize(line,placeholder)).toList());
            });
            if (head!=null && icon==Material.PLAYER_HEAD) {
                // A UUID and name together give a static profile. Set it last because reapplying
                // SkullMeta on a textureless head triggers an asynchronous profile lookup.
                var builder=ResolvableProfile.resolvableProfile().uuid(head.getUniqueId()).name(head.getName());
                for (var property:head.getPlayerProfile().getProperties())
                    if ("textures".equals(property.getName())) builder.addProperty(property);
                item.setData(DataComponentTypes.PROFILE,builder.build());
            }
            inventory.setItem(slot,item);
        }
        void put(int slot,Button b) {
            var item = ItemStack.of(b.icon());
            item.editMeta(meta -> {
                meta.displayName(b.title());
                if (!b.lore().isEmpty()) meta.lore(b.lore());
            });
            inventory.setItem(slot,item);
            actions.put(slot,b.action());
        }
    }
    final YamlConfiguration config;
    private final YamlConfiguration tools;
    private final RiveCore app;
    private final MenuDirectory.Layout layout;
    private final ConcurrentMap<UUID,Prompt> prompts = new ConcurrentHashMap<>();
    Menus(RiveCore app) {
        this.app = app;
        config = app.cfg.load("menus");
        tools=app.cfg.load("staff-tools");
        layout=new MenuDirectory.Layout(config.getInt("directory.rows"),config.getInt("directory.footer.previous"),
                config.getInt("directory.footer.search"),config.getInt("directory.footer.close"),
                config.getInt("directory.footer.back"),config.getInt("directory.footer.next"));
        for (var key:List.of("homes","warps","kits","players","offline","dates","playtime","refresh",
                "group","allow","deny","unset","server","pool","unavailable","previous","next","close","search","back","loading","empty"))
            directoryIcon(key);
        Bukkit.getPluginManager().registerEvents(this,app);
    }
    String label(String key) { return Objects.toString(config.getString(key),key); }
    private Material directoryIcon(String key) {
        var icon=Material.valueOf(label("directory.icons."+key));
        if (icon.isAir() || !icon.isItem()) throw new IllegalArgumentException("directory.icons."+key);
        return icon;
    }

    private boolean usable(Player p) {
        return app.ready && p.isOnline() && Bukkit.getPlayer(p.getUniqueId())==p
                && (app.staff==null || !app.staff.frozen(p.getUniqueId()));
    }

    private View directoryView(Routes.Call call,String key,String query) {
        var p=call.player();
        if (!usable(p)) throw new IllegalArgumentException("denied");
        prompts.remove(p.getUniqueId());
        var view=new View(call);
        var title=MiniMessage.miniMessage().deserialize(label(query.isEmpty()?"title":"directory.filtered-title"),
                Placeholder.unparsed("value",label(key)),Placeholder.unparsed("query",query));
        view.inventory=Bukkit.createInventory(view,layout.rows()*9,title);
        view.put(layout.capacity()+layout.close(),new Button(label("cancel"),directoryIcon("close"),p::closeInventory));
        return view;
    }

    void browse(Routes.Call call,CompletionStage<List<String>> loading,String command,Predicate<String> visible) {
        var player=call.player();
        load(call,call.label(),loading,choices->{
            var names=List.copyOf(choices);
            new Directory<String>(call,call.label(),null) {
                @Override MenuDirectory.Page<String> page(MenuDirectory cursor) {
                    return cursor.slice(names,layout,visible);
                }
                @Override void populate(View view,List<String> entries,MenuDirectory cursor) {
                    boolean allowed=app.routes.available(player,command);
                    var lore=config.getStringList(allowed?"directory.lore":"directory.locked-lore");
                    var icon=directoryIcon(call.label());
                    var title=label("directory.item");
                    int slot=0;
                    for (var name:entries) {
                        view.display(slot,icon,title,lore,name);
                        if (allowed) view.actions.put(slot,()->{
                            if (!visible.test(name) || !app.routes.available(player,command))
                                throw new IllegalArgumentException("denied");
                            player.performCommand("rivecore:"+command+" "+dev.rive.common.Inputs.name(name));
                        });
                        slot++;
                    }
                }
            }.open(MenuDirectory.FIRST);
        });
    }

    record ProfileActions(Runnable refresh,Runnable browse,Runnable names,Runnable sessions) {}

    void profile(Routes.Call call,Profile profile,Component name,Player online,ProfileTimes times,ProfileActions actions) {
        var viewer=call.player();
        var view=directoryView(call,"profile","");
        var values=TagResolver.resolver(
                Placeholder.component("name",name),
                Placeholder.unparsed("uuid",profile.id().toString()),
                Placeholder.unparsed("server",app.db.server()),
                Placeholder.unparsed("first",Instant.ofEpochMilli(profile.firstJoin()).toString()),
                Placeholder.unparsed("last",Instant.ofEpochMilli(profile.lastSeen()).toString()),
                Placeholder.unparsed("total",times.total()),
                Placeholder.unparsed("session",times.session()));
        int center=(layout.rows()-2)/2*9+4;
        view.display(center-2,directoryIcon(online==null?"offline":"players"),label("profile-card.name"),
                config.getStringList(online==null?"profile-card.away":"profile-card.here"),values,online);
        view.display(center,directoryIcon("dates"),label("profile-card.dates"),
                config.getStringList("profile-card.timestamps"),values,null);
        view.display(center+2,directoryIcon("playtime"),label("profile-card.playtime"),
                config.getStringList(online==null?"profile-card.completed":"profile-card.current"),values,null);
        int footer=layout.capacity();
        view.put(footer+layout.search(),new Button(label("profile-card.refresh"),directoryIcon("refresh"),actions.refresh()));
        if (actions.browse()!=null) view.put(footer+layout.back(),
                new Button(label("profile-players"),directoryIcon("search"),actions.browse()));
        if (actions.names()!=null) view.put(footer+layout.previous(),
                new Button(label("profile-names"),directoryIcon("offline"),actions.names()));
        if (actions.sessions()!=null) view.put(footer+layout.next(),
                new Button(label("profile-sessions"),directoryIcon("dates"),actions.sessions()));
        viewer.openInventory(view.inventory);
    }

    void players(Routes.Call call,String key,BooleanSupplier authorized,Predicate<Player> eligible,
                 Consumer<Player> select,Runnable parent) {
        new Directory<Player>(call,key,parent) {
            @Override void check() {
                super.check();
                if (!authorized.getAsBoolean()) throw new IllegalArgumentException("denied");
            }
            private boolean visible(Player target) {
                return target.isOnline() && call.visible(target) && eligible.test(target);
            }
            @Override MenuDirectory.Page<Player> page(MenuDirectory cursor) {
                return cursor.slice(Bukkit.getOnlinePlayers(),layout,Player::getName,this::visible);
            }
            @Override void populate(View view,List<Player> entries,MenuDirectory cursor) {
                var icon=directoryIcon("players");
                var title=label("directory.player");
                var lore=config.getStringList("directory.player-lore");
                int slot=0;
                for (var target:entries) {
                    view.display(slot,icon,title,lore,Placeholder.component("value",app.identity.name(target)),target);
                    view.actions.put(slot,()->{
                        check();
                        if (Bukkit.getPlayer(target.getUniqueId())!=target || !visible(target))
                            throw new IllegalArgumentException("unknown");
                        select.accept(target);
                    });
                    slot++;
                }
            }
        }.open(MenuDirectory.FIRST);
    }

    /** Keep the request bound to the exact inventory, even across multiple asynchronous reads. */
    <T> void load(Routes.Call call,String key,CompletionStage<T> loading,Consumer<T> render) {
        if (!(call.sender instanceof Player p)) {
            call.await(loading,render);
            return;
        }
        var view=directoryView(call,key,"");
        view.display(layout.capacity()/2,directoryIcon("loading"),label("directory.loading"),List.of(),"");
        p.openInventory(view.inventory);
        loading.whenComplete((result,error)->app.main(()->{
            if (!p.isOnline() || view.state!=State.OPEN || p.getOpenInventory().getTopInventory().getHolder()!=view) return;
            view.state=State.CLOSED;
            p.closeInventory();
            if (!usable(p)) return;
            if (error!=null) {call.error(error);return;}
            call.safe(()->{
                call.require(call.entry.node());
                render.accept(result);
            });
        }));
    }

    private void paint(View view,int slot,Card card) {
        view.display(slot,directoryIcon(card.icon()),label(card.template()+".title"),
                config.getStringList(card.template()+".lore"),card.values(),null);
    }

    void detail(Routes.Call call,String key,Card card,Runnable back) {
        var viewer=call.player();
        var view=directoryView(call,key,"");
        paint(view,(layout.rows()-2)/2*9+4,card);
        view.put(layout.capacity()+layout.back(),new Button(label("directory.parent"),directoryIcon("back"),back));
        viewer.openInventory(view.inventory);
    }

    // Build only the visible page. A drill-down can return to its exact search and page.
    <T> void cards(Routes.Call call,String key,List<T> choices,Function<T,String> search,
                   Runnable guard,Function<T,Card> render,Runnable parent) {
        cards(call,key,choices,search,entry->true,guard,render,parent);
    }

    <T> void cards(Routes.Call call,String key,List<T> choices,Function<T,String> search,Predicate<T> visible,
                   Runnable guard,Function<T,Card> render,Runnable parent) {
        var rows=List.copyOf(choices);
        new Directory<T>(call,key,parent) {
            @Override void check() {
                super.check();
                guard.run();
            }
            @Override MenuDirectory.Page<T> page(MenuDirectory cursor) {
                return cursor.slice(rows,layout,search,visible);
            }
            @Override void populate(View view,List<T> entries,MenuDirectory cursor) {
                int slot=0;
                for (var entry:entries) {
                    var card=render.apply(entry);
                    paint(view,slot,card);
                    if (card.select()!=null) view.actions.put(slot,()->{
                        check();
                        card.select().accept(()->open(cursor));
                    });
                    slot++;
                }
            }
        }.open(MenuDirectory.FIRST);
    }

    private abstract class Directory<T> {
        private final Routes.Call call;
        private final String key;
        private final Runnable parent;
        Directory(Routes.Call call,String key,Runnable parent) {
            this.call=call;
            this.key=key;
            this.parent=parent;
        }
        void check() {call.require(call.entry.node());}
        abstract MenuDirectory.Page<T> page(MenuDirectory cursor);
        abstract void populate(View view,List<T> entries,MenuDirectory cursor);

        final void open(MenuDirectory cursor) {
            check();
            var player=call.player();
            var page=page(cursor);
            var view=directoryView(call,key,cursor.query());
            int base=layout.capacity();
            if (page.entries().isEmpty())
                view.display(base/2,directoryIcon("empty"),label("directory.empty"),List.of(),"");
            else populate(view,page.entries(),cursor);
            if (cursor.page()>0) view.put(base+layout.previous(),new Button(label("previous"),directoryIcon("previous"),
                    ()->open(cursor.step(-1))));
            if (page.more()) view.put(base+layout.next(),new Button(label("next"),directoryIcon("next"),
                    ()->open(cursor.step(1))));
            view.put(base+layout.search(),new Button(label("directory.search"),directoryIcon("search"),()->{
                check();
                input(call,"directory.prompt",text->open(cursor.search(text)));
            }));
            if (!cursor.query().isEmpty()) view.put(base+layout.back(),new Button(label("directory.back"),
                    directoryIcon("back"),()->open(cursor.back())));
            else if (parent!=null) view.put(base+layout.back(),new Button(label("directory.parent"),directoryIcon("back"),parent));
            player.openInventory(view.inventory);
        }
    }

    Button tool(String cmd,Material icon,Runnable action) {
        var copy=tools.getStringList(cmd);
        boolean custom=copy.size()==4;
        if (!custom) copy=tools.getStringList("fallback");
        if (copy.size()!=4) throw new IllegalArgumentException("staff-tools");
        var mini=MiniMessage.miniMessage();
        var title=mini.deserialize("<!italic><yellow><bold><value>",Placeholder.unparsed("value",custom?copy.get(0):cmd));
        var subtitle=mini.deserialize("<!italic><dark_gray><value>",Placeholder.unparsed("value",copy.get(1)));
        var body=mini.deserialize("<!italic><gray><value>",Placeholder.unparsed("value",copy.get(2)));
        var click=mini.deserialize("<!italic>"+tools.getString("click","<value>"),Placeholder.unparsed("value",copy.get(3)));
        return new Button(title,icon,List.of(subtitle,Component.empty(),body,Component.empty(),click),action);
    }
    void show(Routes.Call call,String key,List<Button> buttons) {
        show(call,key,buttons,0);
    }
    private void show(Routes.Call call,String key,List<Button> buttons,int page) {
        var p=call.player();
        if (!usable(p)) throw new IllegalArgumentException("denied");
        call.require(call.entry.node());
        prompts.remove(p.getUniqueId());
        var view = new View(call);
        var title = MiniMessage.miniMessage().deserialize(label("title"),Placeholder.unparsed("value",label(key)));
        view.inventory = Bukkit.createInventory(view,54,title);
        int start = page*45;
        for (int i=start;i<Math.min(start+45,buttons.size());i++) view.put(i-start,buttons.get(i));
        if (page>0) view.put(45,new Button(label("previous"),Material.ARROW,()->show(call,key,buttons,page-1)));
        if (start+45<buttons.size()) view.put(53,new Button(label("next"),Material.ARROW,()->show(call,key,buttons,page+1)));
        view.put(49,key.equals("staff")?tool("close",Material.BARRIER,p::closeInventory):new Button(label("cancel"),Material.BARRIER,p::closeInventory));
        p.openInventory(view.inventory);
    }
    void select(Routes.Call call,String key,Collection<String> choices,Consumer<String> next) {
        var icon = Material.valueOf(label("select"));
        show(call,key,choices.stream().map(v -> new Button(v,icon,()->next.accept(v))).toList());
    }
    private Button confirmation(String info,Runnable yes) {
        return new Button(label("confirm")+" "+info,Material.LIME_DYE,yes);
    }
    void confirm(Routes.Call call,String info,Runnable yes) {
        show(call,"confirm",List.of(confirmation(info,yes)));
    }
    void input(Routes.Call call,String key,Consumer<String> next) {
        call.require(call.entry.node());
        var p=call.player();
        if (!usable(p)) throw new IllegalArgumentException("denied");
        p.closeInventory();
        prompts.put(p.getUniqueId(),new Prompt(text->call.safe(()->{
            call.require(call.entry.node());
            next.accept(text);
        })));
        p.sendMessage(app.cfg.text("line",label(key)));
    }
    @EventHandler(priority=EventPriority.LOWEST)
    public void chat(AsyncChatEvent e) {
        var p = e.getPlayer();
        var id=p.getUniqueId();
        var prompt=prompts.get(id);
        if (prompt==null) return;
        boolean cancelled=e.isCancelled();
        e.setCancelled(true);
        String text=PlainTextComponentSerializer.plainText().serialize(e.originalMessage());
        app.main(()->{
            if (!prompts.remove(id,prompt) || cancelled || !usable(p)) return;
            if (prompt.answer==null) p.sendMessage(app.cfg.text("prompt-cancelled",""));
            else if (prompt.expiry<System.currentTimeMillis()) p.sendMessage(app.cfg.text("prompt-expired",""));
            else if (!text.equalsIgnoreCase("cancel")) prompt.answer.accept(text);
        });
    }
    void interrupt(Player p) {
        // Consume one pending private reply even if the player is unfrozen before sending it.
        var prompt=prompts.get(p.getUniqueId());
        if (prompt!=null) prompt.answer=null;
        if (p.getOpenInventory().getTopInventory().getHolder() instanceof View) p.closeInventory();
    }
    @EventHandler public void closed(InventoryCloseEvent e) {
        if (e.getInventory().getHolder() instanceof View view && view.owner.equals(e.getPlayer().getUniqueId()))
            view.state=State.CLOSED;
    }
    @EventHandler public void quit(PlayerQuitEvent e) { prompts.remove(e.getPlayer().getUniqueId()); }
    @EventHandler(priority=EventPriority.HIGHEST) public void drag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof View) e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true) public void opened(InventoryOpenEvent e) {
        prompts.remove(e.getPlayer().getUniqueId());
    }
    @EventHandler(priority=EventPriority.HIGHEST) public void click(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder() instanceof View view)) return;
        boolean cancelled=e.isCancelled();
        e.setCancelled(true);
        if (cancelled || !(e.getWhoClicked() instanceof Player p) || !view.owner.equals(p.getUniqueId()) || view.state!=State.OPEN
                || !usable(p) || e.getClick()!=ClickType.LEFT || e.getAction()!=InventoryAction.PICKUP_ALL
                || !e.getCursor().getType().isAir() || !view.actions.containsKey(e.getRawSlot())) return;
        view.state=State.CLICKED;
        var action = view.actions.get(e.getRawSlot());
        app.main(() -> {
            if (!p.isOnline() || view.state!=State.CLICKED
                    || p.getOpenInventory().getTopInventory().getHolder()!=view) return;
            p.closeInventory();
            if (!usable(p)) return;
            view.authority.safe(()->{
                view.authority.require(view.authority.entry.node());
                action.run();
            });
        });
    }
}
