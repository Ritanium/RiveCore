# Developer API

Compile against the thin `rive-api/build/libs/rive-api-0.1.0-dev.jar` with Java 25. Declare `depend: [RiveCore]` in plugin.yml. Do not shade a second copy of the API. Types live in `dev.rive.api`. This is a development contract. Recompile and test consumers when upgrading.

## Discovery

Storage starts asynchronously. On the primary thread look up `Bukkit.getServicesManager().load(RiveAPI.class)` when enabling your plugin and listen for `ServiceRegisterEvent` until it becomes available. The root service is published last. Load each service by its interface. A missing provider returns null. Release cached references on unregister and close subscriptions on disable. Verify the provider belongs to RiveCore before trusting a service from a shared registry.

| Service | Contract |
|---|---|
| RiveAPI | Read the local server context, access profiles and subscribe to local commits. |
| ProfileService | Find a UUID or look up the last recorded name. Ambiguous matches fail. Played time counts completed sessions in milliseconds. |
| PermissionService | Check a node against a copied context map. Include the lower-case server and world. Only ALLOW permits access. Recheck after changes and expiry. |
| RankService | Read the trusted rank catalog and primary ranks, or request public presentation for online and offline UUIDs. See [RiveAuth integration](#riveauth-integration). |
| GrantService | Look up a grant ID or read the 50 most recent grants for a player. Evaluate activity at a time and server, including revocation. |
| PunishmentService | Read the 50 latest cases or fetch one ID. Scope and time determine activity. |
| EconomyService | Read balance and 20-row history pages. Values are integer hundredths. Pay using a unique request UUID and reuse it only for identical retries. |
| StaffService | Read local duty, vanish and freeze state on the primary thread. |
| ReportService | Request unresolved tickets by offset or look up one report. |
| NetworkService | Read server heartbeat summaries. Network must be enabled. |
| ChatService | Cached display name, channel and chat colour for visible local players. An empty colour means no override. |
| TagService | Cached active tag as plain text. |
| AuditService | Read up to 100 entries ordered by timestamp and correlation ID, newest first. Supports subject, actor, action or server plus an inclusive start and exclusive end. Does not return change payloads. |

Use non-null arguments. All times are epoch milliseconds unless documented as durations. Missing records are represented by Optional, absent lists by empty collections. The chat and tag accessors read immutable snapshots, return Optional.empty for missing or vanished players and do no I/O. These services are for trusted code. A service call has no command sender. Authenticate your own callers and check permissions, privacy and visibility before exposing results or initiating a transfer.

## RiveAuth integration

Build with Java 25 using `./gradlew :rive-api:jar :rive-paper:shadowJar` or `.\gradlew.bat :rive-api:jar :rive-paper:shadowJar` on Windows. Use both outputs from the same build.

| Output relative to RiveCore | Use |
|---|---|
| `rive-api/build/libs/rive-api-0.1.0-dev.jar` | Copy into RiveAuth's `libs/` and use `compileOnly(files("libs/rive-api-0.1.0-dev.jar"))` in `build.gradle.kts`. |
| `rive-paper/build/libs/RiveCore.jar` | Deploy once per Paper backend in `plugins/`. Enable `permissions` in `plugins/RiveCore/modules.yml` and restart. |

Keep `depend: [RiveCore]` in RiveAuth's `plugin.yml`. Leave the thin JAR out of the server's plugins folder and out of RiveAuth's JAR. Existing callers of `primary` and `ranks` keep their signatures. Third-party implementations of these interfaces must implement the added methods. A consumer using new methods needs the updated provider even though the development filename is unchanged.

### Signatures

```java
// dev.rive.api.RiveAPI
Map<String, String> serverContext();

// dev.rive.api.RankService, with Definition = RankService.Definition
CompletionStage<List<Definition>> ranks();
CompletionStage<Definition> primary(UUID player, Map<String, String> context);
CompletionStage<Definition> presentation(UUID player, Map<String, String> context);
Optional<Definition> cachedPrimary(UUID player, Map<String, String> context);
Optional<Definition> cachedPresentation(UUID player, Map<String, String> context);
CompletionStage<Map<UUID, Definition>> presentations(Collection<UUID> players, Map<String, String> context);
```

### Paper service discovery and usage

This example handles asynchronous registration, permission module availability, provider replacement and shutdown. Create the bridge on the main thread from `onEnable` with `ranks = new RiveAuthRanks(this)`. Call `ranks.close()` from `onDisable`. Obtain an authenticated UUID through RiveAuth. A UUID alone suffices even before the first Paper login.

```java
import dev.rive.api.RankService;
import dev.rive.api.RankService.Definition;
import dev.rive.api.RiveAPI;
import java.util.*;
import java.util.concurrent.*;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.server.ServiceRegisterEvent;
import org.bukkit.event.server.ServiceUnregisterEvent;
import org.bukkit.plugin.java.JavaPlugin;

final class RiveAuthRanks implements Listener, AutoCloseable {
    private record Services(RankService ranks, Map<String, String> context) {}
    private final JavaPlugin plugin;
    private volatile Services services;

    RiveAuthRanks(JavaPlugin plugin) {
        this.plugin = plugin;
        Bukkit.getPluginManager().registerEvents(this, plugin);
        discover();
    }

    private void discover() {
        var owner = Bukkit.getPluginManager().getPlugin("RiveCore");
        var registry = Bukkit.getServicesManager();
        var root = registry.getRegistration(RiveAPI.class);
        var ranks = registry.getRegistration(RankService.class);
        services = owner != null && root != null && root.getPlugin() == owner
                && ranks != null && ranks.getPlugin() == owner
                ? new Services(ranks.getProvider(), root.getProvider().serverContext()) : null;
    }

    @EventHandler public void registered(ServiceRegisterEvent event) { discover(); }
    @EventHandler public void unregistered(ServiceUnregisterEvent event) { discover(); }

    // Main thread. Return to it before using a live player in a continuation.
    void showOwnRank(Player player) {
        var s = services;
        if (s == null) { player.sendMessage("Ranks unavailable"); return; }
        var id = player.getUniqueId();
        var context = new HashMap<>(s.context());
        context.put("world", player.getWorld().getName().toLowerCase(Locale.ROOT));
        s.ranks().presentation(id, context).whenComplete((rank, error) -> {
            if (services != s) return;
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (services != s || Bukkit.getPlayer(id) != player) return;
                player.sendMessage(error == null ? rank.displayName() : "Rank unavailable");
            });
        });
    }

    // Any thread. A hit can have an empty prefix.
    Optional<Definition> cached(UUID offlineId) {
        var s = services;
        return s == null ? Optional.empty() : s.ranks().cachedPresentation(offlineId, s.context());
    }

    // Any thread. A warm call can finish immediately. Cold calls load asynchronously.
    CompletionStage<Definition> visible(UUID offlineId) {
        var s = services;
        if (s == null) return CompletableFuture.failedFuture(new IllegalStateException("Ranks unavailable"));
        return s.ranks().presentation(offlineId, s.context());
    }

    // Mix online and offline UUIDs in the same request. Read results by UUID.
    CompletionStage<Map<UUID, Definition>> visibleBatch(Collection<UUID> ids) {
        var s = services;
        if (s == null) return CompletableFuture.failedFuture(new IllegalStateException("Ranks unavailable"));
        return s.ranks().presentations(ids, s.context());
    }

    @Override public void close() {
        services = null;
        HandlerList.unregisterAll(this);
    }
}
```

For a trusted administrative view use `ranks.primary(uuid, api.serverContext())` or the memory-only `ranks.cachedPrimary(uuid, api.serverContext())`. These can return hidden staff. For public output use `presentation`, `cachedPresentation` or `presentations`. The visible rank is the highest visible active direct grant or default under the same weight and ID ordering as the policy. Hidden parent IDs are omitted from public definitions. Inherited permissions do not promote the displayed rank. `ranks()` includes hidden definitions and all parents in the trusted catalog.

`Definition` provides `id()`, `weight()`, `prefix()`, `suffix()`, `color()`, `parents()`, `metadata()`, `displayName()`, `hidden()`, `staff()` and `donor()`. Text fields contain the stored strings. Preserve valid empty prefixes and suffixes. An unknown UUID with no applicable grant legitimately resolves to the configured default. Rank lookups provide no evidence of registration, visibility, online status or identity. Apply your own privacy checks and use `ChatService` for local appearance.

### Consistency and limits

- All rank methods and `serverContext()` can be called concurrently from plugin workers. Capture Bukkit values on the main thread. Context is copied on submission. The immutable local context contains `server`. Add lower-case `world` for world rules. Passing an empty map selects global grants only. Grant scopes currently use server, while permission rules can also use world.
- Both cached methods perform zero I/O. Empty means no usable snapshot, including eviction, invalidation or suspension. The async methods share in-flight reads. A storage error, overload, shutdown or superseded snapshot fails the stage. Handle the failure, omit the label or retry later with a bound. Never infer a rank from an error. Avoid `get()` and `join()` on Paper.
- Results and collections are immutable snapshots. Re-query when displaying a rank. Scheduled grants start at the inclusive start time and expire at the exclusive end time, independently of notifications. One batch uses one evaluation instant. Up to 10,000 input elements are accepted, duplicates collapse, order is unspecified and a failed lookup fails the whole batch. Missing accounts load in groups of up to 128. Concurrent public requests share a budget of 32,768 pending lookup slots per backend.
- A new session requires a fresh read. Online snapshots stay pinned and move to the bounded idle cache on disconnect. Restart starts cold. Local journal edits invalidate before the write stage succeeds. Cross-server and panel edits converge through signed Redis hints when enabled and the SQL revision poll every 100 ticks on shared backends. Other servers can briefly show their last observed state. Direct SQL edits bypass the journal. Use RiveCore commands, supported imports or the panel.
- The cache is for presentation and trusted rank inspection. Authorize with `PermissionService.check` using the applicable context and accept only `ALLOW`. Never grant access based on a cached label or a hidden flag. See [cache settings and diagnostics](Operations.md#rank-cache).

## Threads and changes

Never block the game thread on a CompletionStage. Invalid input can fail synchronously or complete a stage exceptionally. Database errors and overload can also fail a stage. Handle the cause, avoid logging sensitive arguments and schedule any game interaction back onto the owning server thread. A non-async continuation may run immediately on the caller.

`RiveAPI.subscribe` receives Change records on a local SQL worker. Journal changes are published after commit and connection release. The record includes a correlation UUID, action, subject, timestamp and server. Keep listeners short and never wait for another database call inside a callback. A listener exception is isolated. Concurrent workers may deliver events out of order. An independent web or remote process does not publish to this local stream.

Examples include `rank.create`, `permission.user`, `grant.create`, `grant.revoke`, `punish.ban`, `punish.unban`, `balance.pay`, `report.create`, `staff.enter` and `staff.exit`. A command intent records a request, not a successful game-world change. Subscribers also receive local observations. Observations do not create audit writes or trigger remote invalidation.

| Action | Subject and meaning |
|---|---|
| `profile.load` | Player UUID following a successful profile and session commit |
| `vanish.enable`, `vanish.disable` | Player UUID after a local visibility transition, including a hidden player leaving |
| `network.online`, `network.offline` | Server ID newly observed or lost in successful heartbeat snapshots, according to the configured timeout |
| `grant.expire`, `punish.expire` | Player UUID. Correlation is the grant or case ID and timestamp is the end instant. Use the ID to fetch details. |

Observations are best effort. Callback work may already be queued when you unsubscribe. There is no durable subscriber cursor. With subscribers present, each backend checks up to 128 records per enabled category every 20 ticks. Only unrevoked local or global timed records are eligible. Equal expiry times are ordered by record ID. Instant warnings and kicks are excluded. Clock changes, imports of historical rows, restarts and outages can delay or omit notifications. Treat expiry as a hint to recompute state. Authority and punishments use the effective time even when observers are absent.

## Loopback service test

Run `./gradlew :rive-paper:serviceCheckJar :rive-paper:shadowJar`. Only for a disposable private Paper server, place `rive-paper/build/fixtures/RiveServiceCheck.jar` beside RiveCore.jar. Enable the network module with the default local server ID and keep optional remote connections off. Start with a fresh database. Wait for “Discovered all 13 services”. Grant the offline test UUID from the console with `ogrant bb5f4590-d8e9-3b38-a12f-0947cf4bc540 vip permanent scope=local test`. Run `node tests/client.mjs RiveTest` on the same host with the private loopback fixture described in Operations. Check for “Service reads and callback passed”. Exclude the check plugin from deployments.

### Permission attachment test

Use the same [private Paper and PlaceholderAPI setup](PlaceholderAPI.md#private-verification), then run `node tests/decision-test.mjs --attachments`. The runner starts a fresh server, grants both ranks and checks the registered permissions through the separate RiveServiceCheck plugin. It waits for each observed state before submitting the next command, compares expiration with the persisted timestamp and checks the full sequence on disconnect. The public rank must still show VIP while moderator is hidden. A second account shares the moderator rank and has its own world rules. The runner confirms that its override survives a reconnect and that removing it restores the current group permission.

For a manual run, set `RIVE_TEST_SCENARIO=attachments` on the disposable server and enable the network module without proxy or Redis. Use fresh data. For the presentation check install the [runtime PlaceholderAPI plugin](PlaceholderAPI.md). The check plugin declares two default-false permissions and samples the connected player's actual Paper permission result every four ticks.

Before connecting RiveTest, use these console commands. Replace ID with the test UUID above.

```
rank sethidden moderator true
rank setdisplay vip Founding Member
ogrant ID vip permanent scope=local test
ogrant ID moderator permanent scope=local test
ogrant fa445202-7ae6-3f25-bde7-f95b62a28cb8 vip permanent scope=local test
permission group moderator set rivecheck.case.blocked false world=world
```

Run the test client in the default world. After the initial state is printed, execute these commands approximately 2, 5 and 12 seconds after join.

```
permission group moderator set rivecheck.case.* true server=local
permission user ID settemp rivecheck.case.blocked true 4s world=world
permission group moderator unset rivecheck.case.* server=local
```

Expect 00, 10, 11, 10 and 00 before the client disconnects. The first digit represents the wildcard-only permission. The second represents the exact world denial and temporary override. With PlaceholderAPI, the fixture also checks that the visible rank, display name and weight reflect VIP. The ServicesManager checks also read a third UUID that never connects. Check for “Rank API online and offline passed” and “Rank API after disconnect passed”. Remove the test plugin and environment variable after testing.
