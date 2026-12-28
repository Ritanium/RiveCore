package dev.rive.common;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

public final class Envelope {
    public record Message(UUID id,long time,String source,String type,String body) {}
    private final String secret;
    private final Map<UUID,Long> seen=new HashMap<>();
    public Envelope(String secret) {
        if (secret==null || secret.length()<32) throw new IllegalArgumentException("key");
        this.secret=secret;
    }
    public String sign(Message msg) {
        String encoded=Base64.getUrlEncoder().withoutPadding().encodeToString(msg.body().getBytes(StandardCharsets.UTF_8));
        String data=String.join("|","1",msg.id().toString(),""+msg.time(),Inputs.name(msg.source()),Inputs.name(msg.type()),encoded);
        if (data.length()>4096) throw new IllegalArgumentException("invalid");
        return data+"|"+Identifier.sign(secret,data.getBytes(StandardCharsets.UTF_8));
    }
    public synchronized Optional<Message> verify(String frame,long now) {
        if (frame==null || frame.length()>4200) return Optional.empty();
        String[] fields=frame.split("\\|",-1);
        if (fields.length!=7 || !fields[0].equals("1")) return Optional.empty();
        String data=frame.substring(0,frame.lastIndexOf('|'));
        String expected=Identifier.sign(secret,data.getBytes(StandardCharsets.UTF_8));
        if (!MessageDigest.isEqual(expected.getBytes(StandardCharsets.US_ASCII),fields[6].getBytes(StandardCharsets.US_ASCII)))
            return Optional.empty();
        try {
            var id=UUID.fromString(fields[1]);
            long stamp=Long.parseLong(fields[2]);
            if (stamp<now-30000 || stamp>now+5000 || seen.containsKey(id)) return Optional.empty();
            if (seen.size()>=8192) seen.values().removeIf(t->t<now-30000);
            if (seen.size()>=8192) return Optional.empty();
            var msg=new Message(id,stamp,Inputs.name(fields[3]),Inputs.name(fields[4]),
                    new String(Base64.getUrlDecoder().decode(fields[5]),StandardCharsets.UTF_8));
            seen.put(id,stamp);
            return Optional.of(msg);
        } catch (IllegalArgumentException ex) { return Optional.empty(); }
    }
}
