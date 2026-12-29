package dev.rive.paper;

import dev.rive.api.NetworkService.Server;
import java.util.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ServerGroupsTest {
    private final YamlConfiguration cfg=new YamlConfiguration();
    ServerGroupsTest() {cfg.set("servers",List.of("hub","east","west","creative"));}
    private static Server server(String id,int online,int max) {return new Server(id,100,online,max,20);}
    @Test void directDestinationsDoNotRequireNetworkRegistration() {
        var routes=new ServerGroups(cfg);
        assertEquals("east",routes.select("EAST","hub",List.of()));
        assertFalse(routes.choices("hub").contains("hub"));
        assertThrows(IllegalArgumentException.class,()->routes.select("hub","hub",List.of()));
        assertThrows(IllegalArgumentException.class,()->routes.select("foreign","hub",List.of()));
    }
    @Test void groupSelectionUsesOccupancyThenIdAndExcludesTheOrigin() {
        cfg.set("groups.games",List.of("hub","west","east"));
        cfg.set("groups.start",List.of("hub"));
        var routes=new ServerGroups(cfg);
        assertEquals(List.of("creative","east","west","#games"),routes.choices("hub"));
        assertEquals("west",routes.select("#GAMES","hub",List.of(server("creative",0,100),
                server("hub",0,20),server("west",10,100),server("east",3,20))));
        assertEquals("east",routes.select("#games","hub",List.of(server("west",10,100),server("east",2,20))));
        assertThrows(IllegalArgumentException.class,()->routes.select("#games","hub",
                List.of(server("west",20,20),server("east",0,0),server("hub",0,20))));
        assertThrows(IllegalArgumentException.class,()->routes.select("#games","hub",List.of()));
    }
    @Test void rejectMalformedGroupsAndUnknownMembers() {
        for (var value:List.of(List.of("other"),List.of("hub","Hub"),List.of(),List.of(42),"hub")) {
            cfg.set("groups.games",value);
            assertThrows(IllegalArgumentException.class,()->new ServerGroups(cfg));
        }
        cfg.set("groups.games",List.of("hub"));
        cfg.set("groups.Games",List.of("east"));
        assertThrows(IllegalArgumentException.class,()->new ServerGroups(cfg));
    }
}
