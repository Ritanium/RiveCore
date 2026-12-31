package dev.rive.paper;

import dev.rive.common.Actor;
import io.papermc.paper.command.brigadier.*;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;
import org.bukkit.Bukkit;
import org.bukkit.command.*;
import org.bukkit.entity.Player;

final class Routes {
    @FunctionalInterface interface Handler { void run(Call c); }
    record Entry(String module, String label, String node, String usage, String syntax, List<String> aliases,
                 Handler action, Function<Call,Collection<String>> options) {}
    final RiveCore app;
    private final Map<String, Entry> entries = new LinkedHashMap<>();
    private final Map<String,String> secondary = new TreeMap<>();
    final CommandHelp guide;
    final Suggestions suggestions;
    Routes(RiveCore app) {
        this.app=app;
        guide=new CommandHelp(app,entries.values());
        suggestions=new Suggestions(app);
    }
    void secondary(String node,String purpose) { secondary.put(node,purpose); }

    void add(String module, String label, String permission, String args, Handler handler,
             Function<Call, Collection<String>> options) {
        var cfg = app.cfg.root;
        if (!app.cfg.enabled(module) || cfg.getStringList("disabled-commands").contains(label)) return;
        String node = permission.isEmpty() ? "" : app.cfg.permissions.getOrDefault(label, "rivecore." + permission);
        String usage = cfg.getString("usage." + label, (label + " " + args).trim());
        var entry = new Entry(module, label, node, usage, args, cfg.getStringList("aliases." + label), handler, options);
        if (entries.putIfAbsent(label, entry) != null) throw new IllegalStateException("Duplicate command " + label);
    }
    void add(String module, String name, String args, Handler h) {
        add(module, name, "command." + name, args, h, suggestions::standard);
    }
    boolean allowed(CommandSender sender, String node) {
        return node.isEmpty() || sender instanceof ConsoleCommandSender
                || (sender instanceof Player p && (app.permissions!=null ? app.permissions.allowed(p,node)
                    : p.isPermissionSet(node) && p.hasPermission(node) && p.getEffectivePermissions().stream()
                        .anyMatch(info -> info.getAttachment()!=null && info.getValue() && info.getPermission().equals(node))));
    }
    boolean visible(Player viewer,Player subject) {
        if (!viewer.canSee(subject)) return false;
        return viewer==subject || app.staff==null || !app.staff.vanished(subject.getUniqueId())
                || allowed(viewer,"rivecore.staff.vanish.see");
    }
    boolean enabled(String label) {return entries.containsKey(label);}
    String commandNode(String label) {
        var entry=entries.get(label);
        return entry==null?null:entry.node();
    }
    boolean available(Player player,String label) {
        var entry = entries.get(label);
        return entry!=null && allowed(player,entry.node());
    }
    Set<String> nodes() {
        var result = new TreeSet<>(secondary.keySet());
        for (var cmd : entries.values()) if (!cmd.node().isBlank()) result.add(cmd.node());
        return result;
    }
    void confirmedDiscord(Player player,String command,String arguments) {
        if (!Set.of("staffchat","tempban","tempmute","warn").contains(command)) throw new IllegalArgumentException("denied");
        var entry=entries.get(command);
        if (entry==null || !app.ready || !player.isOnline()) throw new IllegalArgumentException("unavailable");
        var call=new Call(player,entry,arguments.split(" "));
        call.safe(()->{
            call.require("rivecore.command.discord");
            call.require(command.equals("staffchat")?"rivecore.staff.chat":"rivecore.discord.moderate");
            call.require(entry.node());
            entry.action().run(call);
        });
    }
    void register() {
        app.getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event -> {
            var reference = new CommandReference();
            secondary.forEach(reference::permission);
            for (var e : entries.values()) {
                var names = event.registrar().register(e.label(), e.usage(), e.aliases(), new BasicCommand() {
                    @Override public boolean canUse(CommandSender sender) { return allowed(sender, e.node()); }
                    @Override public Collection<String> suggest(CommandSourceStack source, String[] args) {
                        if (!app.ready || !Bukkit.isPrimaryThread() || !canUse(source.getSender())) return List.of();
                        var call = new Call(source.getSender(), e, args);
                        String part = args.length == 0 ? "" : args[args.length - 1].toLowerCase(Locale.ROOT);
                        return suggestions.forCall(call).stream().distinct().filter(s -> s.toLowerCase(Locale.ROOT).startsWith(part))
                                .limit(100).toList();
                    }
                    @Override public void execute(CommandSourceStack source, String[] args) {
                        var call = new Call(source.getSender(), e, args);
                        call.safe(() -> {
                            if (!app.ready) throw new IllegalArgumentException("unavailable");
                            call.require(e.node());
                            if (!guide.show(call)) e.action().run(call);
                        });
                    }
                });
                reference.add(new CommandReference.Command(e.module(),e.label(),e.usage(),e.aliases(),e.node(),names));
                if (!names.contains(e.label())) app.getLogger().warning("Command conflict: " + e.label());
            }
            if (!app.cfg.root.getBoolean("generate-reference")) return;
            var directory=app.getDataFolder().toPath();
            var logger=app.getLogger();
            Bukkit.getScheduler().runTaskAsynchronously(app,()->{
                try { CommandReference.publish(directory,reference.render()); }
                catch (java.io.IOException failure) { logger.log(java.util.logging.Level.WARNING,"Cannot write REFERENCE.md",failure); }
            });
        });
    }
    final class Call {
        final CommandSender sender;
        final Entry entry;
        final String[] args;
        private UUID auditSubject;
        Call(CommandSender sender, Entry entry, String[] args) {
            this.sender = sender;
            this.entry = entry;
            this.args = args;
        }
        String arg(int i) {
            if (i >= args.length || args[i].isBlank()) throw new IllegalArgumentException("usage");
            return args[i];
        }
        String opt(int i, String fallback) { return args.length > i ? arg(i) : fallback; }
        String tail(int i) { arg(i); return String.join(" ", Arrays.copyOfRange(args, i, args.length)); }
        String label() { return entry.label(); }
        Actor actor() {
            if (sender instanceof ConsoleCommandSender) return Actor.CONSOLE;
            var p = player();
            return new Actor(p.getUniqueId().toString(), p.getName());
        }
        Player player() {
            if (sender instanceof Player p) return p;
            throw new IllegalArgumentException("player");
        }
        boolean can(String node) { return allowed(sender,node); }
        void require(String node) { if (!can(node)) throw new IllegalArgumentException("denied"); }
        Collection<String> names() {
            return Bukkit.getOnlinePlayers().stream().filter(this::visible).map(Player::getName).toList();
        }
        boolean visible(Player other) { return !(sender instanceof Player p) || Routes.this.visible(p,other); }
        Player online(String name) {
            var p = Bukkit.getPlayerExact(name);
            if (p == null || !visible(p)) throw new IllegalArgumentException("unknown");
            return p;
        }
        void say(String key, Object value) { sender.sendMessage(app.cfg.text(key, value)); }
        void say(String key,Object value,Object detail) { sender.sendMessage(app.cfg.text(key,value,detail)); }
        // The write has already succeeded. A missing offline profile must never turn it into a failure.
        void about(String key,UUID id,String fallback,Object detail) {
            await(app.identity.resolve(id,fallback).exceptionally(ex->new Identity.Named(id,fallback,null)),
                    who->say(key,who.display(app.identity),detail));
        }
        void ok(Object value) {say("ok-"+label(),value);}
        void toggle(boolean enabled) {say("ok-"+label(),app.cfg.fragment(enabled?"enabled":"disabled",""));}
        Details details(String heading) {return new Details(app.cfg,heading);}
        void show(Details details) {sender.sendMessage(details.build());}
        void field(String label,Object value) {say("details-field",label,value);}
        // Only pass identifiers from records already authorized for this viewer.
        void resolveNames(Collection<String> keys,Consumer<Function<String,Object>> show) {
            var ids=new HashMap<String,UUID>();
            for (String key:keys) {
                if (key==null || key.length()!=36) continue;
                try {ids.put(key,UUID.fromString(key));} catch (IllegalArgumentException ignored) {}
            }
            await(app.identity.resolve(ids.values()),names->show.accept(key->{
                if (key==null || key.isBlank()) return null;
                if (key.equals("console") || key.equals("00000000-0000-0000-0000-000000000000")) return "Console";
                var id=ids.get(key);
                var who=id==null?null:names.get(id);
                return who==null?key:who.display(app.identity);
            }));
        }
        void entries(String heading,Collection<String> entries) {
            if (entries.isEmpty()) {say("empty","");return;}
            var block=details(heading);
            int index=0;
            for (String entry:entries) block.add(Integer.toString(++index),entry);
            show(block);
        }
        <T> void sensitive(UUID subject,CompletionStage<T> result,Consumer<T> show) {
            auditSubject=subject;
            await(app.audit.read(actor(),subject,label(),result),show);
        }
        <T> void sensitiveMenu(String key,UUID subject,CompletionStage<T> result,Consumer<T> show) {
            auditSubject=subject;
            app.menus.load(this,key,app.audit.read(actor(),subject,label(),result),show);
        }
        <T> void account(UUID subject,CompletionStage<T> result,Consumer<T> show) {
            if (sender instanceof Player p && p.getUniqueId().equals(subject)) {
                await(result,show);
                return;
            }
            auditSubject=subject;
            String permission=entry.node()+".others";
            require(permission);
            sensitive(subject,result,value->{require(permission);show.accept(value);});
        }
        void intent(Player target,Runnable perform) {
            if (target!=null) auditSubject=target.getUniqueId();
            var actor=actor();
            String subject=target==null?app.db.server():target.getUniqueId().toString();
            boolean other=target!=null && target!=sender;
            await(app.db.change(actor,subject,"command."+label(),"request",tx -> {
                if (other) app.access.guard(tx,actor,UUID.fromString(subject),entry.node());
                return dev.rive.storage.Database.Delta.request();
            }), ok -> {
                if (target!=null && (!target.isOnline() || !visible(target))) throw new IllegalArgumentException("unknown");
                perform.run();
            });
        }
        void done() {ok("");}
        void safe(Runnable body) {
            try { body.run(); }
            catch (RuntimeException ex) { error(ex); }
        }
        void error(Throwable ex) {
            while (ex instanceof CompletionException && ex.getCause() != null) ex = ex.getCause();
            String key = ex.getMessage();
            if (app.ready && ex instanceof IllegalArgumentException && "denied".equals(key)
                    && (sender instanceof Player || sender instanceof ConsoleCommandSender)) {
                app.audit.denied(actor(),auditSubject,label()).exceptionally(failure->{
                    app.getLogger().warning("Unable to record denied command "+label());return null;
                });
            }
            if (ex instanceof IllegalArgumentException && key != null && key.matches("[a-z-]{1,30}"))
                say(key,entry.usage().replaceFirst("^/",""));
            else if (ex instanceof IllegalArgumentException || ex instanceof NoSuchElementException
                    || ex instanceof ArithmeticException) say("invalid", "");
            else {
                app.integrations.notify("admin.error","");
                app.getLogger().warning(label() + " failed: " + ex.getClass().getName() + " at "
                        + Arrays.stream(ex.getStackTrace()).findFirst().orElse(null));
                say("error", "");
            }
        }
        <T> void await(CompletionStage<T> stage, Consumer<T> next) {
            stage.whenComplete((value, error) -> app.main(() -> {
                if (sender instanceof Player p && !p.isOnline()) return;
                if (error != null) error(error);
                else safe(() -> { require(entry.node()); next.accept(value); });
            }));
        }
    }
}
