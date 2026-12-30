# Performance checks

## SQL worker saturation and recovery

Run `./gradlew :rive-storage:test --tests dev.rive.storage.DatabaseQueueTest --rerun-tasks` with JDK 25. The fixture holds the SQLite worker, fills all 1,024 waiting slots, checks immediate rejection of excess reads, writes and previews and releases the worker. All accepted reads must finish in order on the worker, followed by a successful write. A second test interrupts shutdown with a write and an observation queued. Both futures must fail without executing either operation. See [worker diagnostics](Operations.md#sql-worker-diagnostics) for live counters.

## Permission refresh under load

Use the [private Paper setup](Menus.md#two-reviewer-decision-test) and JDK 25 with `jcmd`. Run `./gradlew :rive-paper:shadowJar :rive-paper:serviceCheckJar`, then `node tests/profile-menus.mjs --permissions` from the repository root. Leave port 25584 free. This scenario uses a new local database and the test-only service plugin. It leaves network mode and PlaceholderAPI off.

The 24 accounts probe `/rivecore status` as the default rank changes. Two users have opposing direct rules. Each reconnects once while its override matters. A separate plugin samples effective Paper permissions each tick. Commands are spaced by at least 1.15 seconds per client to respect normal spam limits. The runner waits for the commits and the expected permission set, verifies the command responses again, and checks [refresh and queue counters](Operations.md#sql-worker-diagnostics). Reported time runs from console submission to the first observed match and includes polling and log delivery. Worker rejection, missing replies and incorrect final permissions fail the scenario.

| Private Paper 93 run with SQLite | Result |
|---|---|
| Rank changes and status requests | 16 edits in 8 rounds and 456 requests |
| Time to observed match | 108–298 ms |
| Account reload SQL tasks | 10 for the 8 rounds, excluding graph reads, joins and direct edits |
| SQL rejections | 0 |
| JFR periodic tick averages | 2.40 ms mean, 4.76 ms maximum |
| Longest recorded GC pause | 14.62 ms |
| Recorded server-thread waits with RiveCore frames | 0 |

Each single edit used one account batch. Four bursts of three edits used one, one, two and two batches respectively. The test plugin contributed 14 of 99 server-thread samples. This short run cannot establish production capacity or exclude pauses below recording thresholds. `PermissionRefreshesTest` separately completes an old grant after a newer denial, delivers an old failure after reconnect and verifies batch boundaries and shutdown. The deterministic cases run with the default Paper unit tests.

## Profile menu workload

From the repository root, run `node tests/profile-menus.mjs` with Node 26 and a JDK 25 on PATH, including `jcmd`. First build the plugin and prepare the same accepted private Paper cache as the [decision test](Menus.md#two-reviewer-decision-test). Leave port 25584 free. Do not run both tests at the same time.

The fixture creates a new whitelisted flat world and SQLite database under `.work/profile-*`. It uses loopback only, a 1,600 MiB heap limit and four visible processors. Two clients each open and close a profile once to warm up. The harness then starts a 30-second JFR recording and sends 20 synchronized batches of `/profile --menu` at 1.5-second intervals. After the first measurement it admits ten more clients, warms up all twelve and repeats on the same JVM. Each client waits for its own account name and session line before closing the inventory. A timeout fails the test. The fixture stops Paper when finished.

To measure a single group, run `node tests/profile-menus.mjs --clients 24`. Choose an integer from 1 to 24. This limit bounds the private test workload. The default remains two clients followed by twelve. Each run checks five periodic SQL diagnostics and one final diagnostic after the last batch. Missing samples or any worker rejection fail the test.

Reported request latency starts when the client submits a command and ends when the profile contents arrive, observed at 10 ms intervals. It includes scheduling, SQL, rendering, local transport and client polling. The first batch starts just after `jcmd` returns. Use `server.log` in the printed directory to inspect the diagnostics and five tick queries per recording. The test runs the [JFR reader](../tests/ServerProfile.java) on each recording. Socket reads and writes have a zero duration threshold in this fixture. The reader counts socket events on any thread whose stack includes Paper's CraftPlayerProfile or the Minecraft session service. The client script fails if it detects one. The launcher also flags session service lookup errors in Paper output. Keep raw recordings, logs and databases private.

### Local results on Paper 26.4.1 build 93

| Measurement | 2 clients | 12 clients |
|---|---:|---:|
| Completed opens after warmup | 40 | 240 |
| Median / P95 / maximum latency | 53 / 61 / 73 ms | 52 / 56 / 62 ms |
| Mean of periodic tick averages | 2.00 ms | 2.02 ms |
| Largest P99 from five 100-tick samples | 57.6 ms | 34.5 ms |
| Longest GC pause | 5.34 ms | 19.59 ms |
| Main-thread samples with RiveCore frames | 11 of 88 | 30 of 112 |
| Recorded socket events with profile lookup frames | 0 of 554 | 0 of 5,777 |

An earlier run using SkullMeta for heads without textures recorded 40 and 240 socket events with profile lookup frames. The larger workload logged 18 HTTP 429 responses. The fix sets a static profile component after item metadata, with the player's UUID, name and any existing textures. The repeat recorded no matching socket events or lookup failures. The repeat used a lower socket recording threshold, so avoid comparing total socket counts or attributing latency differences to the change.

The RiveCore SQL queue was empty at all ten console samples and its rejection counter stayed at zero. JFR recorded no server-thread waits with RiveCore frames. The largest tick P99 in the smaller run came from the first 100-tick window, including time before the measured batches. These short local tests do not establish a throughput limit or predict production performance. JFR sampling and stack depth can miss activity.

### Separate 24-client runs

Two fresh Paper 93 fixtures each completed 480 measured opens over 30 seconds. These runs used the same heap and processor limits as above. The repeat also sampled the cumulative SQL rejection count after the final batch.

| Measurement | First run | Repeat |
|---|---:|---:|
| Median / P95 / maximum latency | 53 / 76 / 94 ms | 44 / 83 / 96 ms |
| Mean of periodic tick averages | 2.18 ms | 2.38 ms |
| Largest P99 from five 100-tick samples | 102.6 ms | 109.8 ms |
| Longest GC pause | 17.08 ms | 10.80 ms |
| Main-thread samples with RiveCore frames | 49 of 151 | 42 of 175 |
| Recorded socket events with profile lookup frames | 0 of 7,884 | 0 of 8,683 |

Both largest P99 values came from the first sample including startup of the recording. The maximum P99 in later samples was 37.1 ms. The SQL queue was empty at every sample, with zero rejections. Neither recording showed server-thread waits with RiveCore frames. Treat these as synthetic local observations and repeat with the target hardware, database, network and plugin set.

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

## Wildcard permission expansion

[AttachmentBenchmark.java](../tests/AttachmentBenchmark.java) compares the expansion loop from eaa5026 with the current code on the same policy snapshot. The fixture uses 256 command nodes, 2,048 simulated plugin registrations, an exact denial and an unregistered exact grant. It compares every decision in application order before timing. Three warmup batches precede seven measured batches of 32 maps. Results below are medians from a repeat run on Windows with Temurin 25 and a 256 MiB heap.

| Rule | Entries | Previous ms/map | Current ms/map | Previous KiB/map | Current KiB/map |
|---|---:|---:|---:|---:|---:|
| `plugin7.*` | 65 | 2.485 | 1.006 | 5,630.0 | 1,371.4 |
| `*` | 2,305 | 2.447 | 1.199 | 5,748.6 | 1,458.9 |

The allocation columns count bytes allocated by the measuring thread. The benchmark excludes registry retrieval, Paper permission recalculation and command tree updates. Use the [private attachment test](DeveloperAPI.md#permission-attachment-test) to check actual behavior. Policies with no active wildcard skip registry access. Active wildcards use the current registry on each refresh. A shared validator checks each concrete name and only resolved permissions enter the sorted map.

```powershell
.\gradlew.bat :rive-common:classes
$cp = 'rive-common/build/classes/java/main;rive-api/build/classes/java/main'
javac.exe -cp $cp -d .work/bench tests/AttachmentBenchmark.java
java.exe -Xms256m -Xmx256m -cp ".work/bench;$cp" AttachmentBenchmark
```

## Permission evaluation measurement

The [fixture](../tests/PolicyBenchmark.java) builds 24 ranks and 1,200 rank rules, with eight active ranks, one direct rule, context filters, denies and nested wildcards. A run takes an initial checksum, warms up three times and reports the median and range of seven rounds in one JVM. Each lookup round runs 32,768 queries. Each refresh round evaluates 128 snapshots with 64 queries each.

| Operation | Baseline at 383d5b3 | Indexed policy |
|---|---:|---:|
| Lookup, median ns | 7,184.9 | 312.2 |
| Lookup, range ns | 7,040.2–8,361.3 | 241.8–348.6 |
| Snapshot plus 64 lookups, median µs | 517.1 | 96.9 |
| Snapshot plus 64 lookups, range µs | 476.0–650.7 | 82.6–109.9 |

Measured on this Windows development host with Temurin 25 and a fixed 256 MiB heap. Both versions returned checksums -6354757018117223936 and 586289284833246976. In a separate Java Flight Recorder run, AbstractCollection.containsAll accounted for 224 of 299 baseline execution samples. Context matching now occurs once per rule during snapshot creation. Lookup walks only complete namespace boundaries. Paper avoids rebuilding an unchanged attachment and skips redundant assignments when only values change.

These are synthetic timings for one process per revision. Results depend on the workload, hardware, compiler and collector. They exclude SQL, real player counts, network, Paper attachment recalculation and tick time. Use staging telemetry for capacity decisions. Remaining profiling work includes the cost of mutating Paper attachments, the network-wide SQL write guard and large invalidations.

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
