package dev.rive.paper;

import dev.rive.storage.CommandUses.Rule;
import java.lang.reflect.Proxy;
import java.util.*;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import net.milkbowl.vault.economy.EconomyResponse.ResponseType;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class VaultPaymentsTest {
    private final List<String> calls=new ArrayList<>();
    private final Rule rule=new Rule(125,"",0,"Fixture");
    private int digits=2;
    private boolean denied,refundRejected;
    private double charged=1.25;

    private Economy provider() {
        return (Economy)Proxy.newProxyInstance(getClass().getClassLoader(),new Class<?>[]{Economy.class},
                (instance,method,args) -> switch (method.getName()) {
                    case "getName" -> "Fixture";
                    case "isEnabled" -> true;
                    case "fractionalDigits" -> digits;
                    case "withdrawPlayer" -> {
                        calls.add("withdraw "+args[1]);
                        yield new EconomyResponse(charged,0,denied?ResponseType.FAILURE:ResponseType.SUCCESS,"");
                    }
                    case "depositPlayer" -> {
                        calls.add("refund "+args[1]);
                        yield new EconomyResponse((double)args[1],0,refundRejected?ResponseType.FAILURE:ResponseType.SUCCESS,"");
                    }
                    default -> throw new AssertionError(method);
                });
    }

    @Test void missingWrongAndUnsupportedProvidersNeverCharge() {
        assertThrows(IllegalArgumentException.class,()->VaultPayments.charge(null,null,rule,()->fail()));
        assertThrows(IllegalArgumentException.class,()->VaultPayments.charge(provider(),null,new Rule(125,"",0,"Other"),()->fail()));
        digits=1;
        assertThrows(IllegalArgumentException.class,()->VaultPayments.charge(provider(),null,rule,()->fail()));
        digits=2;
        assertThrows(IllegalArgumentException.class,()->VaultPayments.charge(provider(),null,new Rule(Long.MAX_VALUE,"",0,"Fixture"),()->fail()));
        assertTrue(calls.isEmpty());
    }

    @Test void successAndDeniedDebitAreDistinct() {
        VaultPayments.charge(provider(),null,rule,()->calls.add("applied"));
        denied=true;
        assertThrows(IllegalArgumentException.class,()->VaultPayments.charge(provider(),null,rule,()->fail()));
        assertEquals(List.of("withdraw 1.25","applied","withdraw 1.25"),calls);
    }

    @Test void refundsUseTheOriginalProviderAndUncertainPaymentsCannotRetry() {
        Runnable action=()->{throw new IllegalArgumentException("limit");};
        assertThrows(IllegalArgumentException.class,()->VaultPayments.charge(provider(),null,rule,action));
        refundRejected=true;
        assertThrows(UtilityActions.UncertainCharge.class,()->VaultPayments.charge(provider(),null,rule,action));
        charged=1;
        assertThrows(UtilityActions.UncertainCharge.class,()->VaultPayments.charge(provider(),null,rule,()->fail()));
        assertEquals(List.of("withdraw 1.25","refund 1.25","withdraw 1.25","refund 1.25","withdraw 1.25"),calls);
    }
}
