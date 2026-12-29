package dev.rive.storage.migration;

import dev.rive.common.Inputs;
import dev.rive.common.Policy.Rank;
import java.util.*;

/** Internal staging data. Hold only validated values, never callbacks or input SQL. */
final class Plan {
    record Rule(String kind, String owner, String node, String context) {}
    record Entry(boolean allowed, long expiry) {}
    record Edge(String child, String parent) {}
    record Membership(UUID player, String rank, String scope) {}

    final Map<String, Rank> ranks = new LinkedHashMap<>();
    final Map<UUID, String> players = new LinkedHashMap<>();
    final Map<Rule, Entry> rules = new LinkedHashMap<>();
    final Set<Edge> parents = new LinkedHashSet<>();
    final Map<Membership, Long> grants = new LinkedHashMap<>();
    final List<String> errors = new ArrayList<>();
    final List<String> warnings = new ArrayList<>();
    private final Set<String> names = new HashSet<>();
    record Balance(UUID player,String currency) {}
    record Destination(String server,String owner,String name) {}
    record Spot(UUID world,double x,double y,double z,float yaw,float pitch) {
        Spot {
            if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z) || !Float.isFinite(yaw)
                    || !Float.isFinite(pitch) || Math.abs(x)>29999980 || Math.abs(z)>29999980
                    || Math.abs(y)>30000000 || Math.abs(pitch)>90) throw new IllegalArgumentException("invalid coordinates");
        }
    }
    final Map<Balance,Long> balances = new LinkedHashMap<>();
    final Map<Destination,Spot> locations = new LinkedHashMap<>();
    void balance(UUID id,String currency,long amount) {
        if (amount<0 || balances.putIfAbsent(new Balance(id,Inputs.name(currency)),amount)!=null)
            throw new IllegalArgumentException("negative or duplicate balance");
    }
    void location(String server,String owner,String label,Spot spot) {
        if (locations.putIfAbsent(new Destination(Inputs.name(server),owner,Inputs.name(label)),spot)!=null)
            throw new IllegalArgumentException("duplicate location");
    }
    final List<Interchange.Row> rows = new ArrayList<>();
    record Sanction(UUID player,String kind,String scope) {}
    final Set<Sanction> activeSanctions=new HashSet<>();
    int expired;

    void problem(String path, String message) {
        if (errors.size() < 50) errors.add(path + " - " + message);
    }
    void warn(String message) {
        if (warnings.size() < 20 && !warnings.contains(message)) warnings.add(message);
    }
    void validate(String path, Runnable task) {
        try { task.run(); }
        catch (NumberFormatException | ArithmeticException ex) { problem(path,"invalid or overflowing number"); }
        catch (IllegalArgumentException ex) { problem(path,ex.getMessage()); }
    }
    static UUID uuid(String value) {
        if (!value.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"))
            throw new IllegalArgumentException("invalid UUID");
        return UUID.fromString(value);
    }
    void player(UUID id, String username) {
        if (!username.matches("[a-zA-Z0-9_]{1,16}")) throw new IllegalArgumentException("invalid username");
        if (players.putIfAbsent(id,username) != null || !names.add(username.toLowerCase(Locale.ROOT)))
            throw new IllegalArgumentException("duplicate UUID or username");
    }
    void rule(String kind,String owner,String node,boolean value,Map<String,String> context,long expiry) {
        String key = Inputs.node(node);
        if (key.equals("rivecore.policy.root")) throw new IllegalArgumentException("root is console-only");
        var rule = new Rule(kind,owner,key,Inputs.encode(context));
        if (rules.putIfAbsent(rule,new Entry(value,expiry)) != null)
            throw new IllegalArgumentException("duplicate permission in context");
    }
    void grant(UUID id,String rank,String scope,long end) {
        if (grants.putIfAbsent(new Membership(id,rank,scope),end) != null)
            throw new IllegalArgumentException("duplicate grant");
    }
    Map<String,Integer> counts() {
        var map = new LinkedHashMap<String,Integer>();
        if (!rows.isEmpty()) {
            if (!activeSanctions.isEmpty()) {
                for (var sanction:activeSanctions) map.merge(sanction.kind(),1,Integer::sum);
                map.put("expired",expired);
            }
            for (var row:rows) map.merge(row.table().table,1,Integer::sum);
            return Collections.unmodifiableMap(map);
        }
        map.put("groups",ranks.size());
        map.put("profiles",players.size());
        map.put("permissions",rules.size());
        map.put("inheritance",parents.size());
        map.put("grants",grants.size());
        map.put("expired",expired);
        if (!balances.isEmpty()) map.put("balances",balances.size());
        if (!locations.isEmpty()) map.put("locations",locations.size());
        return Collections.unmodifiableMap(map);
    }
}
