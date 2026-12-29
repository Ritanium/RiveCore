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
        r.add("economy","balance","[player] [currency]",c -> target(c,0,id ->
                c.account(id,ledger.balance(id,c.opt(1,base)),n->c.line(Ledger.format(n)+" "+c.opt(1,base)))));
        r.add("economy","pay","<player> <amount> [currency]",c -> {
            var actor=c.actor();
            long amount=Ledger.parse(c.arg(1));
            c.await(app.profiles.lookup(c.arg(0)),p -> c.await(ledger.pay(UUID.randomUUID(),actor,p.orElseThrow().id(),
                    amount,c.opt(2,base)),t -> c.say("done",t.id())));
        });
        r.add("economy","paytoggle","",c -> c.await(ledger.toggle(c.player().getUniqueId()),c::line));
        r.add("economy","baltop","command.baltop","[currency]",c -> c.await(ledger.top(c.opt(0,base)),c::line),c->units.keySet());
        r.add("economy","transactions","[player]",c -> target(c,0,id -> c.account(id,ledger.history(id,0),rows->rows.forEach(c::line))));
        r.add("economy","eco","economy.admin","<give|take|set|reset> <player> [amount] [currency]",c -> {
            boolean reset=c.arg(0).equals("reset");
            c.await(app.profiles.resolve(c.arg(1)),id->c.await(ledger.adjust(c.actor(),id,c.arg(0),
                    reset?0:Ledger.parse(c.arg(2)),c.opt(reset?2:3,base)),n->c.line(Ledger.format(n))));
        },c->c.args.length<=1?List.of("give","take","set","reset"):c.names());
    }
    private void target(Routes.Call c,int pos,java.util.function.Consumer<UUID> then) {
        if (c.args.length<=pos) then.accept(c.player().getUniqueId());
        else c.await(app.profiles.resolve(c.arg(pos)),id -> {
            if (!(c.sender instanceof Player p) || !p.getUniqueId().equals(id)) c.require(c.entry.node()+".others");
            then.accept(id);
        });
    }
}
