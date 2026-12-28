package dev.rive.paper;

import java.util.function.Predicate;

/** A private placeholder needs a trusted viewer and the same visibility required for the matching operation. */
final class PlaceholderAccess {
    private PlaceholderAccess() { throw new AssertionError(); }
    static boolean allowed(String key,boolean self,boolean vanished,Predicate<String> has) {
        if (vanished && !self && !has.test("rivecore.staff.vanish.see")) return false;
        return switch(key) {
            case "vanished" -> self || has.test("rivecore.staff.vanish.see");
            case "balance","balance_formatted" -> self || has.test("rivecore.command.balance.others");
            case "first_join" -> self || has.test("rivecore.command.profile.others");
            case "last_seen" -> self || has.test("rivecore.command.seen.others");
            case "playtime" -> self || has.test("rivecore.command.playtime.others");
            case "punishment_count" -> has.test("rivecore.punishment.history");
            case "reports_open" -> has.test("rivecore.command.reports");
            default -> false;
        };
    }
}
