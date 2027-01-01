package dev.rive.common;

import dev.rive.api.PermissionService.*;
import java.util.*;
import java.util.function.Supplier;
import java.util.stream.Stream;
import static dev.rive.common.Inputs.*;

public final class Policy {
    public record Rank(String id,int weight,String prefix,String suffix,String color,Map<String,String> metadata) {
        public Rank(String id,int weight,String prefix,String suffix,String color) {
            this(id,weight,prefix,suffix,color,Map.of());
        }
        public Rank {
            metadata=Map.copyOf(metadata);
            metadata.forEach((key,value)->validateMetadata(id,key,value));
        }
        public static void validateMetadata(String id,String key,String value) {
            if (!name(key).equals(key)) throw new IllegalArgumentException("invalid");
            text(value);
            if (Set.of("hidden","staff","donor").contains(key)) bool(value);
            if (id.equals("default") && key.equals("hidden") && value.equals("true"))
                throw new IllegalArgumentException("invalid");
        }
        public boolean hidden() { return "true".equals(metadata.get("hidden")); }
        public String displayName() { return metadata.getOrDefault("display_name",id); }
    }
    public record Rule(String owner, String pattern, boolean allow, Map<String,String> context, long expiry) {
        public Rule { context = Map.copyOf(context); }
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
    /** Same direct grant selection for presentation and permissions, before inheritance expansion. */
    public record Ranks(Rank primary,Rank presentation,long next) {}
    private static final Comparator<Rank> RANK_ORDER=Comparator.comparingInt(Rank::weight).thenComparing(Rank::id);
    public record Account(UUID id, Graph graph, List<Rule> direct, List<Grant> grants) {
        public Account { direct = List.copyOf(direct); grants = List.copyOf(grants); }
        public Policy at(Map<String,String> context, long now) { return new Policy(this,context,now); }
        /** Rank reads do not need to traverse parents or construct permission candidates. */
        public Ranks ranksAt(Map<String,String> context,long now) {return select(context,now,null);}
        private Ranks select(Map<String,String> context,long now,Map<String,Integer> depth) {
            Rank primary=graph.get("default"),presentation=primary;
            if (depth!=null) depth.put(primary.id(),0);
            long next=Long.MAX_VALUE;
            for (var g:grants) {
                if (g.revokedAt!=0 || !g.scope.equals("*") && !g.scope.equals(context.get("server"))) continue;
                if (g.starts>now) next=Math.min(next,g.starts);
                if (g.ends>now) next=Math.min(next,g.ends);
                if (!g.status(now).equals("active")) continue;
                var rank=graph.get(g.rank);
                if (depth!=null) depth.put(g.rank,0);
                if (RANK_ORDER.compare(rank,primary)>0) primary=rank;
                if (!rank.hidden() && RANK_ORDER.compare(rank,presentation)>0) presentation=rank;
            }
            return new Ranks(primary,presentation,next);
        }
    }
    private record Candidate(Rule rule, int depth, int weight) {}
    private static final Comparator<Candidate> ORDER = Comparator
            .comparingInt((Candidate c) -> c.rule.pattern.endsWith("*") ? c.rule.pattern.length() : 1000)
            .thenComparingInt(c -> c.rule.context.size())
            .thenComparingInt(c -> -c.depth)
            .thenComparingInt(Candidate::weight)
            .thenComparing(c -> !c.rule.allow)
            .thenComparing(c -> c.rule.owner);
    private final Map<String,Candidate> winners = new HashMap<>();
    private final Set<String> exact = new HashSet<>();
    private boolean wildcard;
    private final Map<String,String> context;
    private final long now;
    private long next = Long.MAX_VALUE;
    private final Rank primary,presentation;
    private final int authority;
    private Policy(Account account, Map<String,String> context, long now) {
        this.context = Map.copyOf(context);
        this.now = now;
        var graph = account.graph;
        var depth = new HashMap<String,Integer>();
        var ranks=account.select(this.context,now,depth);
        primary=ranks.primary();
        presentation=ranks.presentation();
        next=ranks.next();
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
        next = Math.min(next,r.expiry);
        if (!r.pattern.endsWith("*")) exact.add(r.pattern);
        if (!context.entrySet().containsAll(r.context.entrySet())) return;
        if (r.pattern.endsWith("*")) wildcard=true;
        var candidate=new Candidate(r,depth,weight);
        var prior=winners.get(r.pattern);
        if (prior==null || ORDER.compare(candidate,prior)>0) winners.put(r.pattern,candidate);
    }
    public Rank primary() { return primary; }
    public Rank presentation() { return presentation; }
    public int authority() { return authority; }
    public long expires() { return next; }
    private Candidate match(String k) {
        var match=winners.get(k);
        if (match==null && wildcard) {
            // Exact first, then complete namespace boundaries from most to least specific.
            for (int i=k.lastIndexOf('.');i>0 && match==null;i=k.lastIndexOf('.',i-1))
                match=winners.get(k.substring(0,i)+".*");
            if (match==null) match=winners.get("*");
        }
        return match;
    }
    public Result check(String key) {
        var match=match(node(key));
        if (match==null) return new Result(Decision.UNSET,"","",next);
        var rule=match.rule;
        return new Result(rule.allow?Decision.ALLOW:Decision.DENY,rule.owner,rule.pattern,next);
    }
    /** Concrete permissions in deterministic application order. Only consult the live registry for active wildcards. */
    public Map<String,Boolean> expandPermissions(Supplier<Stream<String>> registered) {
        var permissions=new TreeMap<String,Boolean>();
        for (String key:exact) resolve(permissions,node(key));
        if (wildcard) registered.get().sequential().forEach(name->{
            String key=name.toLowerCase(Locale.ROOT);
            if (key.indexOf('*')<0 && validNode(key)) resolve(permissions,key);
        });
        return permissions;
    }
    private void resolve(Map<String,Boolean> permissions,String key) {
        var match=match(key);
        if (match!=null) permissions.put(key,match.rule.allow);
    }
    public Set<String> exactNodes() {return new TreeSet<>(exact);}
    public boolean hasWildcards() {return wildcard;}
}
