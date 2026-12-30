# Developer API

Compile against the thin `rive-api/build/libs/rive-api-0.1.0-dev.jar` with Java 25. Declare `depend: [RiveCore]` in plugin.yml. Do not shade a second copy of the API. Types live in `dev.rive.api`. This is a development contract. Recompile and test consumers when upgrading.

## Discovery

Storage starts asynchronously. On the primary thread look up `Bukkit.getServicesManager().load(RiveAPI.class)` when enabling your plugin and listen for `ServiceRegisterEvent` until it becomes available. The root service is published last. Load each service by its interface. A missing provider returns null. Release cached references on unregister and close subscriptions on disable. Verify the provider belongs to RiveCore before trusting a service from a shared registry.

| Service | Contract |
|---|---|
| RiveAPI | Access profiles and subscribe to local commits. |
| ProfileService | Find a UUID or look up the last recorded name. Ambiguous matches fail. Played time counts completed sessions in milliseconds. |
| PermissionService | Check a node against a copied context map. Include the lower-case server and world. Only ALLOW permits access. Recheck after changes and expiry. |
| RankService | List immutable definitions, parents, metadata and flags in descending weight order or resolve the true contextual primary rank. This trusted API includes hidden ranks. |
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
permission group moderator set rivecheck.case.blocked false world=world
```

Run the test client in the default world. After the initial state is printed, execute these commands approximately 2, 5 and 12 seconds after join.

```
permission group moderator set rivecheck.case.* true server=local
permission user ID settemp rivecheck.case.blocked true 4s world=world
permission group moderator unset rivecheck.case.* server=local
```

Expect 00, 10, 11, 10 and 00 before the client disconnects. The first digit represents the wildcard-only permission. The second represents the exact world denial and temporary override. With PlaceholderAPI, the fixture also checks that the visible rank, display name and weight reflect VIP. Remove the test plugin and environment variable after testing.
