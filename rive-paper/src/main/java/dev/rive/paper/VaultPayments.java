package dev.rive.paper;

import dev.rive.paper.UtilityActions.UncertainCharge;
import dev.rive.storage.CommandUses.Rule;
import java.math.BigDecimal;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;

/** Loaded only on a server running Vault. Each withdrawal and its possible refund use the same provider. */
final class VaultPayments {
    private VaultPayments() { throw new AssertionError(); }

    static void perform(OfflinePlayer player,Rule rule,Runnable action) {
        var provider=Bukkit.getServicesManager().load(Economy.class);
        charge(provider,player,rule,action);
    }

    static void charge(Economy provider,OfflinePlayer player,Rule rule,Runnable action) {
        if (provider==null || !provider.isEnabled() || !rule.external() || !rule.vaultProvider().equals(provider.getName()))
            throw new IllegalArgumentException("unavailable");
        var decimal=BigDecimal.valueOf(rule.cost(),2);
        int digits=provider.fractionalDigits();
        double amount=decimal.doubleValue();
        if (digits>=0 && decimal.stripTrailingZeros().scale()>digits || BigDecimal.valueOf(amount).compareTo(decimal)!=0
                || Math.ulp(amount)>0.01) throw new IllegalArgumentException("currency");

        EconomyResponse debit;
        try { debit=provider.withdrawPlayer(player,amount); }
        catch (RuntimeException failure) { throw new UncertainCharge("Vault withdrawal failed",failure); }
        if (debit==null || debit.type==null) throw new UncertainCharge("Missing Vault withdrawal response",null);
        if (!debit.transactionSuccess()) throw new IllegalArgumentException("funds");
        if (debit.amount!=amount) throw new UncertainCharge("Vault withdrawal amount mismatch",null);
        try {
            action.run();
        } catch (RuntimeException failure) {
            try {
                var refund=provider.depositPlayer(player,amount);
                if (refund==null || !refund.transactionSuccess() || refund.amount!=amount)
                    throw new IllegalStateException("Refund rejected or incomplete");
            } catch (RuntimeException refundFailure) {
                refundFailure.addSuppressed(failure);
                throw new UncertainCharge("Check Vault refund",refundFailure);
            }
            throw failure;
        }
    }
}
