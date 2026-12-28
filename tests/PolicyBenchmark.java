import dev.rive.common.Policy;
import dev.rive.common.Policy.*;
import java.util.*;
import java.util.function.LongSupplier;

/** Standalone comparison fixture, intentionally separate from server and database timing. */
public final class PolicyBenchmark {
    private static volatile long sink;
    private static final long NOW=1_800_000_000_000L;
    private static final Map<String,String> CONTEXT=Map.of("world","spawn","server","hub");

    private static void sample(String name,int iterations,LongSupplier operation) {
        long[] times=new long[7];
        long expected=operation.getAsLong();
        for (int round=-3;round<times.length;round++) {
            long start=System.nanoTime();
            long checksum=operation.getAsLong();
            long elapsed=System.nanoTime()-start;
            if (expected!=checksum) throw new AssertionError(name+" output changed");
            sink=checksum;
            if (round>=0) times[round]=elapsed;
        }
        Arrays.sort(times);
        System.out.printf(Locale.ROOT,"%s median %.1f ns/op, range %.1f to %.1f, checksum %d%n",
                name,times[3]/(double)iterations,times[0]/(double)iterations,times[6]/(double)iterations,sink);
    }
    public static void main(String[] args) {
        var ranks=new HashMap<String,Rank>();
        var rules=new ArrayList<Rule>();
        var parents=new HashMap<String,Set<String>>();
        var queries=new ArrayList<String>();
        for (int i=0;i<24;i++) {
            String id=i==0?"default":"rank"+i;
            ranks.put(id,new Rank(id,i,"","","white"));
            if (i>1) parents.put(id,Set.of("rank"+(i-1)));
            String base="module"+i+".";
            rules.add(new Rule(id,base+"*",true,Map.of(),Long.MAX_VALUE));
            rules.add(new Rule(id,base+"admin.*",false,Map.of("server","hub"),Long.MAX_VALUE));
            for (int j=0;j<48;j++) {
                var ctx=switch(j%3) {case 1->Map.of("world","spawn");case 2->Map.of("world","other");default->Map.<String,String>of();};
                rules.add(new Rule(id,base+"cmd"+j,j%2==0,ctx,NOW+100000));
            }
            if (i<8) {
                for (int n=0;n<4;n++) queries.add(base+"cmd"+n);
                queries.add(base+"read");
                queries.add(base+"admin.write");
                queries.add("missing."+i);
                queries.add("module22.cmd4");
            }
        }
        UUID player=new UUID(0,1);
        var account=new Account(player,new Graph(ranks,parents,rules),
                List.of(new Rule(player.toString(),"module1.cmd0",false,Map.of(),Long.MAX_VALUE)),
                List.of(new Grant(new UUID(0,2),player,"rank7","console","fixture",NOW,NOW,Long.MAX_VALUE,"hub","",0)));
        var snapshot=account.at(CONTEXT,NOW);
        sample("lookup",32768,()->{
            long count=0;
            for (int i=0;i<32768;i++) {
                var result=snapshot.check(queries.get(i%queries.size()));
                count=count*31+result.value().ordinal()*7L+result.source().hashCode();
            }
            return count;
        });
        sample("snapshot and 64 lookups",128,()->{
            long count=0;
            for (int i=0;i<128;i++) {
                Policy fresh=account.at(CONTEXT,NOW+i);
                count+=fresh.authority();
                for (String query:queries) count=count*31+fresh.check(query).value().ordinal();
            }
            return count;
        });
    }
}
