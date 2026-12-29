package dev.rive.paper;

import dev.rive.common.Actor;
import dev.rive.common.Inputs;
import dev.rive.storage.CommandUses;
import dev.rive.storage.CommandUses.Rule;
import dev.rive.storage.Ledger;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Function;
import java.util.logging.*;
import org.bukkit.configuration.ConfigurationSection;

/** Only the game thread can start or cancel the action. SQL workers own the claim lifecycle. */
final class UtilityActions {
    private final CommandUses uses;
    private final Executor main;
    private final Logger logger;
    private final Map<UUID,Job> jobs=new ConcurrentHashMap<>();
    private boolean stopping;

    UtilityActions(CommandUses uses,Executor main,Logger logger) {
        this.uses=uses;
        this.main=main;
        this.logger=logger;
    }

    static Map<String,Rule> rules(ConfigurationSection config,Set<String> labels,Ledger ledger,String base) {
        if (!config.contains("command-rules")) return Map.of();
        var section=config.getConfigurationSection("command-rules");
        if (section==null) throw new IllegalArgumentException("command-rules");
        var result=new HashMap<String,Rule>();
        for (var label:section.getKeys(false)) {
            var rule=section.getConfigurationSection(label);
            if (!labels.contains(label) || rule==null || !Set.of("cost","currency","cooldown","vault-provider").containsAll(rule.getKeys(false))
                    || rule.getKeys(false).stream().anyMatch(key -> !rule.isString(key)))
                throw new IllegalArgumentException("command-rules."+label);
            long cost=Ledger.parse(rule.getString("cost","0"));
            String currency=rule.getString("currency",base);
            long cooldown=rule.contains("cooldown")?Inputs.until(rule.getString("cooldown",""),0):0;
            if (rule.contains("vault-provider")) {
                String provider=Inputs.text(rule.getString("vault-provider",""));
                if (rule.contains("currency")) throw new IllegalArgumentException("command-rules."+label+".currency");
                result.put(label,new Rule(cost,"",cooldown,provider));
            } else {
                if (cost>0 && (ledger==null || !ledger.supports(currency)) || cost==0 && rule.contains("currency"))
                    throw new IllegalArgumentException("command-rules."+label+".currency");
                result.put(label,new Rule(cost,currency,cooldown));
            }
        }
        return Map.copyOf(result);
    }

    static final class UncertainCharge extends IllegalStateException {
        UncertainCharge(String message,Throwable cause) { super(message,cause); }
    }

    private final class Job {
        private final CompletableFuture<Void> applied=new CompletableFuture<>();
        private CompletableFuture<Void> finished;
        private boolean running;

        void cancel() {
            if (!running) applied.cancel(false);
        }

        CompletableFuture<Void> apply(CommandUses.Claim claim,Runnable action) {
            var settlement=applied.handle((unused,error) -> {
                if (error instanceof UncertainCharge) {
                    logger.log(Level.SEVERE,"Check external charge and pending command "+claim.token(),error);
                    return CompletableFuture.<Void>failedFuture(error);
                }
                return uses.settle(claim,error==null).whenComplete((ignored,failure) -> {
                    if (failure!=null) logger.log(Level.SEVERE,"Check pending command "+claim.token()
                            +" applied="+(error==null),failure);
                }).thenRun(() -> {
                    if (error!=null) throw new CompletionException(error);
                });
            }).thenCompose(Function.identity());
            if (applied.isDone()) return settlement;
            try {
                main.execute(() -> {
                    if (applied.isDone()) return;
                    running=true;
                    try {
                        if (!uses.valid(claim)) throw new IllegalArgumentException("conflict");
                        action.run();
                        applied.complete(null);
                    } catch (RuntimeException failure) {
                        applied.completeExceptionally(failure);
                    } finally { running=false; }
                });
            } catch (RuntimeException failure) { applied.completeExceptionally(failure); }
            return settlement;
        }
    }

    CompletableFuture<Void> run(Actor actor,UUID target,String label,String permission,Rule rule,boolean bypass,Runnable action) {
        UUID id=UUID.fromString(actor.id());
        var job=new Job();
        if (stopping || jobs.putIfAbsent(id,job)!=null) throw new IllegalArgumentException("limit");
        try {
            job.finished=uses.reserve(actor,target,label,permission,rule,bypass)
                    .thenCompose(claim -> job.apply(claim,action))
                    .whenComplete((unused,error) -> jobs.remove(id,job));
            return job.finished;
        } catch (RuntimeException failure) {
            jobs.remove(id,job);
            throw failure;
        }
    }

    void quit(UUID player) {
        var job=jobs.get(player);
        if (job!=null) job.cancel();
    }

    CompletableFuture<Void> stop() {
        stopping=true;
        var pending=List.copyOf(jobs.values());
        pending.forEach(Job::cancel);
        return CompletableFuture.allOf(pending.stream().map(job -> job.finished.handle((unused,error)->null))
                .toArray(CompletableFuture[]::new));
    }
}
