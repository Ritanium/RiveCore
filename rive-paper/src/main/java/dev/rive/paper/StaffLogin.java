package dev.rive.paper;

import com.google.common.io.BaseEncoding;
import dev.rive.common.*;
import dev.rive.storage.LoginFactors;
import io.papermc.paper.connection.PlayerConfigurationConnection;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.event.connection.configuration.AsyncPlayerConnectionConfigureEvent;
import io.papermc.paper.registry.data.dialog.*;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import net.kyori.adventure.text.event.ClickCallback;
import org.bukkit.Bukkit;
import org.bukkit.event.*;
import org.bukkit.event.player.*;

final class StaffLogin implements Listener,AutoCloseable {
    private final RiveCore app;
    private final Map<UUID,Totp> accounts;
    private final LoginFactors attempts;
    private final AddressRanges blocked,allowed;
    private final Set<UUID> restricted;
    private final int timeout;
    private final long lifetime;
    private final Map<UUID,Long> admissions=new ConcurrentHashMap<>();
    private final Map<UUID,Long> sessions=new HashMap<>();
    private final Set<CompletableFuture<String>> prompts=ConcurrentHashMap.newKeySet();

    StaffLogin(RiveCore app) {
        this.app=app;
        var cfg=app.cfg.load("security");
        var configured=new HashMap<UUID,Totp>();
        timeout=cfg.getInt("prompt-seconds");
        lifetime=TimeUnit.MINUTES.toMillis(cfg.getInt("session-minutes"));
        attempts=new LoginFactors(app.db,Clock.systemUTC(),cfg.getInt("attempts"),cfg.getLong("lockout-seconds")*1000L);
        if (!cfg.isBoolean("enabled")) throw new IllegalArgumentException("security");
        if (cfg.getBoolean("enabled")) {
            if (timeout<10 || timeout>90 || lifetime<60000 || lifetime>86400000) throw new IllegalArgumentException("security");
            var section=Objects.requireNonNull(cfg.getConfigurationSection("accounts"));
            Set<String> used=new HashSet<>();
            for (String entry:section.getKeys(false)) {
                var id=UUID.fromString(entry);
                String variable=section.getString(entry,"");
                if (!id.toString().equals(entry) || !variable.matches("RIVE_TOTP_[A-Z0-9_]{1,64}"))
                    throw new IllegalArgumentException("security");
                var value=System.getenv(variable);
                if (value==null || !value.matches("[A-Z2-7]{32}") || !used.add(value))
                    throw new IllegalArgumentException("security");
                String hashes=System.getenv(variable+"_RECOVERY");
                configured.put(id,new Totp(BaseEncoding.base32().decode(value),
                        hashes==null ? List.of() : List.of(hashes.split(",",-1))));
            }
            if (configured.isEmpty()) throw new IllegalArgumentException("security");
        }
        accounts=Map.copyOf(configured);
        if (cfg.contains("vpn-file") && !cfg.isBoolean("vpn-file")) throw new IllegalArgumentException("vpn-file");
        blocked=cfg.getBoolean("vpn-file") ? networks(app) : new AddressRanges(List.of());
        if (cfg.contains("staff-networks") && (!cfg.isList("staff-networks") ||
                cfg.getList("staff-networks",List.of()).stream().anyMatch(v->!(v instanceof String))))
            throw new IllegalArgumentException("staff-networks");
        allowed=new AddressRanges(cfg.getStringList("staff-networks"));
        var ids=new HashSet<>(accounts.keySet());
        app.cfg.root.getStringList("protected").forEach(value->ids.add(UUID.fromString(value)));
        restricted=Set.copyOf(ids);
        if (!allowed.empty() && restricted.isEmpty()) throw new IllegalArgumentException("staff-networks");
        if (!accounts.isEmpty() || !blocked.empty() || !allowed.empty()) {
            Bukkit.getPluginManager().registerEvents(this,app);
            if (!accounts.isEmpty()) Bukkit.getScheduler().runTaskTimer(app,this::expire,20,20);
        }
    }

    private static AddressRanges networks(RiveCore app) {
        var path=app.getDataFolder().toPath().resolve("vpn-networks.txt");
        try {
            if (!java.nio.file.Files.isRegularFile(path,java.nio.file.LinkOption.NOFOLLOW_LINKS)
                    || java.nio.file.Files.size(path)>5*1024*1024) throw new IllegalArgumentException("vpn-file");
            var rows=java.nio.file.Files.readAllLines(path).stream().map(String::strip)
                    .filter(s->!s.isEmpty() && !s.startsWith("#")).toList();
            if (rows.isEmpty()) throw new IllegalArgumentException("vpn-file");
            return new AddressRanges(rows);
        } catch (java.io.IOException ex) {throw new IllegalStateException("vpn-file",ex);}
    }
    @EventHandler(priority=EventPriority.HIGH)
    public void restrict(AsyncPlayerPreLoginEvent event) {
        if (!app.ready || event.getLoginResult()!=AsyncPlayerPreLoginEvent.Result.ALLOWED) return;
        var id=event.getUniqueId();
        if (blocked.contains(event.getAddress()) || !allowed.empty() && restricted.contains(id) && !allowed.contains(event.getAddress())) {
            event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER,app.cfg.text("denied",""));
            app.integrations.notify("security.alert",id.toString());
        }
    }
    private void expire() {
        long now=System.currentTimeMillis();
        admissions.values().removeIf(end->end<now);
        for (var id:List.copyOf(sessions.keySet())) {
            if (sessions.get(id)>now) continue;
            var player=Bukkit.getPlayer(id);
            sessions.remove(id);
            if (player!=null) player.kick(app.cfg.text("auth-expired",""));
        }
    }
    private void prompt(PlayerConfigurationConnection connection,CompletableFuture<String> answer) {
        if (!connection.isConnected() || answer.isDone()) {answer.cancel(false);return;}
        try {
            var input=DialogInput.text("factor",app.cfg.text("auth-label","")).maxLength(32).build();
            var action=DialogAction.customClick((response,audience)->{
                if (audience==connection.getAudience()) answer.complete(Objects.toString(response.getText("factor"),""));
            },ClickCallback.Options.builder().uses(1).lifetime(Duration.ofSeconds(timeout)).build());
            var submit=ActionButton.builder(app.cfg.text("auth-submit","")).action(action).build();
            var base=DialogBase.builder(app.cfg.text("auth-title","")).canCloseWithEscape(false)
                    .inputs(List.of(input)).build();
            connection.getAudience().showDialog(Dialog.create(factory->factory.empty().base(base).type(DialogType.notice(submit))));
        } catch (RuntimeException ex) {answer.completeExceptionally(ex);}
    }

    @EventHandler(priority=EventPriority.HIGH)
    public void verify(AsyncPlayerConnectionConfigureEvent event) {
        var connection=event.getConnection();
        var id=connection.getProfile().getId();
        if (id==null || !app.ready) {connection.disconnect(app.cfg.text("unavailable",""));return;}
        var factor=accounts.get(id);
        if (factor==null) return;
        var answer=new CompletableFuture<String>();
        prompts.add(answer);
        try {
            app.main(()->prompt(connection,answer));
            // This asynchronous configuration event must finish before the player may enter the world.
            String code=answer.get(timeout,TimeUnit.SECONDS);
            var actor=new Actor(id.toString(),Objects.requireNonNull(connection.getProfile().getName()));
            var verdict=attempts.check(actor,factor,code).get(6,TimeUnit.SECONDS);
            if (verdict!=LoginFactors.Status.VERIFIED || !app.ready) {
                app.integrations.notify("security.alert",id.toString());
                connection.disconnect(app.cfg.text("auth-denied",""));
            }
            else admissions.put(id,System.currentTimeMillis()+60000);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            connection.disconnect(app.cfg.text("unavailable",""));
        } catch (ExecutionException | TimeoutException | RuntimeException ex) {
            connection.disconnect(app.cfg.text("auth-denied",""));
            if (!(ex instanceof TimeoutException)) app.getLogger().warning("Staff authentication unavailable: "+ex.getClass().getSimpleName());
        } finally {answer.cancel(false);prompts.remove(answer);}
    }

    boolean admit(UUID id) {
        if (!accounts.containsKey(id)) return true;
        var deadline=admissions.remove(id);
        if (deadline==null || deadline<System.currentTimeMillis()) return false;
        sessions.put(id,System.currentTimeMillis()+lifetime);
        return true;
    }
    @EventHandler public void leave(PlayerQuitEvent event) {sessions.remove(event.getPlayer().getUniqueId());}
    @Override public void close() {
        prompts.forEach(prompt->prompt.cancel(false));
        admissions.clear();
        sessions.clear();
    }
}
