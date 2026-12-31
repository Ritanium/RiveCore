package dev.rive.paper;

import dev.rive.api.EconomyService;
import dev.rive.storage.Ledger;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.ServicePriority;
import java.util.*;

final class EconomyCommands {
    final Ledger ledger;
    final String base;
    final long initial;
    private final RiveCore app;
    EconomyCommands(RiveCore app) {
        this.app=app;
        var config=app.cfg.load("economy");
        base=config.getString("default");
        var units=new TreeMap<String,Ledger.Currency>();
        var section=Objects.requireNonNull(config.getConfigurationSection("currencies"));
        for (String key:section.getKeys(false))
            units.put(dev.rive.common.Inputs.name(key),new Ledger.Currency(
                    Ledger.parse(section.getString(key+".initial","")),Ledger.parse(section.getString(key+".payment-limit",""))));
        if (!units.containsKey(base)) throw new IllegalArgumentException("currency");
        initial=units.get(base).initial();
        ledger=new Ledger(app.db,units,app.access);
        Bukkit.getServicesManager().register(EconomyService.class,ledger,app,ServicePriority.Normal);
        var r=app.routes;
        r.add("economy","balance","command.balance","[player] [currency]",c -> target(c,0,id ->
                c.account(id,ledger.balance(id,c.opt(1,base)).thenCombine(app.identity.resolve(id,id.toString()),Map::entry),
                        entry->c.say("balance",entry.getValue().display(app.identity),Ledger.format(entry.getKey())+" "+c.opt(1,base)))),
                c->c.args.length==2?units.keySet():c.can(c.entry.node()+".others")?c.names():List.of());
        r.add("economy","pay","command.pay","<player> <amount> [currency]",c -> {
            var actor=c.actor();
            long amount=Ledger.parse(c.arg(1));
            c.await(app.profiles.lookup(c.arg(0)),p -> c.await(ledger.pay(UUID.randomUUID(),actor,p.orElseThrow().id(),
                    amount,c.opt(2,base)),t -> c.about("paid",p.orElseThrow().id(),p.orElseThrow().name(),
                            Ledger.format(amount)+" "+c.opt(2,base)+" • "+t.id())));
        },c->c.args.length<=1?c.names():c.args.length==3?units.keySet():List.of());
        r.add("economy","paytoggle","",c -> c.await(ledger.toggle(c.player().getUniqueId()),c::toggle));
        r.add("economy","baltop","command.baltop","[currency]",c -> {
            String currency=c.opt(0,base);
            c.await(ledger.standings(currency),rows->{
                if (rows.isEmpty()) {c.say("empty","");return;}
                c.await(app.identity.resolve(rows.stream().map(Ledger.Standing::id).toList()),names->{
                    for (var row:rows) {
                        var who=names.getOrDefault(row.id(),new Identity.Named(row.id(),row.name(),null));
                        c.say("balance",who.display(app.identity),Ledger.format(row.amount())+" "+currency);
                    }
                });
            });
        },c->units.keySet());
        r.add("economy","transactions","[player]",c -> target(c,0,id -> c.account(id,ledger.history(id,0),rows->{
            if (rows.isEmpty()) {c.say("empty","");return;}
            var ids=new HashSet<String>();
            for (var row:rows) Collections.addAll(ids,row.from().toString(),row.to().toString());
            c.resolveNames(ids,name->{
                if (!(c.sender instanceof Player viewer) || !viewer.getUniqueId().equals(id)) c.require(c.entry.node()+".others");
                for (var row:rows) c.show(c.details("Transaction").add("Action",Details.title(row.action()))
                        .add("Amount",Ledger.format(row.amount())+" "+row.currency())
                        .add("From",name.apply(row.from().toString())).add("To",name.apply(row.to().toString()))
                        .add("Date",Details.time(row.time())).add("Transaction ID",row.id()));
            });
        })));
        r.add("economy","eco","economy.admin","<give|take|set|reset> <player> [amount] [currency]",c -> {
            boolean reset=c.arg(0).equals("reset");
            c.await(app.profiles.resolve(c.arg(1)),id->c.await(ledger.adjust(c.actor(),id,c.arg(0),
                    reset?0:Ledger.parse(c.arg(2)),c.opt(reset?2:3,base)),n->c.about("balance-adjusted",id,c.arg(1),Ledger.format(n)+" "+c.opt(reset?2:3,base))));
        },c->{
            if (c.args.length<=1) return app.routes.guide.actions(c);
            if (c.args.length==2) return c.names();
            return c.args.length==(c.args[0].equals("reset")?3:4)?units.keySet():List.of();
        });
    }
    private void target(Routes.Call c,int pos,java.util.function.Consumer<UUID> then) {
        if (c.args.length<=pos) then.accept(c.player().getUniqueId());
        else c.await(app.profiles.resolve(c.arg(pos)),id -> {
            if (!(c.sender instanceof Player p) || !p.getUniqueId().equals(id)) c.require(c.entry.node()+".others");
            then.accept(id);
        });
    }
}
