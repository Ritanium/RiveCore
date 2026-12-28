# Permission evaluation measurement

The [fixture](../tests/PolicyBenchmark.java) builds 24 ranks and 1,200 rank rules, with eight active ranks, one direct rule, context filters, denies and nested wildcards. A run takes an initial checksum, warms up three times and reports the median and range of seven rounds in one JVM. Each lookup round runs 32,768 queries. Each refresh round evaluates 128 snapshots with 64 queries each.

| Operation | Baseline at 383d5b3 | Indexed policy |
|---|---:|---:|
| Lookup, median ns | 7,184.9 | 312.2 |
| Lookup, range ns | 7,040.2–8,361.3 | 241.8–348.6 |
| Snapshot plus 64 lookups, median µs | 517.1 | 96.9 |
| Snapshot plus 64 lookups, range µs | 476.0–650.7 | 82.6–109.9 |

Measured on this Windows development host with Temurin 25 and a fixed 256 MiB heap. Both versions returned checksums -6354757018117223936 and 586289284833246976. In a separate Java Flight Recorder run, AbstractCollection.containsAll accounted for 224 of 299 baseline execution samples. Context matching now occurs once per rule during snapshot creation. Lookup walks only complete namespace boundaries. Paper avoids rebuilding an unchanged attachment and skips redundant assignments when only values change.

These are synthetic timings for one process per revision. Results depend on the workload, hardware, compiler and collector. They exclude SQL, real player counts, network, Paper attachment recalculation and tick time. Use staging telemetry for capacity decisions. Remaining profiling work includes initial wildcard attachment expansion, the network-wide SQL write guard and large invalidations.

## Reproduce from PowerShell

Use a JDK 25 shell. To compare the earlier revision, use the same fixture in a separate checkout of 383d5b3.

```powershell
.\gradlew.bat :rive-common:classes
$cp = 'rive-common/build/classes/java/main;rive-api/build/classes/java/main'
javac.exe -cp $cp -d .work/bench tests/PolicyBenchmark.java
java.exe -Xms256m -Xmx256m -cp ".work/bench;$cp" PolicyBenchmark
java.exe -Xms256m -Xmx256m '-XX:StartFlightRecording=settings=profile,filename=.work/policy.jfr,dumponexit=true' -cp ".work/bench;$cp" PolicyBenchmark
jfr.exe view hot-methods .work/policy.jfr
```
