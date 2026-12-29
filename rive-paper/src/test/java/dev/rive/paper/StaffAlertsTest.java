package dev.rive.paper;

import java.util.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class StaffAlertsTest {
    private final UUID viewer=UUID.randomUUID(), staff=UUID.randomUUID();
    @Test void privacyAppliesToDutyAndConnectionChanges() {
        var cfg=new YamlConfiguration();
        cfg.set("silent-players",List.of(staff.toString()));
        var alerts=new StaffAlerts(cfg);
        assertFalse(alerts.receives(viewer,staff,false,false));
        assertTrue(alerts.receives(viewer,staff,false,true));
        assertTrue(alerts.receives(staff,staff,true,false));
        assertTrue(alerts.receives(staff,viewer,false,false));
        assertFalse(alerts.receives(staff,viewer,true,false));
        assertFalse(alerts.toggle(viewer));
        assertFalse(alerts.receives(viewer,staff,true,true));
        alerts.leave(viewer);
        assertTrue(alerts.receives(viewer,staff,true,true));
        assertTrue(alerts.silent(staff));
    }
    @Test void oldConfigsWorkAndMalformedSilentIdsFailClosed() {
        var cfg=new YamlConfiguration();
        assertFalse(new StaffAlerts(cfg).silent(staff));
        for (var invalid:List.of("all",List.of(1),List.of("0-0-0-0-0"),List.of(staff.toString(),staff.toString()))) {
            cfg.set("silent-players",invalid);
            assertThrows(IllegalArgumentException.class,()->new StaffAlerts(cfg));
        }
    }
}
