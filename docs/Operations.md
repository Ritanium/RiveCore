# Operator guide

## Configuration upgrades

The first startup writes the bundled YAML files under `plugins/RiveCore`. Each file has its own version. The upgrade from root config.yml v1 or v2 to v3 preserves existing settings and adds missing rank cache limits and `generate-reference: true`. Set it to false to leave the existing REFERENCE.md untouched during registration. A successful migration leaves a byte-for-byte `config-v1-*.bak` or `config-v2-*.bak` in the same directory. YAML formatting can change. Protect the backup like the original file.

The upgrader validates the YAML, compares the serialized values, checks for external edits and requests an atomic file replacement. Stop any configuration manager during startup. An unsupported version, invalid data, a linked legacy file or a filesystem without atomic replacement requires manual review before startup. To roll back, stop the server and restore the previous config and matching application and database backups.

Use `/rivecore reload messages` or `/rivecore reload` after editing translation files. The plugin reads them on a background worker, validates the selected language and fallback and then updates the live messages together. A failed reload keeps the last working messages. Missing keys fall back through the installed English file to bundled English. Restart for locale selection, storage, modules, rank tracks and command settings.

## Storage

The default SQLite database uses one pooled connection. Store it on local disk. For a network use a dedicated empty database, a scoped account, and a unique server name per Paper instance. Put the JDBC URL in RIVE_JDBC_URL and credentials in RIVE_DB_USER and RIVE_DB_PASSWORD in the process environment. Use verified TLS for remote SQL. Example URL forms follow.

- `jdbc:postgresql://db.example.org/rive?sslmode=verify-full`
- `jdbc:mysql://db.example.org/rive?sslMode=VERIFY_IDENTITY`
- `jdbc:mariadb://db.example.org/rive?sslMode=verify-full`

Stop all writers and take a backup before upgrading. With SQLite copy the closed database and its sidecars. Use pg_dump with pg_restore, mariadb-dump with mariadb, or mysqldump with mysql for remote storage. Restore into an empty database and verify counts plus a test user's history before switching over. Run schema creation on one instance first. MySQL-family DDL can implicitly commit. In case of a failed upgrade restore the backup and previous JAR together before retrying. Never edit schema_versions to bypass a failed migration.

### Profile history retention

Both windows default to zero, including on upgrades with no `profile-history` section. Zero keeps all rows for that history. To opt in, edit the existing section in Paper's `config.yml` and restart. The following example permanently removes name observations older than 90 days and completed sessions older than 30 days.

```yaml
profile-history:
  names: true
  sessions: true
  name-retention-days: 90
  session-retention-days: 30
```

- Each window accepts an integer from 0 to 36500. A day is 24 hours. Name history uses the time of the observation. Sessions use logout time. Entries exactly at the cutoff remain visible. Menu queries, searches and page changes filter expired entries even when cleanup is behind. Items already sent to an open inventory can remain visible until it refreshes or closes.
- A Paper backend with the profiles module and either window enabled checks once every 1,200 ticks, about one minute at 20 TPS. Each pass removes at most 100 expired rows per enabled table, oldest first. A busy migration or pending sweep delays the next pass. Failures roll back the batch and retry on a later pass. Monitor aggregate removal counts and warnings. Large backlogs take multiple passes.
- Back up the database, stop all writers and migrate one instance to schema 23 before starting the others. Schema 22 builds two expiry indexes. Schema 23 indexes reports by assignee and resolution time for staff statistics. Allow time and disk space for large histories. Use matching windows and synchronized clocks across all Paper servers. Each enabled backend can remove records from the **entire shared database**. A shorter window on one server irreversibly affects the others. Setting a window back to zero stops cleanup for that history on that server after a restart. Disabling the profiles module also stops the local timer. Recover deleted history only from a protected backup.
- `names` and `sessions` control menu access independently of retention. The current account name, first join, last seen, cumulative playtime, unclosed sessions, network presence and audit records remain separate. An account may have no name history after cleanup. This policy does not remove names stored in other tables, logs, exports or backups. Plan those separately.

### Offline recovery rehearsal

1. Stop Paper backends, the web process and any other writers. Keep the matching plugin builds, SQL driver versions, configuration, worlds and secrets available in protected storage. Restrict access to backups like the live database. Record the schema version, row counts and representative profile, grant, balance and case IDs.
2. For SQLite close every process first. Copy core.db and any adjacent -wal, -shm or -journal files together. Retain one untouched backup and restore a second copy into an empty folder. For server SQL prefer the provider's backup utilities and a separate restore database. This project's JSON export only carries a subset of tables.
3. Open only the restored target on an isolated server. Disable external notifications, Redis and proxy links. Verify the configured JDBC endpoint before starting. Check integrity, schema, counts, known users, sanctions, grant scope, account totals, ticket state and audit history. Test one write on the restored copy. Confirm the original was unchanged.
4. Keep public logins locked until checks pass and all backend versions agree. If verification fails, stop the new writers and restore the previous application, configuration and matching data. Protect login factor secrets and invalidate exposed session credentials.

Run `./gradlew :rive-storage:test --tests dev.rive.storage.RestoreTest --rerun-tasks` for the automated closed SQLite test. It copies real fixture files into fresh directories, checks integrity and foreign keys, then compares application reads before and after an isolated write. The test never opens a configured production database.

### Command messages and name colors

Set the last prefix color with a trailing code. For example, `/rank setprefix owner &6Owner &8| &e` makes the name yellow after the dark gray separator. A saved and authorized `/namecolor` takes precedence. Use `/namecolor off` to follow the prefix. A final `&r` or an uncolored prefix uses the rank color.

The English defaults in `lang/en_US.yml` supply `details-title`, `details-field`, `modules-active`, `chat-body`, the four `channel-` templates and `network-source`. Add overrides to the local language file and run `/rivecore reload messages`. A missing key inherits the bundled default. Upgrade connected servers together to preserve rank colors in signed chat. Stored IDs, names, reasons and messages are inserted literally.

### Redis subscription keepalive

RiveCore sends a Pub/Sub PING every 60 seconds over the subscribed connection. Publishing messages on other sockets does not keep the subscriber active. After 120 seconds without a reply the listener reconnects. Successful subscriptions reset the retry delay. Leave TLS enabled. [Aiven documents a default 300-second idle timeout](https://aiven.io/docs/products/valkey/troubleshooting/troubleshoot-connection-issues). The default works with this keepalive. Check credentials, service events and connectivity if warnings continue after restart. SQL polling remains the recovery path for missed policy changes.

### Rank cache

Root `config.yml` v3 sets the per-backend offline limits. Restart after editing.

```yaml
rank-cache:
  offline-expiration-minutes: 30
  maximum-offline-accounts: 10000
```

Use whole minutes from 1 to 10,080 and a maximum from 1 to 100,000 accounts. Online players stay pinned separately. On disconnect, idle time starts again. A hit renews idle time. Capacity evicts the least recently used offline entry. Expired entries miss immediately and background cleanup reclaims idle entries in bounded batches. On restart the graph is seeded once and accounts load on demand. No new database schema or Redis keys are required.

`/rivecore diagnostics` shows online and offline counts, distinct in-flight account reads, hits, misses, account loads, graph reloads, evictions, invalidations, failures and overload rejections. Requests for the same cold UUID share a load, so misses may exceed loads. Graph reloads exclude the initial seed. A single graph invalidation can discard many accounts. Inspect database worker metrics and the once-per-minute failure summary if requests fail. Increase the offline capacity only if the hot set regularly exceeds it and memory permits.

The shared SQL journal carries account and graph changes. Signed Redis messages can accelerate these updates. An unsuccessful or stalled poll suspends cache access and locks logins during recovery. A failed graph refresh also locks logins and retries after 100 ticks. Storage-backed permission checks and administrative writes still validate authority directly. Keep server clocks synchronized. See [developer guarantees](DeveloperAPI.md#consistency-and-limits).

### SQL worker diagnostics

Run `/rivecore diagnostics` or `/rivecore debug` as console or with `rivecore.admin.status`. The Database workers section is available before the asynchronous schema query. `workers` is the configured parallelism, always one for SQLite. `active` and `queued` are approximate counts. `capacity` is the maximum number waiting. `completed` counts finished tasks including failures and observer deliveries. `rejected` counts submissions refused since startup, including after shutdown begins.

With internal permissions enabled, the next section is **Permission refresh**. It counts account reload work since startup. `batches` is the number of submitted account SQL jobs. `accounts` counts the players included in those jobs, including repeat requests. `pending` counts players still waiting for their latest result. `discarded` counts completed results ignored after a newer request, disconnect or cancellation. Rank graph reads and status queries are separate from these counters. A refresh for 24 online players fits in one account batch.

A sustained backlog or rising rejection count requires investigation. Reduce load and inspect database latency, locks and slow subscribers before increasing concurrency. A full queue returns an immediate failure. During shutdown the plugin gives workers 15 seconds to drain once SQL shutdown starts. If interrupted or timed out it fails requests still waiting in the queue. Reconcile in-flight writes against the database and audit log before retrying them.

## Troubleshooting

If the ready line does not appear, leave the server private and inspect YAML versions, database permissions, disk space and pool errors. An unavailable backend locks new logins. Do not use Bukkit reload. Native library access warnings from SQLite on Java 25 are distinct from failed tests. Do not grant native access indiscriminately.

| Symptom | Check |
|---|---|
| Unsupported class version | Confirm the server process and Gradle both use Java 25. A shell with an old JAVA_HOME can override the expected JDK. |
| Plugin enabled but commands missing | Check REFERENCE.md, disabled labels, feature flags, permission context and /rivecore:label. Inspect registration warnings for conflicts. |
| Error while loading a YAML file | Restore the matching version from backup or compare with the packaged defaults. Keep custom keys. A language reload cannot change structural settings. |
| SQL service fails to start | Check JDBC type and host, environment-supplied credentials, server TLS trust and migration privileges. Verify the database version matches the JAR. Never post a connection secret with a support request. |
| Web link no longer works | Reissue /rivecore editor after restarting a backend. Check HTTPS origin, single use, timeout, editor permission and direct root for writes. |
| Blank placeholders | Check the expansion registration line, subject visibility and [private viewer requirements](PlaceholderAPI.md). Use the runtime release of PlaceholderAPI. |
| Delayed network updates | Confirm distinct backend IDs, synchronized time and active SQL polling. Check Redis connectivity and matching keys privately. A failed poll can disconnect players. |
| CheckPackages cannot open a ZIP | Let Gradle finish successfully. Inspect the clean build output and rerun the check from the root. |

## Test client

Only for an isolated disposable local instance. Use Paper 26.4.1 build 93 with a separately accepted Minecraft EULA, server-ip=127.0.0.1, server-port=25584, online-mode=false, enforce-secure-profile=false and network-compression-threshold=-1. Never expose that setup externally. Run `node tests/client.mjs RiveTest "rivecore version"` after startup and adding RiveTest to the local whitelist. Prefix an argument with `chat>` to send a plain test chat message instead of a command. The test client does a protocol 779 handshake, accepts configuration and stays connected briefly. Check the server log and console profile lookup. No client libraries or game assets ship in the plugin.

## Moderation

Console actions are global. Delegated staff actions require lower targets and apply to this server. Grant rivecore.punishment.<kind> per action. A tempban uses ban authority and a tempmute uses mute. /punish requires punish plus the action node. Use /history, /punishments or /staffhistory with history authority and /evidence <case-id> [https-url] for evidence. Staff must separately have silent authority to use -s before a reason. Configure shorthand reasons such as #spam in punishments.yml. /restrict requires a duration. /unban includes IP bans and /unmute includes shadow mutes.

IP association is off by default. Set a private, randomly generated RIVE_ADDRESS_KEY of at least 32 characters on each participating server before enabling it. Login identifiers are keyed hashes. No raw IP goes to RiveCore tables. Keep the key stable and protected. An explicit IP ban enforces a login rule for that identifier. Association alone never generates a punishment. Only enable behind a trustworthy address forwarding setup and review privacy and retention requirements. Disabling association or changing keys removes the cross-account matching capability. UUID sanctions remain. Add any other messaging plugin aliases to the muted command list.

## Economy and utilities

See [utility prices, cooldowns, Vault and recovery](UtilityCosts.md) for opt-in billing.

Configure currency codes, initial balances and transfer limits in economy.yml before first use. Currency uses two decimal places. The initial amount is a virtual balance until the first write. Changing it changes untouched accounts. /pay player amount [currency], /balance [player] [currency], /eco give|take|set player amount [currency], /eco reset player [currency], /transactions [player], /baltop [currency], /paytoggle. Trusted API integrations must reuse a UUID on transfer retries.

Player commands use rivecore.command.<label>. Other targets require .others. Mode switches also require rivecore.command.gamemode.<mode>. /sudo is console only and accepts a single allowlisted read-only RiveCore command. /createkit <name> snapshots occupied storage slots. /kit <name> requires rivecore.kit.<name>. Leave one free storage slot per stack. The server validates the item array and checks space before reserving a claim. It checks permission, connection and space again just before delivery. A failed or cancelled delivery releases its own reservation. Concurrent claims for the same kit cannot overwrite a pending reservation. Wait for confirmation before trying another kit.

A process crash, storage outage or failed inventory rollback can leave a conservative cooldown. After an abnormal shutdown inspect kit_cooldowns for non-null claim_id values with elapsed pending_until and check the player's actual inventory before deciding how to reconcile them. An old pending marker alone does not prove that delivery failed. Back up first. Stop other writers and upgrade all servers sharing the database together. Review the warmup and home tiers in `teleportation.yml`. Locations are per server. Travel loads every chunk under the player's footprint asynchronously and checks the border, solid ground, headroom, liquids and configured hazards. Staff returns use the same checks without generating terrain.

Only the moving player's `rivecore.bypass.teleport` skips warmup, cooldown and combat restrictions, including on accepted requests. Moving more than 0.2 blocks during warmup cancels travel. A player has one pending trip at a time. Cooldown starts on success. Combat and cooldown timers survive reconnects to this backend and reset on restart. Requests and the previous location clear on logout. /mail supports send, read, clear. /ignore toggles direct messages and mail.

## Duty and tickets

Use /staffmode to enter and exit, /staff to reopen the virtual tool menu and /vanish to hide. Staff tools never replace the real inventory, equipment, gamemode or flight state. Tool commands require their own permissions. Entering duty and enabling vanish are separate actions. Duty stores an origin for this backend in SQL before tools open. Quitting or transferring ends the interval. Reconnect to the originating backend to restore the location, even after losing authority. Death while on duty preserves inventory and clears item drops. Respawning or losing duty permission triggers a safe return. A forced stop without a recorded end conservatively credits zero time for that interrupted interval.

`/notes <player> [note]` and `/staffnotes <player> [note]` share the same staff notes. Supply text after the player to add a note. Omit the text to read the most recent 50 entries. Each label requires its own permission. Writes check authority over the target.

Use `/staffstats <player>` or `/staffinfo <player>` with the corresponding command permission to see time on duty with millisecond precision, resolved reports assigned to that person and punishments they issued. Completed duty intervals count across the shared database. The current interval counts only for the exact active session on this backend if the viewer can see that staff member at lookup and display. Hidden staff and staff active elsewhere show only completed duty time. Unclosed intervals from crashes and negative durations add zero. The statistics read records audit metadata before display.

Returns require a loaded world, existing chunks, a safe landing and successful teleport. If a destination becomes obstructed, make it safe again before the player uses /staffreturn. This command retries only that player's saved return, with no staff rights granted. No new duty is allowed on that backend until the old return succeeds. If SQL acknowledgment fails after a teleport the return may be retried. Review interactions with other death and teleport plugins in staging. Set RIVE_TEST_RESPAWN=1 for automatic respawn in the loopback client. Freeze and vanish are local to the connection. Freeze blocks movement, teleports, RiveCore server transfers, inventory changes by click or drag, and ordinary item and block interactions. A frozen player may need to retry a duty return after unfreeze. Random inspection uses the normal travel rules and checks staff authority over the target. When travel is disabled it uses existing chunks only.

In `staff.yml`, set `silent-players` to a list of account UUIDs to suppress public join and quit messages before permission loading. This setting grants no permissions and does not activate vanish. Vanish hides players from ordinary RiveCore commands, blocks public chat, and suppresses death and quit messages. Staff channels still work. Inspect other plugins for custom announcements.

Viewers with `rivecore.staff.chat` receive staff connection, recent server change and duty alerts. A server change is inferred from another backend session closed within the previous 30 seconds. Private local alerts for silent or vanished staff additionally require `rivecore.staff.vanish.see` for other viewers. Only public staff connection changes are relayed to staff on other backends through signed Redis events. Discord settings are separate. `/alerts` mutes staff and ticket notifications for this connection, while leaving channel messages enabled.

### Reports and requests

Use `/report <player> [#category] [https-url] <reason>` or `/request <message>`. Configure the cooldown and nonnegative integer priorities in `reports.yml`. Open duplicates from the same creator for the same target and category are refused, even after the cooldown. Evidence links must use HTTPS without embedded credentials. The plugin stores links without fetching them. `/tickets` shows the player's 30 most recent requests, status and any resolution.

- `/reports [page]` lists open tickets by priority, then age. `/reports closed [page]` shows recently resolved tickets. Each batch contains up to 90 rows, with 45 per inventory screen. Use `/reportinfo <id>` for details.
- `/claimreport <id>` takes ownership. `/assignreport <id> <staff>` assigns an open ticket to someone with claim permission. The inventory lists eligible visible online staff. Names or UUIDs can also be supplied on the command line.
- `/closereport <id> <resolution>` sends the resolution to the creator's ticket history. Do not include private staff notes. The reporter and reported player cannot handle their own case. A staff member can act on an unassigned ticket or one they own. Console can reassign a stranded ticket.
- Changes recheck permissions in SQL on the acting server and reject stale inventory confirmations. Grant management nodes globally or for that server. The shared panel uses the standard nodes. Paper honors local command overrides. Local and Redis alerts carry ticket IDs. Audit entries for new changes omit the message, attachment and resolution.

## Network, Redis and Velocity

Network mode is off by default. Use a shared remote SQL database, unique lowercase server IDs and synchronized clocks. Enable network in modules.yml. Schema 19 clears the two transient registration tables on upgrade. Stop shared writers, back up and upgrade all backends and the panel together. Each login replaces the previous network location atomically. Logout and visibility writes must match that exact session. Heartbeats repair missed logouts and publish each backend's expiry at three times its own interval. The online-player and server tables omit expired entries. The aggregate placeholder updates on heartbeat. Use `/glist [page]` for batches of 100 and `/find <name>` for case-insensitive lookup. /maintenance and /networkwhitelist use a shared allow list. Add authorized UUIDs before switching them on. Redis pub/sub can accelerate refresh and deliver broadcasts and staff chat. Enable it in redis.yml, supply RIVE_REDIS_URL (rediss with a trusted certificate, or redis only for local tests) and RIVE_REDIS_KEY (at least 32 random characters). Restrict channel access. Never reuse the address or transfer secret. Events expire after 30 seconds. Delivery is best effort. Paper polls the SQL change index every five seconds for missed policy, grant and sanction updates. A failed poll disconnects current players. Broadcasts and private chat are not replayed. Do not use this build for an enforcement-critical network.

Install rive-velocity/build/libs/RiveCore-Velocity.jar in Velocity plugins. Configure secure modern forwarding separately and firewall backend ports. Match each Paper server ID to the registered Velocity name. Enable velocity and configure destinations in network.yml. Set the same independent random RIVE_TRANSFER_KEY of at least 32 characters on proxy and backends. /server name requests a transfer and /send player name transfers a local player. The proxy consumes the channel, accepts only origin-bound signed requests for the attached player and permits no executable command payload. See [PaperMC plugin messaging](https://docs.papermc.io/velocity/dev/plugin-messaging/).

### Server groups

Configure `servers` and optional `groups` in each backend's `network.yml`. Use distinct lowercase IDs. A group must be nonempty and may contain only allowlisted servers. The settings take effect after restart.

```yaml
servers: [lobby, east, west]
groups:
  games: [east, west]
```

`/rivecore:server` shows configured destinations. The [server selection inventory](Menus.md#server-selection) opens with `/rivecore:server --menu` and revalidates availability at selection. Use `/rivecore:server #games` or `/rivecore:send <player> #games` to route to the least occupied available member by percentage, with ties broken by server ID. Group routing skips the current backend, expired hosts and full or zero-capacity servers. Capacity is an estimate based on visible players and the latest heartbeat. The destination makes the final admission decision. Direct names still work for configured backends without RiveCore. `/servers`, `/network` and `/serverstatus` accept an optional server or group filter.

### Remote administration

`/rivecore:remote <peer> <action>` is optional and player-only. It requires the internal permission module, shared SQL, synchronized clocks, and signed Redis on both servers. Upgrade all writers to schema 20 together. Configure each server separately. Example for a lobby whose peer is survival follows.

```yaml
remote:
  enabled: true
  peers: [survival]
  actions: [tps, mspt, serverinfo]
```

On survival set `peers: [lobby]`. The peer list is independent of player routing. Both backends must allow the action and enable its local command. For example, `/rivecore:remote survival tps` needs `rivecore.command.remote`, `rivecore.command.tps` and `rivecore.network.remote.tps` for the player on both backends. The first two nodes follow command permission overrides. Use global or server permissions. The same pattern applies to `mspt` and `serverinfo`. Adding `clearchat` to both allowlists explicitly enables a write action that clears the receiving server's chat window for online players. No action accepts arguments or a console command string.

Redis carries a peer name and request UUID. A live originating session may have one outstanding request. The destination checks both permission scopes and claims it once in SQL before running the action on the Paper thread. Requests expire after 15 seconds. Older result rows are pruned on new submissions after a one-minute grace period. The sender checks SQL for a result if a reply is lost. A timeout can mean an action ran before a crash. Check `network.request`, `network.claim` and `network.finish` in the audit log by request UUID before retrying. Claimed operations are never executed a second time.

### Private transfer test

`node tests/proxy-test.mjs` expects an isolated test network with fresh storage. Bind only to loopback. Use the same two allowlisted test clients on both disposable Paper servers, a shared PostgreSQL database and private Redis. Set the registered backend names to `lobby` and `survival`, enable transfers to both, and use lobby as the first connection. Run the disposable Velocity fixture on 127.0.0.1 port 25585 with modern forwarding, matching independent keys, compression disabled, and offline test identities on both sides. Never expose this fixture publicly. The client speaks protocol 779. Allow at least four seconds between logins from the same address.

Grant RiveTest a higher staff rank than SecondTest. Both need `rivecore.staff.chat` and the command nodes for `list`, `ping` and `glist`. RiveTest also needs `rivecore.staff.vanish` and the command nodes for `send`, `find`, `reports` and `globalbroadcast`. SecondTest needs the command nodes for `server` and `request`. Use global grants for the test. For the grouped variant, configure the group `games` with both server IDs on both backends and set `RIVE_TEST_GROUPS=1` in the client environment. It creates one help ticket. Resolve it and wait out the cooldown or use fresh data for a repeat. The test expects a staff transfer and a player return on the same proxy connection, private visibility, unique listings, staff chat in both directions, a broadcast and matching remote ticket ID.

## Chat controls

Each Paper backend reads its own `chat.yml`. Use `format` for the fallback and `rank-formats` for visual rank overrides. A rank template must include `<message>`. The hover label uses the rank's display name. With `click-to-message` enabled, clicking an undisguised name suggests a private message. `/chat` opens channel selection. Whole-name mentions are case-insensitive. Set `mention-sounds: false` to suppress the sound.

A per-connection window tracks up to 64 accepted messages for duplicate and burst checks. The default `burst-limit` is 5 messages per `burst-window-ms` of 5000. Set the limit to 0 to disable that check. Duplicate matching ignores case, repeated whitespace, format controls and compatibility forms. Caps checks apply above eight letters. These checks leave displayed text unchanged. Test administrator-supplied regular expressions against worst-case input before deployment.

Use `/socialspy` to opt in to monitoring RiveCore private messages and replies for this connection. Give `rivecore.command.socialspy` only to authorized staff. Setting `permissions.socialspy` in `config.yml` replaces the node for both activation and delivery. Each delivery checks access and removes observers who fail the permission check. Restoring access after removal requires a fresh opt-in. An observer must be able to see both participants. Seeing a vanished participant also requires `rivecore.staff.vanish.see`.

`spy-commands` defaults to an empty list. Set a list of RiveCore labels such as `[spawn, home, warp]` to register `/commandspy`. Grant `rivecore.command.commandspy` only to authorized staff. Monitoring is opt-in for the current connection and reports visible players' matching labels, omitting all arguments. Paper or other plugins can log command content independently.

### Reporting chat

Retaining public messages is opt-in. Set `snapshot-days` in `chat.yml` to a positive number, enable the reports module, and configure a `chat` priority in `reports.yml`. Allow both `rivecore.command.report` and `rivecore.command.chatreport`. Use `/chatreport` to select a message, enter a reason and confirm. `/chatreport latest <reason>` submits the most recent eligible message directly.

Players can report up to the last 30 messages they received from other players on this backend during the past five minutes and this connection. A snapshot becomes eligible after SQL confirms the write. Private messages, shadow-muted chat, staff channels and Redis broadcasts from other backends are excluded. Reporting keeps an expiring reference. Staff need `/reportinfo` and `/chatlog` access to see the associated text. The creator's history contains their reason and the resolution. Normal ticket priority, duplicate and cooldown rules apply.

The originating server purges its expired snapshots hourly. Evidence reads check expiry even before cleanup. Keep retention settings consistent across backends and arrange separate cleanup for retired servers. Turning off snapshots stops collection and the local cleanup task. Publish the retention policy to players.

## Presentation

Use /chat server, local or global. Local range snapshots refresh each second. Global relay requires Redis. Public text is inserted as an Adventure component. Only trusted configuration and rank templates are parsed. Public chat logging defaults off. Review local rules and retention before enabling it.

### Scoreboard and tablist

The display module defaults off. Enable it in modules.yml only where RiveCore should manage player scoreboards or the tablist. In [scoreboard.yml](../rive-paper/src/main/resources/scoreboard.yml), `sidebar`, `nametags` and `tablist` are independent. Set `below-name.metric` to `health` (rounded up), `level`, `ping` or `'off'`. The label is static MiniMessage. With only tablist enabled, RiveCore leaves scoreboards alone.

Each field inherits from the root, the server, the shared world and finally the server's world, in that order. Old world lists override just the sidebar lines. Use up to 15 lines and separate animation frames with `|`. The refresh interval is at least ten ticks. Layout placeholders include `<server>`, `<world>`, `<online>`, `<name>`, `<rank>`, `<prefix>`, `<suffix>`, `<tag>`, `<health>`, `<level>` and `<ping>`.

```yaml
servers:
  hub:
    title: '<gold>Welcome|<yellow>Welcome'
    worlds:
      spawn:
        header: '<aqua><server>'
        lines: ['<name>', '<gray>Online <white><online>']
```

`/settings` toggles the sidebar. Use `/settings sidebar|tablist|nametags|below-name [on|off]` to choose a stored preference. Omitting the second argument toggles the chosen setting. All four default to on. Each toggle reads the committed value in the same transaction as its write.

On one backend, changes to display preferences, colors, tags and cosmetics run in submission order per account. At 16 pending operations for an account, new saves return a wait message. A reconnect has one additional slot to load after pending saves. Other accounts can still submit work. A failed write leaves the prior value in place. Changes made by another backend are visible on the next login or when the affected setting is changed locally. The queue does not coordinate input order across servers.

The tablist preference controls the viewer's header and footer. List names and visual rank ordering apply to everyone on the backend. Hidden players do not count toward the public total. Visibility events remove and restore teams and scores for individual viewers. When RiveCore controls nametags, it hides the vanilla account label during a nickname disguise. It also suppresses the below-name score for an alias. Team entries still use real account identifiers.

A viewer keeps the same private scoreboard while it is needed. RiveCore yields if another plugin replaces it. Disable competing managers before enabling this module. On shutdown it restores the previous board and tab fields it still owns. Test combinations in staging.

### Tags and effects

Enable `tags` in modules.yml. Keep flat MiniMessage entries in tags.yml or give a tag a `display` and a `category` as in the [bundled catalog](../rive-paper/src/main/resources/tags.yml). Use lowercase IDs. The `off` and `preview` keywords are reserved. Players need the chosen command permission and `rivecore.tag.<id>`. The menu hides empty categories. Its items show how the tag looks next to the current display name. `/tags preview <id>` shows a private preview without changing the saved selection. Use `/tag <id>` or `/tag off` to save a choice.

In chat.yml, `join-enabled` and `quit-enabled` control custom formatting. Disabling either leaves the existing event message alone. Suppressed messages stay suppressed.

The [cosmetics file](../rive-paper/src/main/resources/cosmetics.yml) defaults to disabled. Enable it separately under the tags module. Restart after configuration changes.

- `particles`, `kills` and `projectiles` control idle particles, kill bursts and trails independently. Use particle enum names that need no data. To select HEART, grant `rivecore.command.cosmetics` and `rivecore.cosmetic.heart`, then run `/cosmetics HEART`. Use `/cosmetics off` to clear. Stale or ungranted effects stay inactive.
- The idle interval is at least 10 ticks. Each shooter can have one active trail for up to 100 ticks. Kill and projectile cooldowns are separate and reset on logout. Range is 1–64 blocks per axis. Particle recipients must be able to see the owner, and vanished owners are excluded.
- Set `join-sound` to a sound key for the joining player. Use `kill-message` for PvP with MiniMessage components `<killer>` and `<victim>`. Both default to empty. These are server settings independent of the player's chosen particle.
- Put up to 120 trusted MiniMessage strings in `announcements.frames`. The action bar advances every `frame-ticks` ticks and waits an extra `pause-ticks` after the final frame. Leave the list empty when another plugin manages the action bar.

### Disguises

Upgrade shared databases to schema 21 before using the new writers. In `disguise.yml`, reserve sensitive names in addition to the defaults. Nicknames contain 3–16 ASCII letters, digits or underscores. The plugin checks current SQL account names, local online names and local active or pending aliases case-insensitively. A real local account joining takes precedence. Former account names and aliases on other backends are not reserved. Add important names to `reserved` on every backend.

- `/nick <name>` selects a name. `/disguise [name|random] [rank]` can generate a name using `random-prefix` followed by five digits. A visual rank must appear under `visual-ranks` and requires `rivecore.disguise.rank.<id>`. The internal permissions module must be on. Hidden and staff-marked ranks are excluded. Choose public ranks carefully.
- `/unnick` removes the alias and visual rank. `/undisguise` also clears the skin. Selections end at logout or loss of the required permission. The commands affect presentation only. Account lookups, permission checks, moderation, money and audit records continue using real identities. Commands, login, vanilla features and other plugins may reveal those identities.
- Inspection requires `rivecore.staff.mode` and the command's own permission. `/realname <alias>` shows the currently visible account, visual rank and UUID. `/disguisehistory <account>` lists the latest 50 accepted requests across servers. Both reads are audited. The request log can include a selection that was superseded, disconnected or lost permission before application. A dash indicates an alias removal.

#### Optional skins

No skin is bundled. Add only textures you have permission to use. Define `skins.<id>.hash` as a quoted 64-character lowercase hexadecimal Minecraft texture identifier, and optionally set `skins.<id>.model` to `slim` or `classic`. Restart and grant both `rivecore.command.skin` and `rivecore.disguise.skin.<id>`. Use `/skin <id>` or `/skin off`. The server accepts no user-supplied URLs.

The [Paper player profile API](https://jd.papermc.io/paper/26.4.1/org/bukkit/entity/Player.html) refreshes the profile for viewers. RiveCore changes only textures and restores the previous property when it still owns the override. [Modified textures](https://jd.papermc.io/paper/26.4.1/org/bukkit/profile/PlayerTextures.html) lose their signature. Clients requiring signed textures may ignore them. Verify rendering in staging. No profile-name swap or client-side anonymity is provided.

PlaceholderAPI 2.12.3 is optional. Available placeholders are %rivecore_rank%, %rivecore_rank_prefix%, %rivecore_rank_suffix%, %rivecore_rank_weight%, %rivecore_displayname%, %rivecore_tag%, %rivecore_ping%, %rivecore_server%, %rivecore_online% and %rivecore_network_online%. The snapshot updates every ten seconds. Hidden and unavailable subjects return empty values. Viewer-independent placeholders exclude private balances, activity, sanctions, vanish state and staff records.

## Provider verification

Use a disposable loopback database called rive_test with an account allowed to create and update its tables. Set RIVE_TEST_JDBC_URL to a direct loopback URL such as jdbc:postgresql://127.0.0.1:25479/rive_test. Supply RIVE_TEST_USER and RIVE_TEST_PASSWORD through the environment, then run `./gradlew :rive-storage:providerTest`. This explicit test writes synthetic records and does not erase old data. Keep it separate from the default tests and real databases. The [PostgreSQL test binaries](https://github.com/zonkyio/embedded-postgres-binaries) allowed an isolated Windows test using the [initdb](https://www.postgresql.org/docs/18/app-initdb.html) and [pg_ctl](https://www.postgresql.org/docs/18/app-pg-ctl.html) utilities.

## Isolated development services

[Compose](../compose.yaml) binds the four development services to loopback. Use Docker Compose with health check support on a development machine. Use fresh random secrets in the current shell. The following PowerShell commands illustrate the same checks as the [verification workflow](../.github/workflows/verify.yml).

```powershell
$env:RIVE_TEST_USER = 'rive'
$env:RIVE_TEST_PASSWORD = [guid]::NewGuid().ToString('N')
$env:RIVE_TEST_ROOT_PASSWORD = [guid]::NewGuid().ToString('N')
$env:RIVE_TEST_REDIS_PASSWORD = [guid]::NewGuid().ToString('N')
$env:RIVE_REDIS_KEY = [guid]::NewGuid().ToString('N') + [guid]::NewGuid().ToString('N')
$env:RIVE_REDIS_URL = "redis://:$env:RIVE_TEST_REDIS_PASSWORD@127.0.0.1:26379"
docker compose up --wait --wait-timeout 150
$env:RIVE_TEST_JDBC_URL = 'jdbc:postgresql://127.0.0.1:25479/rive_test'
.\gradlew.bat :rive-storage:providerTest
$env:RIVE_TEST_JDBC_URL = 'jdbc:mysql://127.0.0.1:23306/rive_test'
.\gradlew.bat :rive-storage:providerTest
$env:RIVE_TEST_JDBC_URL = 'jdbc:mariadb://127.0.0.1:23307/rive_test'
.\gradlew.bat :rive-storage:providerTest
.\gradlew.bat :rive-paper:redisTest
docker compose down
```

Use only disposable storage. Check each exit status. Redis tests publish on a random channel and disconnect only the test subscriber. The default build excludes these explicit service tests. These endpoints are for isolated test data. Keep production credentials separate and require verified TLS for remote deployments.
