package dev.rive.paper;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

/** Main-thread claims cover the interval from command dispatch to the SQL callback. */
final class Aliases {
    record Alias(String name,String rank,String command) {}
    record Request(UUID owner,Alias alias) {}
    private final Map<UUID,Alias> active=new HashMap<>();
    private final Map<UUID,Request> pending=new HashMap<>();
    private final Map<String,UUID> names=new HashMap<>();
    private final Set<String> reserved=new HashSet<>();
    private final String prefix;

    Aliases(String prefix,List<String> reserved) {
        if (!prefix.matches("[A-Za-z0-9_]{1,11}")) throw new IllegalArgumentException("random-prefix");
        this.prefix=prefix;
        reserved.forEach(s->this.reserved.add(key(s.trim())));
    }
    private static String key(String name) {return name.toLowerCase(Locale.ROOT);}
    String random() {return prefix+ThreadLocalRandom.current().nextInt(10000,100000);}
    Alias get(UUID id) {return active.get(id);}
    UUID find(String name) {
        UUID id=names.get(key(name));
        var current=active.get(id);
        return current!=null && current.name().equalsIgnoreCase(name)?id:null;
    }
    Request begin(UUID owner,Alias alias) {
        if (pending.containsKey(owner)) throw new IllegalArgumentException("conflict");
        if (alias!=null) {
            var name=key(alias.name());
            if (!alias.name().matches("[A-Za-z0-9_]{3,16}") || reserved.contains(name))
                throw new IllegalArgumentException("invalid");
            var previous=names.putIfAbsent(name,owner);
            if (previous!=null && !previous.equals(owner)) throw new IllegalArgumentException("conflict");
        }
        var claim=new Request(owner,alias);
        pending.put(owner,claim);
        return claim;
    }
    // Compare by identity. A reconnect can submit an identical request.
    boolean finish(Request claim,boolean apply) {
        UUID id=claim.owner();
        if (pending.get(id)!=claim) return false;
        pending.remove(id);
        var old=active.get(id);
        var next=claim.alias();
        if (apply) {
            clear(id);
            if (next!=null) {
                active.put(id,next);
                names.put(key(next.name()),id);
            }
        } else if (next!=null && (old==null || !old.name().equalsIgnoreCase(next.name()))) {
            names.remove(key(next.name()),id);
        }
        return true;
    }
    void clear(UUID id) {
        var old=active.remove(id);
        var claim=pending.get(id);
        if (old!=null && (claim==null || claim.alias()==null || !old.name().equalsIgnoreCase(claim.alias().name())))
            names.remove(key(old.name()),id);
    }
    UUID joined(String realName) {
        UUID id=names.get(key(realName));
        if (id==null) return null;
        var claim=pending.get(id);
        if (claim!=null && claim.alias()!=null && claim.alias().name().equalsIgnoreCase(realName)) finish(claim,false);
        if (find(realName)==null) return null;
        clear(id);
        return id;
    }
    void leave(UUID id) {
        var claim=pending.get(id);
        if (claim!=null) finish(claim,false);
        clear(id);
    }
}
