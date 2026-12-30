import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import jdk.jfr.consumer.*;

/** Read local Paper recordings. Never print thread dumps, paths, settings or event payloads. */
public final class ServerProfile {
    private static final Set<String> BLOCKING=Set.of("jdk.FileRead","jdk.FileWrite","jdk.SocketRead",
            "jdk.SocketWrite","jdk.JavaMonitorEnter","jdk.JavaMonitorWait","jdk.ThreadPark","jdk.ThreadSleep");
    private final LongSummaryStatistics ticks=new LongSummaryStatistics();
    private final LongSummaryStatistics pauses=new LongSummaryStatistics();
    private final LongSummaryStatistics heaps=new LongSummaryStatistics();
    private final Map<String,LongSummaryStatistics> waits=new TreeMap<>();
    private final Map<String,Integer> samples=new TreeMap<>();
    private int mainSamples;

    private static boolean main(RecordedThread thread) {
        return thread!=null && "Server thread".equals(thread.getJavaName());
    }
    private static String pluginFrame(RecordedEvent event) {
        var trace=event.getStackTrace();
        if (trace==null) return null;
        for (var frame:trace.getFrames()) {
            if (!frame.isJavaFrame()) continue;
            var method=frame.getMethod();
            String type=method.getType().getName();
            if (type.startsWith("dev.rive.")) return type+"."+method.getName();
        }
        return null;
    }

    private int socketEvents,profileSockets;

    private static boolean profileLookup(RecordedEvent event) {
        var trace=event.getStackTrace();
        if (trace==null) return false;
        for (var frame:trace.getFrames()) {
            if (!frame.isJavaFrame()) continue;
            String type=frame.getMethod().getType().getName();
            if (type.equals("org.bukkit.craftbukkit.profile.CraftPlayerProfile")
                    || type.endsWith(".MinecraftServicesSessionService")) return true;
        }
        return false;
    }

    private void accept(RecordedEvent event) {
        String type=event.getEventType().getName();
        switch(type) {
            case "minecraft.ServerTickTime" -> ticks.accept(event.getDuration("averageTickDuration").toNanos());
            case "jdk.GCPhasePause" -> pauses.accept(event.getDuration().toNanos());
            case "jdk.GCHeapSummary" -> {
                if ("After GC".equals(event.getString("when"))) heaps.accept(event.getLong("heapUsed"));
            }
            case "jdk.ExecutionSample","jdk.NativeMethodSample" -> {
                if (!main(event.getThread("sampledThread"))) return;
                mainSamples++;
                String frame=pluginFrame(event);
                if (frame!=null) samples.merge(frame,1,Integer::sum);
            }
            default -> {
                if (type.equals("jdk.SocketRead") || type.equals("jdk.SocketWrite")) {
                    socketEvents++;
                    if (profileLookup(event)) profileSockets++;
                }
                if (!BLOCKING.contains(type) || !main(event.getThread())) return;
                String frame=pluginFrame(event);
                if (frame!=null) waits.computeIfAbsent(type+" "+frame,k->new LongSummaryStatistics())
                        .accept(event.getDuration().toNanos());
            }
        }
    }

    private static void duration(String name,LongSummaryStatistics stats) {
        if (stats.getCount()==0) System.out.println(name+" 0 recorded");
        else System.out.printf(Locale.ROOT,"%s %d recorded, mean %.2f ms, maximum %.2f ms%n",
                name,stats.getCount(),stats.getAverage()/1e6,stats.getMax()/1e6);
    }
    private void report() {
        duration("Periodic tick averages",ticks);
        duration("GC pauses",pauses);
        if (heaps.getCount()>0) System.out.printf(Locale.ROOT,"Post-GC heap %d samples, %.1f to %.1f MiB%n",
                heaps.getCount(),heaps.getMin()/1048576.0,heaps.getMax()/1048576.0);
        System.out.printf("Server thread samples %d, with RiveCore frames %d%n",mainSamples,
                samples.values().stream().mapToInt(Integer::intValue).sum());
        samples.forEach((frame,n)->System.out.println(n+" "+frame));
        System.out.println("Recorded server thread waits with RiveCore frames "+waits.values().stream()
                .mapToLong(LongSummaryStatistics::getCount).sum());
        waits.forEach(ServerProfile::duration);
        System.out.printf("Socket events %d, with profile lookup frames %d%n",socketEvents,profileSockets);
    }
    public static void main(String[] args) throws IOException {
        if (args.length!=1) throw new IllegalArgumentException("Expected a Paper .jfr recording");
        var profile=new ServerProfile();
        try (var file=new RecordingFile(Path.of(args[0]))) {
            while (file.hasMoreEvents()) profile.accept(file.readEvent());
        }
        profile.report();
    }
}
