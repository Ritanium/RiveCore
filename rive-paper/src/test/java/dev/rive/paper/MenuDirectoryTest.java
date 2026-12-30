package dev.rive.paper;

import java.util.*;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MenuDirectoryTest {
    private static final MenuDirectory.Layout LAYOUT=new MenuDirectory.Layout(2,0,2,4,6,8);
    private static final List<String> NAMES=IntStream.range(0,22).mapToObj(i->"Town_"+i).toList();

    @Test void searchesTheFullListAndRestoresTheUnfilteredPage() {
        var original=MenuDirectory.FIRST.step(2);
        var search=original.search("  TOWN_1 ");
        assertEquals(NAMES.get(1),search.slice(NAMES,LAYOUT,s->true).entries().getFirst());
        assertTrue(search.slice(NAMES,LAYOUT,s->true).more());
        assertEquals(List.of("Town_18","Town_19"),search.step(1).slice(NAMES,LAYOUT,s->true).entries());
        assertEquals(original,search.step(1).search("town_2").back());
        assertEquals(original,search.search("  "));
        assertEquals(NAMES.subList(18,22),search.back().slice(NAMES,LAYOUT,s->true).entries());
    }

    @Test void permissionsControlPageSizeAndNavigation() {
        var visible=new HashSet<>(NAMES.subList(4,13));
        var exact=MenuDirectory.FIRST.slice(NAMES,LAYOUT,visible::contains);
        assertEquals(NAMES.subList(4,13),exact.entries());
        assertFalse(exact.more());
        assertThrows(UnsupportedOperationException.class,()->exact.entries().clear());
        visible.add("Town_21");
        assertTrue(MenuDirectory.FIRST.slice(NAMES,LAYOUT,visible::contains).more());
        assertEquals(List.of("Town_21"),MenuDirectory.FIRST.step(1).slice(NAMES,LAYOUT,visible::contains).entries());
        visible.clear();
        assertTrue(MenuDirectory.FIRST.step(1).slice(NAMES,LAYOUT,visible::contains).entries().isEmpty());
    }

    @Test void playerEntriesKeepTheirOriginalIdentityAndRefreshVisibilityOnNavigation() {
        record Connection(String name) {}
        var first=new Connection("Alex");
        var replacement=new Connection("Alex");
        var hidden=new Connection("Alexander");
        var query=MenuDirectory.FIRST.search("aLeX");
        var page=query.slice(List.of(hidden,first),LAYOUT,Connection::name,target->target!=hidden);
        assertSame(first,page.entries().getFirst());
        var updated=query.slice(List.of(replacement,hidden),LAYOUT,Connection::name,target->target!=hidden);
        assertSame(replacement,updated.entries().getFirst());
        assertNotSame(page.entries().getFirst(),updated.entries().getFirst());
        assertEquals(1,updated.entries().size());
    }

    @Test void filtersAreLiteralAndBounded() {
        for (var query:List.of(".*","%","[a-z]","<red>"))
            assertTrue(MenuDirectory.FIRST.search(query).slice(NAMES,LAYOUT,s->true).entries().isEmpty());
        assertThrows(IllegalArgumentException.class,()->MenuDirectory.FIRST.search("a".repeat(65)));
        assertThrows(IllegalArgumentException.class,()->MenuDirectory.FIRST.search("x\ny"));
        assertThrows(IllegalArgumentException.class,()->MenuDirectory.FIRST.step(-1));
    }

    @Test void validatesFooterAndInventoryGeometry() {
        assertEquals(45,new MenuDirectory.Layout(6,0,2,4,6,8).capacity());
        for (int rows:List.of(1,7)) assertThrows(IllegalArgumentException.class,()->new MenuDirectory.Layout(rows,0,2,4,6,8));
        for (int slot:List.of(-1,0,2,4,6,9)) assertThrows(IllegalArgumentException.class,()->new MenuDirectory.Layout(3,0,2,4,6,slot));
    }
}
