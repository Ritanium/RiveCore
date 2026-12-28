package dev.rive.common;

import dev.rive.common.Policy.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PolicyTest {
    UUID user=UUID.randomUUID();
    Rank rank(String key,int weight) { return new Rank(key,weight,"","","white"); }
    Map<String,Rank> ranks=Map.of("default",rank("default",0),"mod",rank("mod",50),"staff",rank("staff",20));
    Map<String,String> ctx=Map.of("world","spawn","server","hub");
    Grant grant=new Grant(UUID.randomUUID(),user,"mod","console","test",1,10,100,"hub","",0);
    @Test void precedence() {
        var graph=new Graph(ranks,Map.of("mod",Set.of("staff")),List.of(
                new Rule("staff","tool.*",true,Map.of(),1000),
                new Rule("mod","tool.use",false,Map.of(),1000),
                new Rule("mod","tool.place",true,Map.of("world","spawn"),50)));
        var a=new Account(user,graph,List.of(new Rule("user","tool.place",false,Map.of(),500)),List.of(grant));
        assertEquals("mod",a.at(ctx,10).primary().id());
        assertFalse(a.at(ctx,10).check("tool.use").allowed());
        assertTrue(a.at(ctx,10).check("tool.other").allowed());
        assertFalse(a.at(ctx,9).check("tool.other").allowed());
        assertFalse(a.at(ctx,100).check("tool.other").allowed());
        assertTrue(a.at(ctx,10).check("tool.place").allowed());
        assertFalse(a.at(ctx,50).check("tool.place").allowed());
        assertFalse(a.at(Map.of("server","other"),20).check("tool.other").allowed());
    }
    @Test void cycles() {
        assertThrows(IllegalArgumentException.class,() -> new Graph(ranks,
                Map.of("mod",Set.of("staff"),"staff",Set.of("mod")),List.of()));
    }
    @Test void duration() {
        assertEquals(30000,Inputs.until("30s",0));
        assertEquals(31536000000L,Inputs.until("1y",0));
        assertThrows(IllegalArgumentException.class,()->Inputs.until("0d",0));
        assertThrows(IllegalArgumentException.class,()->Inputs.node("foo.*.bar"));
    }
}
