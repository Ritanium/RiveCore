package dev.rive.paper;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PlaceholderAccessTest {
    @Test void privateValuesRequireTheRightViewer() {
        for(var key:List.of("first_join","last_seen","playtime","balance","balance_formatted","vanished")) {
            assertTrue(PlaceholderAccess.allowed(key,true,false,n->false));
            assertFalse(PlaceholderAccess.allowed(key,false,false,n->false));
        }
        assertFalse(PlaceholderAccess.allowed("punishment_count",true,false,n->false));
        assertFalse(PlaceholderAccess.allowed("reports_open",true,false,n->false));
        assertFalse(PlaceholderAccess.allowed("unknown",false,false,n->true));
        var staff=Set.of("rivecore.punishment.history","rivecore.command.balance.others");
        assertTrue(PlaceholderAccess.allowed("punishment_count",false,false,staff::contains));
        assertFalse(PlaceholderAccess.allowed("reports_open",false,false,staff::contains));
        assertTrue(PlaceholderAccess.allowed("balance",false,false,staff::contains));
        assertFalse(PlaceholderAccess.allowed("balance",false,true,staff::contains));
        assertTrue(PlaceholderAccess.allowed("balance",false,true,n->true));
    }
}
