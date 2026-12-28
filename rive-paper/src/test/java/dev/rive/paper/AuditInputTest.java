package dev.rive.paper;

import dev.rive.api.AuditService.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AuditInputTest {
    @Test void timeBoundariesAndPlayerOperands() {
        assertTrue(AuditInput.parse("Alex").resolvePlayer());
        assertTrue(AuditInput.parse("staff","Alex").resolvePlayer());
        assertFalse(AuditInput.parse("staff","console").resolvePlayer());
        assertEquals("staff",AuditInput.parse("player","staff").value());
        var input=AuditInput.parse("server","arena","until=1970-01-01T00:00:02Z","from=1970-01-01T00:00:01Z");
        assertEquals(new Query(Field.SERVER,"arena",1000,2000,20),input.query(input.value()));
        assertEquals(Field.ALL,AuditInput.parse("from=2026-01-01T00:00:00Z").field());
        assertEquals(Field.ACTION,AuditInput.parse("action","grant.create").field());
    }
    @Test void rejectsUnknownDuplicateOrReversedDates() {
        for (var value:new String[]{"from=bad","extra=2","server","player","action","staff"})
            assertThrows(IllegalArgumentException.class,()->AuditInput.parse(value));
        String time="2026-01-01T00:00:00Z";
        assertThrows(IllegalArgumentException.class,()->AuditInput.parse("from="+time,"from="+time));
        assertThrows(IllegalArgumentException.class,()->AuditInput.parse("from="+time,"until="+time).query(""));
    }
}
