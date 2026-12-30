package dev.rive.paper;

import java.util.*;
import java.util.function.Function;
import java.util.function.Predicate;

/** A private placeholder needs a trusted viewer and the same visibility required for the matching operation. */
final class PlaceholderAccess {
    private final Map<String,String> nodes=new HashMap<>();

    // Cache the configured nodes at startup and check the viewer on every request.
    PlaceholderAccess(Function<String,String> commandNode) {
        for (String label:List.of("balance","profile","seen","playtime","history","reports")) {
            String node=commandNode.apply(label);
            if (node==null || node.isBlank()) continue;
            boolean account=!label.equals("history") && !label.equals("reports");
            nodes.put(label,account?node+".others":node);
        }
    }
    private boolean permitted(String label,Predicate<String> has) {
        String node=nodes.get(label);
        return node!=null && has.test(node);
    }
    boolean allowed(String key,boolean self,boolean vanished,Predicate<String> has) {
        if (vanished && !self && !has.test("rivecore.staff.vanish.see")) return false;
        return switch(key) {
            case "vanished" -> self || has.test("rivecore.staff.vanish.see");
            case "balance","balance_formatted" -> self || permitted("balance",has);
            case "first_join" -> self || permitted("profile",has);
            case "last_seen" -> self || permitted("seen",has);
            case "playtime" -> self || permitted("playtime",has);
            case "punishment_count" -> permitted("history",has);
            case "reports_open" -> permitted("reports",has);
            default -> false;
        };
    }
}
