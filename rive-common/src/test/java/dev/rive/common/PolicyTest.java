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
    @Test void exactAndNestedRulesRespectBoundariesAndTime() {
        var graph=new Graph(ranks,Map.of("mod",Set.of("staff")),List.of(
            new Rule("default","*",false,Map.of(),Long.MAX_VALUE),
            new Rule("staff","shop.*",true,Map.of(),Long.MAX_VALUE),
            new Rule("mod","shop.admin.*",false,Map.of(),Long.MAX_VALUE),
            new Rule("mod","shop.admin.open",true,Map.of("world","spawn"),25)));
        var account=new Account(user,graph,List.of(),List.of(grant));
        var snapshot=account.at(ctx,15);
        assertFalse(snapshot.check("shop").allowed());
        assertFalse(snapshot.check("shopping.use").allowed());
        assertTrue(snapshot.check("shop.admin").allowed());
        assertFalse(snapshot.check("shop.admin.edit").allowed());
        assertTrue(snapshot.check("SHOP.ADMIN.OPEN").allowed());
        assertEquals(25,snapshot.check("shop.admin.open").validUntil());
        assertFalse(account.at(ctx,25).check("shop.admin.open").allowed());
        assertFalse(account.at(Map.of("server","hub","world","other"),15).check("shop.admin.open").allowed());
        assertFalse(account.at(ctx,100).check("shop.use").allowed());
    }
    @Test void indexedResultsAgreeWithLinearEvaluation() {
        var patterns=List.of("*","pkg.*","pkg.a.*","pkg.a.one","pkg.one","pkg.b","other.*");
        var queries=List.of("pkg","pkg.*","pkg.a","pkg.a.one","pkg.a.two","pkg.a.b.c","pkg.one","pkg.b","other","other.key","else");
        var contexts=List.of(Map.<String,String>of(),Map.of("world","spawn"),Map.of("world","other"),ctx);
        var random=new Random(1177);
        var order=Comparator.comparingInt((Rule r)->r.pattern().endsWith("*")?r.pattern().length():1000)
                .thenComparingInt(r->r.context().size()).thenComparingInt(r->switch(r.owner()){
                    case "user" -> 1;case "staff" -> -1;default -> 0;})
                .thenComparingInt(r->ranks.containsKey(r.owner())?ranks.get(r.owner()).weight():0)
                .thenComparing(r->!r.allow()).thenComparing(Rule::owner);
        for (int round=0;round<80;round++) {
            var rules=new ArrayList<Rule>();
            for(int i=0;i<60;i++) rules.add(new Rule(List.of("default","staff","mod","user").get(random.nextInt(4)),
                    patterns.get(random.nextInt(patterns.size())),random.nextBoolean(),
                    contexts.get(random.nextInt(contexts.size())),random.nextInt(50)));
            var graph=new Graph(ranks,Map.of("mod",Set.of("staff")),rules.stream().filter(r->!r.owner().equals("user")).toList());
            var account=new Account(user,graph,rules.stream().filter(r->r.owner().equals("user")).toList(),List.of(grant));
            for(var context:List.of(ctx,Map.of("server","hub","world","other"))) {
                var snapshot=account.at(context,20);
                for (var query:queries) {
                    var expected=rules.stream().filter(r->r.expiry()>20 && context.entrySet().containsAll(r.context().entrySet()))
                            .filter(r->r.pattern().equals("*") || r.pattern().equals(query) ||
                                    r.pattern().endsWith(".*") && query.startsWith(r.pattern().substring(0,r.pattern().length()-1)))
                            .max(order);
                    var actual=snapshot.check(query);
                    assertEquals(expected.map(Rule::allow).orElse(false),actual.allowed());
                    assertEquals(expected.map(Rule::owner).orElse(""),actual.source());
                    assertEquals(expected.map(Rule::pattern).orElse(""),actual.pattern());
                }
            }
        }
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
