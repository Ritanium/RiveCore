import com.sun.management.ThreadMXBean;
import dev.rive.api.PermissionService;
import dev.rive.common.Policy;
import dev.rive.common.Policy.*;
import java.lang.management.ManagementFactory;
import java.util.*;
import java.util.function.Supplier;
import java.util.stream.*;

/** Isolate permission expansion. Does not measure Bukkit registry access or attachment mutations. */
public final class AttachmentBenchmark {
    private static final List<String> COMMANDS=IntStream.range(0,256).mapToObj(i->"rivecore.command.test"+i).toList();
    private static final List<String> REGISTRY=IntStream.range(0,2048)
            .mapToObj(i->"plugin"+(i/64)+".command.test"+(i%64)).toList();
    private static final ThreadMXBean MEMORY=ManagementFactory.getPlatformMXBean(ThreadMXBean.class);
    private static volatile Map<String,Boolean> sink;

    // AccessModule.apply before the expansion change. Keep this reference separate from the measured implementation.
    private static Map<String,Boolean> original(Policy policy) {
        var desired=new LinkedHashMap<String,Boolean>();
        var keys=policy.exactNodes();
        if (policy.hasWildcards()) {
            keys.addAll(COMMANDS);
            for (String name:REGISTRY) {
                String key=name.toLowerCase(Locale.ROOT);
                if (key.matches("[a-z0-9_:-]+(\\.[a-z0-9_:-]+)*") && key.length()<=160) keys.add(key);
            }
        }
        for (String key:keys) {
            var result=policy.check(key);
            if (result.value()!=PermissionService.Decision.UNSET) desired.put(key,result.allowed());
        }
        return desired;
    }
    private static void sample(String label,Supplier<Map<String,Boolean>> operation) {
        final int iterations=32;
        long[] times=new long[7],bytes=new long[7];
        for (int round=-3;round<times.length;round++) {
            long before=MEMORY.getCurrentThreadAllocatedBytes();
            long start=System.nanoTime();
            for (int i=0;i<iterations;i++) sink=operation.get();
            long elapsed=System.nanoTime()-start;
            if (round>=0) {
                times[round]=elapsed;
                bytes[round]=MEMORY.getCurrentThreadAllocatedBytes()-before;
            }
        }
        Arrays.sort(times);
        Arrays.sort(bytes);
        System.out.printf(Locale.ROOT,"%s, %d permissions, median %.3f ms, %.1f KiB per map%n",
                label,sink.size(),times[3]/(1e6*iterations),bytes[3]/(1024.0*iterations));
    }
    public static void main(String[] args) {
        if (MEMORY==null || !MEMORY.isThreadAllocatedMemoryEnabled())
            throw new IllegalStateException("Run with thread allocation measurement enabled");
        for (String pattern:List.of("plugin7.*","*")) {
            var graph=new Graph(Map.of("default",new Rank("default",0,"","","white")),Map.of(),List.of(
                    new Rule("default",pattern,true,Map.of(),Long.MAX_VALUE),
                    new Rule("default","plugin7.command.test12",false,Map.of(),Long.MAX_VALUE),
                    new Rule("default","local.unregistered",true,Map.of(),Long.MAX_VALUE)));
            Policy policy=new Account(new UUID(0,1),graph,List.of(),List.of()).at(Map.of(),1);
            Supplier<Map<String,Boolean>> expand=()->policy.expandPermissions(()->Stream.concat(COMMANDS.stream(),REGISTRY.stream()));
            if (!List.copyOf(original(policy).entrySet()).equals(List.copyOf(expand.get().entrySet())))
                throw new AssertionError("Permission decisions or application order changed");
            sample(pattern+" original",()->original(policy));
            sample(pattern+" current",expand);
        }
    }
}
