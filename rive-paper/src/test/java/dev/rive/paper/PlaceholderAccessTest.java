package dev.rive.paper;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PlaceholderAccessTest {
    @Test void privateValuesRequireTheRightViewer() {
        var access=new PlaceholderAccess(label->label.equals("history")?"rivecore.punishment.history":"rivecore.command."+label);
        for(var key:List.of("first_join","last_seen","playtime","balance","balance_formatted","vanished")) {
            assertTrue(access.allowed(key,true,false,n->false));
            assertFalse(access.allowed(key,false,false,n->false));
        }
        assertFalse(access.allowed("punishment_count",true,false,n->false));
        assertFalse(access.allowed("reports_open",true,false,n->false));
        assertFalse(access.allowed("unknown",false,false,n->true));
        var staff=Set.of("rivecore.punishment.history","rivecore.command.balance.others");
        assertTrue(access.allowed("punishment_count",false,false,staff::contains));
        assertFalse(access.allowed("reports_open",false,false,staff::contains));
        assertTrue(access.allowed("balance",false,false,staff::contains));
        assertFalse(access.allowed("balance",false,true,staff::contains));
        assertTrue(access.allowed("balance",false,true,n->true));
    }

    @Test void overridesReplaceDefaultNodesAndPermissionsAreRechecked() {
        var access=new PlaceholderAccess(label->"site."+label);
        var nodes=new HashSet<>(Set.of("rivecore.command.profile.others","rivecore.command.balance.others",
                "rivecore.command.seen.others","rivecore.command.playtime.others","rivecore.punishment.history",
                "rivecore.command.reports"));
        Map.of("first_join","profile.others","balance","balance.others","balance_formatted","balance.others",
                "last_seen","seen.others","playtime","playtime.others","reports_open","reports",
                "punishment_count","history").forEach((key,suffix)->{
            String node="site."+suffix;
            assertFalse(access.allowed(key,false,false,nodes::contains));
            nodes.add(node);
            assertTrue(access.allowed(key,false,false,nodes::contains));
            assertFalse(access.allowed(key,false,true,nodes::contains));
            nodes.remove(node);
            assertFalse(access.allowed(key,false,false,nodes::contains));
        });
    }

    @Test void missingRoutesDenyOtherAccountsAndStaffCountersEvenWithAWildcard() {
        var access=new PlaceholderAccess(label->null);
        for (var key:List.of("first_join","last_seen","balance","playtime")) {
            assertFalse(access.allowed(key,false,false,n->true));
            assertTrue(access.allowed(key,true,false,n->false));
        }
        assertFalse(access.allowed("punishment_count",true,false,n->true));
        assertFalse(access.allowed("reports_open",false,false,n->true));
    }
}
