package dev.rive.paper;

import dev.rive.common.*;
import dev.rive.storage.*;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.*;
import java.util.logging.Logger;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;

@Timeout(12)
class UtilityActionsTest {
    private final Logger logger=Logger.getAnonymousLogger();
    private final UUID id=UUID.randomUUID();
    private final Actor actor=new Actor(id.toString(),"Player");
    private final BlockingQueue<Runnable> tasks=new LinkedBlockingQueue<>();
    private final CommandUses.Rule rule=new CommandUses.Rule(250,"coins",60000);
    private Database db;
    private UtilityActions actions;
    private CommandUses uses;
    private Ledger ledger;
    private int calls;

    @BeforeEach void open() {
        db=new Database(new Settings("hub","jdbc:sqlite::memory:","","",1),logger);
        db.open().join();
        var access=new Access(db,Set.of());
        ledger=new Ledger(db,Map.of("coins",new Ledger.Currency(1000,1000)),access);
        uses=new CommandUses(db,access,ledger,Clock.systemUTC());
        actions=new UtilityActions(uses,tasks::add,logger);
    }
    @AfterEach void close() {
        actions.stop().join();
        db.close();
    }
    private CompletableFuture<Void> run(Runnable action) {
        return actions.run(actor,id,"heal","rivecore.command.heal",rule,false,action);
    }
    private Runnable next() throws Exception {
        return Objects.requireNonNull(tasks.poll(4,TimeUnit.SECONDS));
    }
    private long balance() { return ledger.balance(id,"coins").join(); }

    @Test void validAndInvalidConfigs() throws Exception {
        var config=new YamlConfiguration();
        assertTrue(UtilityActions.rules(config,Set.of("heal"),ledger,"coins").isEmpty());
        config.loadFromString("command-rules: {heal: {cost: '2.50', cooldown: 1m}}");
        assertEquals(rule,UtilityActions.rules(config,Set.of("heal"),ledger,"coins").get("heal"));
        assertThrows(IllegalArgumentException.class,()->UtilityActions.rules(config,Set.of("heal"),null,""));
        assertThrows(IllegalArgumentException.class,()->UtilityActions.rules(config,Set.of(),ledger,"coins"));
        for (String value : List.of("cost: -1","cost: '1.234'","cost: '0'","cost: '10', currency: unknown",
                "cooldown: 100","cooldown: 0s","fee: '1'")) {
            config.loadFromString("command-rules: {heal: {"+value+"}}");
            assertThrows(IllegalArgumentException.class,()->UtilityActions.rules(config,Set.of("heal"),ledger,"coins"));
        }
        config.loadFromString("command-rules: {heal: {cooldown: 1m}}");
        assertEquals(0,UtilityActions.rules(config,Set.of("heal"),null,"").get("heal").cost());
    }

    @Test void successfulDeliveryDebitsOnceAndCooldownSurvivesNewSession() throws Exception {
        var pending=run(()->calls++);
        var action=next();
        assertEquals(750,balance());
        assertThrows(IllegalArgumentException.class,()->run(()->calls++));
        action.run();
        pending.join();
        assertEquals(1,calls);
        assertEquals(1,ledger.history(id,0).join().size());
        actions.quit(id);
        actions=new UtilityActions(uses,tasks::add,logger);
        assertThrows(CompletionException.class,()->run(()->calls++).join());
        var bypass=uses.reserve(actor,id,"heal","rivecore.command.heal",rule,true).join();
        uses.settle(bypass,false).join();
        assertThrows(CompletionException.class,()->uses.settle(bypass,false).join());
        assertThrows(CompletionException.class,()->run(()->calls++).join());
        assertEquals(750,balance());
    }

    @Test void failingActionDisconnectAndShutdownRefundOnlyOnce() throws Exception {
        var invalid=run(()->{throw new IllegalArgumentException("denied");});
        next().run();
        assertThrows(CompletionException.class,invalid::join);
        assertEquals(1000,balance());
        var disconnected=run(()->calls++);
        var task=next();
        actions.quit(id);
        assertThrows(CompletionException.class,disconnected::join);
        task.run();
        assertEquals(1000,balance());
        var stopped=run(()->calls++);
        var callback=next();
        actions.stop().join();
        callback.run();
        assertTrue(stopped.isCompletedExceptionally());
        assertEquals(0,calls);
        assertEquals(1000,balance());
        assertEquals(6,ledger.history(id,0).join().size());
    }

    @Test void uncertainExternalPaymentLocksTheCommandAndLeavesInternalBalancesAlone() throws Exception {
        var external=new CommandUses.Rule(100,"",0,"Fixture");
        var job=actions.run(actor,id,"heal","rivecore.command.heal",external,false,() -> {
            throw new UtilityActions.UncertainCharge("unconfirmed refund",null);
        });
        next().run();
        assertThrows(CompletionException.class,job::join);
        assertThrows(CompletionException.class,()->uses.reserve(actor,id,"heal","rivecore.command.heal",external,true).join());
        assertEquals(1000,balance());
        assertTrue(ledger.history(id,0).join().isEmpty());
    }

    @Test void lowFundsAndPendingRefundOverflowFailClosed() throws Exception {
        ledger.adjust(Actor.CONSOLE,id,"set",249,"coins").join();
        assertThrows(CompletionException.class,()->run(()->calls++).join());
        assertTrue(tasks.isEmpty());
        assertEquals(249,balance());
        ledger.adjust(Actor.CONSOLE,id,"set",Long.MAX_VALUE,"coins").join();
        var pending=run(()->{throw new IllegalArgumentException("invalid");});
        var task=next();
        var sender=UUID.randomUUID();
        assertThrows(CompletionException.class,()->ledger.pay(UUID.randomUUID(),sender,id,1,"coins").join());
        assertEquals(1000,ledger.balance(sender,"coins").join());
        assertThrows(CompletionException.class,()->ledger.adjust(Actor.CONSOLE,id,"reset",0,"coins").join());
        assertThrows(CompletionException.class,()->ledger.adjust(Actor.CONSOLE,id,"give",1,"coins").join());
        task.run();
        assertThrows(CompletionException.class,pending::join);
        assertEquals(Long.MAX_VALUE,balance());
    }
}
