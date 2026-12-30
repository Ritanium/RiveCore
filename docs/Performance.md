# Performance checks

## SQL worker saturation and recovery

Run `./gradlew :rive-storage:test --tests dev.rive.storage.DatabaseQueueTest --rerun-tasks` with JDK 25. The fixture holds the SQLite worker, fills all 1,024 waiting slots, checks immediate rejection of excess reads, writes and previews and releases the worker. All accepted reads must finish in order on the worker, followed by a successful write. A second test interrupts shutdown with a write and an observation queued. Both futures must fail without executing either operation. See [worker diagnostics](Operations.md#sql-worker-diagnostics) for live counters.

## Private Paper profile

Two consecutive 30-second Java Flight Recorder profiles used Paper 26.4.1 build 93, Temurin 25, a 1,600 MiB heap limit, four visible processors and a disposable SQLite database on Windows. Two loopback clients joined, issued commands about once a second and disconnected. The mix included profiles, playtime, balances, home menus, lists, diagnostics, ping, messages and chat. One client had status access and the other was denied. The server reported no rejected tasks and an empty queue at each console sample.

| Measurement | First run | Repeat |
|---|---:|---:|
| Periodic tick averages, count | 26 | 27 |
| Mean of periodic averages | 4.40 ms | 2.03 ms |
| Largest periodic average | 15.90 ms | 5.36 ms |
| Longest GC pause | 29.74 ms | 20.96 ms |
| Post-GC heap, two observations | 188–212 MiB | 219.5–225.5 MiB |
| Main-thread samples with RiveCore frames | 5 of 198 | 4 of 110 |

A separate 100-tick `minecraft:tick query` window showed a first-run P99 of 244.6 ms. Samples in that window included CraftBlockData cache initialization during a sheep AI tick. Sampling alone cannot establish the exact cause. Four successive repeat windows showed P99 values of 20.9, 4.9, 4.2 and 4.9 ms. Neither recording contained a recorded blocking event with a RiveCore frame on the server thread. JFR thresholds and stack depth can hide short waits. These small runs cannot establish capacity, memory growth or network SQL performance.

### Repeat on an isolated server

Start a private staging server with synthetic data. Identify its PID with `jcmd -l`. Substitute that PID and a private absolute output path below. Exercise the workload while recording, then run the reader after the recording finishes. Keep raw recordings outside source control. They can include runtime settings and sensitive data.

```sh
jcmd PID JFR.start settings=profile duration=30s filename=/private/path/paper.jfr
java tests/ServerProfile.java /private/path/paper.jfr
```

The JDK 25 reader reports periodic averages, GC samples, server-thread samples and recorded file, socket, monitor, park and sleep events with plugin frames. Capture individual tick percentiles separately. Use longer runs with deployment-sized populations and real SQL contention before rollout.

## Permission evaluation measurement

The [fixture](../tests/PolicyBenchmark.java) builds 24 ranks and 1,200 rank rules, with eight active ranks, one direct rule, context filters, denies and nested wildcards. A run takes an initial checksum, warms up three times and reports the median and range of seven rounds in one JVM. Each lookup round runs 32,768 queries. Each refresh round evaluates 128 snapshots with 64 queries each.

| Operation | Baseline at 383d5b3 | Indexed policy |
|---|---:|---:|
| Lookup, median ns | 7,184.9 | 312.2 |
| Lookup, range ns | 7,040.2–8,361.3 | 241.8–348.6 |
| Snapshot plus 64 lookups, median µs | 517.1 | 96.9 |
| Snapshot plus 64 lookups, range µs | 476.0–650.7 | 82.6–109.9 |

Measured on this Windows development host with Temurin 25 and a fixed 256 MiB heap. Both versions returned checksums -6354757018117223936 and 586289284833246976. In a separate Java Flight Recorder run, AbstractCollection.containsAll accounted for 224 of 299 baseline execution samples. Context matching now occurs once per rule during snapshot creation. Lookup walks only complete namespace boundaries. Paper avoids rebuilding an unchanged attachment and skips redundant assignments when only values change.

These are synthetic timings for one process per revision. Results depend on the workload, hardware, compiler and collector. They exclude SQL, real player counts, network, Paper attachment recalculation and tick time. Use staging telemetry for capacity decisions. Remaining profiling work includes initial wildcard attachment expansion, the network-wide SQL write guard and large invalidations.

### Reproduce from PowerShell

Use a JDK 25 shell. To compare the earlier revision, use the same fixture in a separate checkout of 383d5b3.

```powershell
.\gradlew.bat :rive-common:classes
$cp = 'rive-common/build/classes/java/main;rive-api/build/classes/java/main'
javac.exe -cp $cp -d .work/bench tests/PolicyBenchmark.java
java.exe -Xms256m -Xmx256m -cp ".work/bench;$cp" PolicyBenchmark
java.exe -Xms256m -Xmx256m '-XX:StartFlightRecording=settings=profile,filename=.work/policy.jfr,dumponexit=true' -cp ".work/bench;$cp" PolicyBenchmark
jfr.exe view hot-methods .work/policy.jfr
```
