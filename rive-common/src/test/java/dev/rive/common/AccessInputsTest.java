package dev.rive.common;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AccessInputsTest {
    @Test void protectionAcceptsCaseButRejectsAbbreviationsAndNonStrings() {
        String id="abcdef00-aaaa-bbbb-cccc-dddddddddddd";
        assertEquals(Set.of(id),Inputs.protectedIds(List.of(id,id.toUpperCase(Locale.ROOT))));
        assertEquals(id,new Actor(id.toUpperCase(Locale.ROOT),"Staff").id());
        assertThrows(IllegalArgumentException.class,()->Inputs.protectedIds(List.of("1-2-3-4-5")));
        assertThrows(IllegalArgumentException.class,()->Inputs.protectedIds(List.of(id,1)));
    }
    @Test void routeOverridesRequireAConcretePermission() {
        assertEquals("site.command",Inputs.commandNode("Site.Command"));
        for (Object value:List.of("", " ", "site.*", "*", "site..test", true, 1))
            assertThrows(IllegalArgumentException.class,()->Inputs.commandNode(value));
    }
}
