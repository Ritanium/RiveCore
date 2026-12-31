package dev.rive.common;

import dev.rive.api.PermissionService.Decision;
import java.util.*;

/** Version 1 wire order is fixed. Only the proxy's built-in permission checks cross this bridge. */
public record ProxyPermissions(UUID player,long sequence,long expires,String decisions) {
    public static final String CHANNEL="rivecore:permissions";
    public static final List<String> NODES=List.of("info","plugins","reload","dump","heap","server","glist","send")
            .stream().map(key->"velocity.command."+key).toList();
    public static final long LIFETIME=25_000;

    public static String command(String node) {
        String sub=node.substring("velocity.command.".length());
        return switch(sub) {
            case "send","glist","server" -> "/"+sub;
            default -> "/velocity "+sub;
        };
    }

    public static Envelope.Message snapshot(String server,UUID player,Policy policy,long sequence,long now) {
        var bits=new StringBuilder();
        for (String node:NODES) bits.append(switch(policy.check(node).value()) {
            case ALLOW -> '+';
            case DENY -> '-';
            case UNSET -> '.';
        });
        long until=Math.min(policy.expires(),now+LIFETIME);
        return new Envelope.Message(UUID.randomUUID(),now,server,"policy1",player+" "+sequence+" "+until+" "+bits);
    }

    public static Optional<ProxyPermissions> parse(Envelope.Message message,String server,UUID player,long now) {
        if (!message.source().equals(server) || !message.type().equals("policy1")) return Optional.empty();
        String[] parts=message.body().split(" ",-1);
        if (parts.length!=4 || !parts[0].equals(player.toString()) || parts[3].length()!=NODES.size()
                || !parts[3].matches("[+.-]+")) return Optional.empty();
        try {
            long seq=Long.parseLong(parts[1]),until=Long.parseLong(parts[2]);
            if (seq<=0 || until<=now || until>message.time()+LIFETIME) return Optional.empty();
            return Optional.of(new ProxyPermissions(player,seq,until,parts[3]));
        } catch (NumberFormatException invalid) {return Optional.empty();}
    }

    public Decision check(String key,long now) {
        int index=NODES.indexOf(key);
        if (index<0) return Decision.UNSET;
        if (now>=expires) return Decision.DENY;
        return switch(decisions.charAt(index)) {
            case '+' -> Decision.ALLOW;
            case '-' -> Decision.DENY;
            default -> Decision.UNSET;
        };
    }
}
