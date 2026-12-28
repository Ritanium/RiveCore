package dev.rive.common;

import dev.rive.api.PermissionService.*;
import java.util.*;
import static dev.rive.common.Inputs.*;

public final class Policy {
    public record Rank(String id, int weight, String prefix, String suffix, String color) {}
    public record Rule(String owner, String pattern, boolean allow, Map<String,String> context, long expiry) {
        public Rule { context = Map.copyOf(context); }
        boolean matches(String key, Map<String,String> current, long now) {
            return now < expiry && current.entrySet().containsAll(context.entrySet())
                    && (pattern.equals(key) || pattern.equals("*")
                    || pattern.endsWith(".*") && key.startsWith(pattern.substring(0,pattern.length()-1)));
        }
    }
    public record Grant(UUID id, UUID player, String rank, String issuer, String reason, long created,
                        long starts, long ends, String scope, String revokedBy, long revokedAt) {
        public String status(long now) {
            if (revokedAt != 0) return "revoked";
            return now < starts ? "scheduled" : now >= ends ? "expired" : "active";
        }
    }
    public record Graph(Map<String,Rank> ranks, Map<String,Set<String>> parents, List<Rule> rules) {
        public Graph {
            ranks = Map.copyOf(ranks);
            if (!ranks.containsKey("default")) throw new IllegalArgumentException("invalid");
            var graph = new TreeMap<String,Set<String>>();
            var pending = new HashMap<String,Integer>();
            var children = new HashMap<String,List<String>>();
            for (String id : ranks.keySet()) {
                var set = Set.copyOf(parents.getOrDefault(id,Set.of()));
                if (!ranks.keySet().containsAll(set)) throw new IllegalArgumentException("unknown");
                graph.put(id,set);
                pending.put(id,set.size());
                for (String parent : set) children.computeIfAbsent(parent,x -> new ArrayList<>()).add(id);
            }
            var queue = new ArrayDeque<String>();
            pending.forEach((id,n) -> { if (n == 0) queue.add(id); });
            int visited = 0;
            while (!queue.isEmpty()) {
                visited++;
                for (String child : children.getOrDefault(queue.remove(),List.of()))
                    if (pending.merge(child,-1,Integer::sum)==0) queue.add(child);
            }
            if (visited != ranks.size()) throw new IllegalArgumentException("cycle");
            parents = Map.copyOf(graph);
            rules = List.copyOf(rules);
        }
        /** Includes all inherited ranks, even when the grant itself has not yet started. */
        public int ceiling(String id) {
            Set<String> visited = new HashSet<>();
            var queue = new ArrayDeque<String>();
            queue.add(id);
            int weight = Integer.MIN_VALUE;
            while (!queue.isEmpty()) {
                String current = queue.remove();
                if (!visited.add(current)) continue;
                weight = Math.max(weight,get(current).weight());
                queue.addAll(parents.get(current));
            }
            return weight;
        }
        public Rank get(String id) {
            var rank = ranks.get(id);
            if (rank == null) throw new IllegalArgumentException("rank");
            return rank;
        }
    }
    public record Account(UUID id, Graph graph, List<Rule> direct, List<Grant> grants) {
        public Account { direct = List.copyOf(direct); grants = List.copyOf(grants); }
        public Policy at(Map<String,String> context, long now) { return new Policy(this,context,now); }
    }
    private record Candidate(Rule rule, int depth, int weight) {}
    private static final Comparator<Candidate> ORDER = Comparator
            .comparingInt((Candidate c) -> c.rule.pattern.endsWith("*") ? c.rule.pattern.length() : 1000)
            .thenComparingInt(c -> c.rule.context.size())
            .thenComparingInt(c -> -c.depth)
            .thenComparingInt(Candidate::weight)
            .thenComparing(c -> !c.rule.allow)
            .thenComparing(c -> c.rule.owner);
    private final List<Candidate> entries = new ArrayList<>();
    private final Map<String,String> context;
    private final long now;
    private long next = Long.MAX_VALUE;
    private final Rank primary;
    private final int authority;
    private Policy(Account account, Map<String,String> context, long now) {
        this.context = Map.copyOf(context);
        this.now = now;
        var graph = account.graph;
        var depth = new HashMap<String,Integer>();
        depth.put("default",0);
        for (var g : account.grants) {
            if (g.revokedAt!=0 || !g.scope.equals("*") && !g.scope.equals(context.get("server"))) continue;
            if (g.starts>now) next = Math.min(next,g.starts);
            if (g.ends>now) next = Math.min(next,g.ends);
            if (g.status(now).equals("active")) depth.put(g.rank,0);
        }
        var order = Comparator.comparingInt(Rank::weight).thenComparing(Rank::id);
        primary = depth.keySet().stream().map(graph::get).max(order).orElseThrow();
        var queue = new ArrayDeque<>(depth.keySet());
        while (!queue.isEmpty()) {
            String child = queue.remove();
            for (String parent : graph.parents.get(child))
                if (depth.putIfAbsent(parent,depth.get(child)+1)==null) queue.add(parent);
        }
        authority = depth.keySet().stream().map(graph::get).mapToInt(Rank::weight).max().orElseThrow();
        for (var r : account.direct) add(r,-1,0);
        for (var r : graph.rules) if (depth.containsKey(r.owner)) add(r,depth.get(r.owner),graph.get(r.owner).weight);
    }
    private void add(Rule r, int depth, int weight) {
        if (r.expiry<=now) return;
        entries.add(new Candidate(r,depth,weight));
        next = Math.min(next,r.expiry);
    }
    public Rank primary() { return primary; }
    public int authority() { return authority; }
    public long expires() { return next; }
    public Result check(String key) {
        String k = node(key);
        return entries.stream().filter(c -> c.rule.matches(k,context,now)).max(ORDER)
                .map(c -> new Result(c.rule.allow ? Decision.ALLOW : Decision.DENY,c.rule.owner,c.rule.pattern,next))
                .orElse(new Result(Decision.UNSET,"","",next));
    }
    public Set<String> exactNodes() {
        var nodes = new TreeSet<String>();
        for (var c : entries) if (!c.rule.pattern.contains("*")) nodes.add(c.rule.pattern);
        return nodes;
    }
    public boolean hasWildcards() { return entries.stream().anyMatch(c -> c.rule.pattern.endsWith("*")); }
}
