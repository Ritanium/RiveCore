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

@Plugin(id="rivecore",name="RiveCore",version="0.1.0-dev")
public final class RiveVelocity {
    private static final MinecraftChannelIdentifier CHANNEL=MinecraftChannelIdentifier.from("rivecore:transfer");
    private final ProxyServer proxy;
    private final Logger log;
    private Envelope frames;
    @Inject public RiveVelocity(ProxyServer proxy,Logger log) { this.proxy=proxy;this.log=log; }
    @Subscribe public void init(ProxyInitializeEvent event) {
        proxy.getChannelRegistrar().register(CHANNEL);
        String key=System.getenv("RIVE_TRANSFER_KEY");
        if (key==null || key.length()<32) {log.error("RIVE_TRANSFER_KEY unavailable. Transfers disabled.");return;}
        frames=new Envelope(key);
        log.info("RiveCore transfer channel ready");
    }
    @Subscribe public void message(PluginMessageEvent event) {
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
