package dev.rive.velocity;

import com.google.inject.Inject;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.PluginMessageEvent;
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent;
import com.velocitypowered.api.plugin.Plugin;
import com.velocitypowered.api.proxy.*;
import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier;
import dev.rive.common.Envelope;
import java.nio.charset.StandardCharsets;
import org.slf4j.Logger;
import dev.rive.common.ProxyPermissions;
import com.velocitypowered.api.event.permission.PermissionsSetupEvent;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.permission.Tristate;
import java.util.concurrent.ConcurrentHashMap;

@Plugin(id="rivecore",name="RiveCore",version="0.1.0-dev")
public final class RiveVelocity {
    private static final MinecraftChannelIdentifier CHANNEL=MinecraftChannelIdentifier.from("rivecore:transfer");
    private final ProxyServer proxy;
    private final Logger log;
    private Envelope frames;
    private static final MinecraftChannelIdentifier POLICY=MinecraftChannelIdentifier.from(ProxyPermissions.CHANNEL);
    private volatile Envelope policies;
    private record Session(ServerConnection source,ProxyPermissions policy) {}
    private final ConcurrentHashMap<Player,Session> sessions=new ConcurrentHashMap<>();
    @Inject public RiveVelocity(ProxyServer proxy,Logger log) { this.proxy=proxy;this.log=log; }
    @Subscribe public void init(ProxyInitializeEvent event) {
        proxy.getChannelRegistrar().register(CHANNEL);
        proxy.getChannelRegistrar().register(POLICY);
        String secret=System.getenv("RIVE_PROXY_PERMISSION_KEY");
        if (secret!=null) {
            policies=new Envelope(secret);
            log.info("RiveCore proxy permissions ready");
        }
        String key=System.getenv("RIVE_TRANSFER_KEY");
        if (key==null || key.length()<32) {log.info("Transfers disabled. RIVE_TRANSFER_KEY is unset or too short.");return;}
        frames=new Envelope(key);
        log.info("RiveCore transfer channel ready");
    }
    @Subscribe(priority=-100) public void setup(PermissionsSetupEvent event) {
        if (policies==null || !(event.getSubject() instanceof Player player)) return;
        var previous=event.getProvider();
        event.setProvider(subject->{
            var fallback=previous.createFunction(subject);
            return key->{
                if (!ProxyPermissions.NODES.contains(key)) return fallback.getPermissionValue(key);
                var session=sessions.get(player);
                if (session==null || session.source()!=player.getCurrentServer().orElse(null)) return Tristate.FALSE;
                return switch(session.policy().check(key,System.currentTimeMillis())) {
                    case ALLOW -> Tristate.TRUE;
                    case DENY -> Tristate.FALSE;
                    case UNSET -> fallback.getPermissionValue(key);
                };
            };
        });
    }
    @Subscribe public void disconnect(DisconnectEvent event) {sessions.remove(event.getPlayer());}

    private void update(PluginMessageEvent event) {
        if (policies==null || !(event.getSource() instanceof ServerConnection source) || event.getData().length>4200) return;
        var player=source.getPlayer();
        if (event.getTarget()!=player || player.getCurrentServer().orElse(null)!=source) return;
        long now=System.currentTimeMillis();
        policies.verify(new String(event.getData(),StandardCharsets.UTF_8),now)
                .flatMap(message->ProxyPermissions.parse(message,source.getServerInfo().getName(),player.getUniqueId(),now))
                .ifPresent(policy->sessions.compute(player,(p,old)->{
                    if (!p.isActive() || p.getCurrentServer().orElse(null)!=source) return old;
                    if (old!=null && old.source()==source && old.policy().sequence()>=policy.sequence()) return old;
                    return new Session(source,policy);
                }));
    }
    @Subscribe public void message(PluginMessageEvent event) {
        if (POLICY.equals(event.getIdentifier())) {
            event.setResult(PluginMessageEvent.ForwardResult.handled());
            update(event);
            return;
        }
        if (!CHANNEL.equals(event.getIdentifier())) return;
        event.setResult(PluginMessageEvent.ForwardResult.handled());
        if (frames==null || !(event.getSource() instanceof ServerConnection source) || event.getData().length>4200) return;
        var player=source.getPlayer();
        if (event.getTarget()!=player || player.getCurrentServer().orElse(null)!=source) return;
        frames.verify(new String(event.getData(),StandardCharsets.UTF_8),System.currentTimeMillis()).ifPresent(msg->{
            if (!msg.type().equals("transfer") || !source.getServerInfo().getName().equals(msg.source())) return;
            String[] parts=msg.body().split(" ",-1);
            if (parts.length!=2 || !player.getUniqueId().toString().equals(parts[0])) return;
            proxy.getServer(parts[1]).ifPresent(target->{
                log.info("Transfer {} for {} to {}",msg.id(),player.getUniqueId(),parts[1]);
                player.createConnectionRequest(target).connectWithIndication();
            });
        });
    }
}
