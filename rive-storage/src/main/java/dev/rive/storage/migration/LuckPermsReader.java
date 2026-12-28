package dev.rive.storage.migration;

import com.google.gson.*;
import dev.rive.common.Inputs;
import dev.rive.common.Policy.Rank;
import java.util.*;
import static dev.rive.storage.migration.SourceJson.*;

/** Converts exported stored nodes. Never guesses an equivalent for a missing constraint. */
final class LuckPermsReader {
    private final Plan plan;
    private final long now;
    private final Set<String> metadata = new HashSet<>();
    LuckPermsReader(Plan plan,long now) { this.plan = plan; this.now = now; }

    void read(JsonObject root) {
        if (!root.has("groups") && !root.has("users")) throw new IllegalArgumentException("missing groups and users");
        if (root.has("tracks") && !object(root.get("tracks")).isEmpty())
            plan.warn("Promotion tracks are excluded");
        if (root.has("groups")) holders(object(root.get("groups")),true);
        if (root.has("users")) holders(object(root.get("users")),false);
    }

    private void holders(JsonObject source,boolean group) {
        int number = 0;
        for (var item : source.entrySet()) {
            String path = (group ? "groups" : "users") + "[" + number++ + "]";
            plan.validate(path,() -> {
                var data = object(item.getValue());
                String owner;
                if (group) {
                    owner = Inputs.name(item.getKey());
                    var rank = new Rank(owner,0,"","","white");
                    if (plan.ranks.putIfAbsent(owner,rank) != null) throw new IllegalArgumentException("duplicate group");
                } else {
                    var id = Plan.uuid(item.getKey());
                    owner = id.toString();
                    if (data.has("username")) plan.player(id,string(data.get("username")));
                    else plan.warn("Missing usernames keep UUID permissions without a profile");
                    if (data.has("primaryGroup")) plan.warn("Primary rank is recalculated by weight");
                }
                if (!data.has("nodes") || !data.get("nodes").isJsonArray()) throw new IllegalArgumentException("missing nodes array");
                int pos = 0;
                for (var entry : data.getAsJsonArray("nodes")) {
                    String at = path + ".nodes[" + pos++ + "]";
                    plan.validate(at,() -> node(group,owner,object(entry)));
                }
            });
        }
    }

    private static Map<String,String> contexts(JsonObject data) {
        if (!data.has("context")) return Map.of();
        var entries = new ArrayList<String>();
        for (var pair : object(data.get("context")).entrySet()) {
            var key = Inputs.name(pair.getKey());
            if (!Set.of("server","world").contains(key)) throw new IllegalArgumentException("unsupported context");
            var value = pair.getValue();
            if (value.isJsonArray()) {
                if (value.getAsJsonArray().size() != 1) throw new IllegalArgumentException("multi-valued context");
                value = value.getAsJsonArray().get(0);
            }
            entries.add(key + "=" + Inputs.name(string(value)));
        }
        return Inputs.contexts(entries.toArray(String[]::new));
    }

    private void node(boolean group,String owner,JsonObject data) {
        String key = string(data.get("key"));
        boolean flag = bool(data.get("value"));
        long end = data.has("expiry") ? Math.multiplyExact(integer(data.get("expiry")),1000L) : Long.MAX_VALUE;
        if (end <= 0) throw new IllegalArgumentException("invalid expiry");
        if (end <= now) { plan.expired++; return; }
        var context = contexts(data);
        String type = data.has("type") ? string(data.get("type")) : key.startsWith("group.") ? "inheritance" : "permission";
        switch (type) {
            case "permission" -> plan.rule(group ? "rank" : "user",owner,key,flag,context,end);
            case "inheritance" -> {
                if (!key.startsWith("group.") || !flag) throw new IllegalArgumentException("invalid or negative inheritance");
                String parent = Inputs.name(key.substring(6));
                if (group) {
                    if (!context.isEmpty() || end != Long.MAX_VALUE)
                        throw new IllegalArgumentException("scoped or temporary group parent");
                    if (!plan.parents.add(new Plan.Edge(owner,parent))) throw new IllegalArgumentException("duplicate parent");
                } else {
                    if (context.containsKey("world")) throw new IllegalArgumentException("world-scoped grant");
                    plan.grant(Plan.uuid(owner),parent,context.getOrDefault("server","*"),end);
                }
            }
            case "prefix","suffix","weight" -> {
                if (!group || !flag || !context.isEmpty() || end != Long.MAX_VALUE || !key.startsWith(type+"."))
                    throw new IllegalArgumentException("unsupported metadata scope");
                if (!metadata.add(owner+"."+type)) throw new IllegalArgumentException("multiple values for rank metadata");
                var old = plan.ranks.get(owner);
                String[] fields = key.split("\\.",3);
                if (fields.length<2) throw new IllegalArgumentException("invalid rank metadata");
                int priority = Integer.parseInt(fields[1]);
                String text = "";
                if (type.equals("weight")) {
                    if (fields.length!=2) throw new IllegalArgumentException("invalid weight");
                } else {
                    if (fields.length!=3) throw new IllegalArgumentException("invalid affix");
                    text = Inputs.text(fields[2]);
                    if (text.contains("<") || text.contains("§")) throw new IllegalArgumentException("unsafe formatted affix");
                    if (text.contains("&")) plan.warn("Ampersand formatting remains literal text");
                }
                plan.ranks.put(owner,new Rank(owner,type.equals("weight") ? priority : old.weight(),
                        type.equals("prefix") ? text : old.prefix(),type.equals("suffix") ? text : old.suffix(),old.color()));
            }
            default -> throw new IllegalArgumentException("unsupported node type");
        }
    }
}
