package dev.rive.check;

import me.clip.placeholderapi.PlaceholderAPI;
import org.bukkit.Bukkit;
import java.util.Objects;

final class PlaceholderCheck {
    static void hiddenRank() {
        var player=Objects.requireNonNull(Bukkit.getPlayerExact("RiveTest"));
        var text=PlaceholderAPI.setPlaceholders(player,"%rivecore_rank%|%rivecore_rank_display%|%rivecore_rank_weight%");
        if (!text.equals("vip|Founding Member|100")) throw new IllegalStateException("Unexpected public rank");
    }
    static void run() {
        var subject=Objects.requireNonNull(Bukkit.getPlayerExact("RiveTest"));
        var viewer=Objects.requireNonNull(Bukkit.getPlayerExact("SecondTest"));
        String publicValue=PlaceholderAPI.setPlaceholders(subject,"%rivecore_rank%|%rivecore_balance%|%rivecore_vanished%");
        String own=PlaceholderAPI.setRelationalPlaceholders(subject,subject,
                "%rel_rivecore_balance_formatted%|%rel_rivecore_vanished%|%rel_rivecore_punishment_count%");
        String other=PlaceholderAPI.setRelationalPlaceholders(viewer,subject,
                "%rel_rivecore_balance_formatted%|%rel_rivecore_vanished%|%rel_rivecore_first_join%");
        if (!publicValue.equals("vip||") || !own.equals("0.00 coins|false|") || !other.equals("||"))
            throw new IllegalStateException("Unexpected placeholder authorization or format");
        if ("placeholder-overrides".equals(System.getenv("RIVE_TEST_SCENARIO"))) {
            String configured=PlaceholderAPI.setRelationalPlaceholders(viewer,subject,
                    "%rel_rivecore_playtime%|%rel_rivecore_punishment_count%|%rel_rivecore_last_seen%|%rel_rivecore_reports_open%");
            if (!configured.equals("0|0||")) throw new IllegalStateException("Unexpected configured placeholder permissions");
        }
    }
}
