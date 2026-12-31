# Inventory menus

Use `/homes`, `/warps` or `/kits` to open a directory. Left-click with an empty cursor. The final row contains navigation and close controls. With the shipped layout each page contains up to 45 entries.

- **Search** closes the menu and uses the next chat message as a case-insensitive text filter across all pages. Enter up to 64 characters within 60 seconds. Type `cancel` to abandon input. Opening another inventory also ends the prompt.
- **Back to all** returns to the original unfiltered page, including after more than one search.
- **View only** means the player lacks the corresponding action command. Kits also require their individual `rivecore.kit.<id>` permission to appear. Selecting an entry uses its stored name and the namespaced command. Normal permission, cooldown and delivery checks still apply.
- **Cancel**, closing the loading inventory, or opening another inventory discards the pending display. Reopen the directory to fetch changed records. Entries are a snapshot, and permissions are checked again on navigation and selection.
- **Freeze** closes a RiveCore menu and invalidates its queued actions. Unfreezing does not reopen a menu. If staff interrupt a private prompt, the next reply is discarded even after unfreezing. Opening another inventory or disconnecting also ends the prompt.

## Player selection

On duty, choose a player tool in `/staff` to inspect, freeze, teleport or inspect an inventory. The ticket assignment screen uses the same player list. Search matches account names. **Back to all** clears a search, and **Back** on an unfiltered page returns to the staff tools or reloads the ticket. A ticket excludes its creator, target, current assignee and players without claim access.

Each page uses the current visible online players. A rendered slot stays bound to its original connection. Selection is refused if that player left, reconnected or became hidden. The server checks staff duty and tool permission before using a tool, and checks assignment permissions and recipient eligibility again at confirmation.

The default `directory.icons.players` material is `PLAYER_HEAD`. Heads use a static Paper profile containing the current UUID, name and available texture properties. The menu sets that component after the display metadata so a missing texture does not trigger Paper's profile update path. A player without texture data may appear with a default skin. Set a different item material to omit profiles. Edit `directory.player` and `directory.player-lore` to customize labels. The `<value>` placeholder inserts a literal account name.

## Player profiles

Run `/profile --menu [player]` in game, or use the configured `/playerinfo` and `/userinfo` aliases. The original text command remains available with `/profile [player]`. A lookup accepts an account name or UUID. **Refresh** reloads that account by UUID. Viewing another player and opening **Browse players** require the profile command's `.others` permission. Successful lookups of another account commit the same metadata audit as text reads before displaying the result.

**Name history** and **Session history** are private by default. The first lists the newest 100 recorded account names, including the initial name if retained. The second lists the newest 100 completed sessions with the server, UTC start and end, and credited duration. Search by name, server or timestamp. **Back** returns to the same account by UUID. Open sessions and session tokens are excluded.

Another account's history requires the profile command's `.others` node plus `.names.others` or `.sessions.others` on the same base node. See [profile permissions](Permissions.md#profile-history). Each view checks permission and visibility before the read, again before display and on search or page navigation. Set `profile-history.names` or `profile-history.sessions` to `false` in `config.yml` and restart to hide that view for everyone. These settings affect display only. They leave stored history and cumulative playtime untouched. Configure [history retention](Operations.md#profile-history-retention) separately to expire records. Both expiry windows are off by default.

The card shows first join, last recorded activity and playtime. For visible local players it adds the current session once, using the same start time that will be credited on logout. It shows the online head and local server name. Players on other servers use the same card as offline accounts. Hidden local players return an unknown-player error. Closing a loading inventory discards its result. Refresh after a change in status.

`/playtime [player]` uses the same total as the card and shows days, hours, minutes and seconds with millisecond precision. The menu shows whole seconds. An offline account or an account connected to another backend shows only credited time. Reading the total never writes playtime. A lookup of another player requires the playtime command's `.others` node and commits a `read.playtime` audit before display. [PlaceholderAPI](PlaceholderAPI.md#private-values) uses a separate snapshot of completed sessions.

Edit `profile-card` in [menus.yml](../rive-paper/src/main/resources/menus.yml) to customize the MiniMessage labels and lore. The placeholders `<name>`, `<uuid>`, `<first>`, `<last>`, `<server>`, `<session>` and `<total>` insert literal values. Timestamps use UTC. Customize history entries under `profile-log.name` and `profile-log.session` in the same file.

## Permission inspection

Open `/permission menu` with `rivecore.permission.manage` or the configured override. Use **Player permissions** for a visible player or **Group permissions** for a rank and its immediate parents. Use `/permission menu user <player>` with an exact name or UUID for an offline account, or `/permission menu group <rank>` for a specific rank. The browser is read-only.

Search direct rules by node or context. Hover to see the stored value, owner, context and expiry, including expired entries. Selecting a rule checks its effective value for a player. A group rule asks you to select the player. A wildcard asks for an exact node. **Effective permission** on the first screen also accepts nodes without a direct rule.

The result identifies the matching rule and its source. The engine applies grant scope, inheritance, expiry and context to the requested node. Online checks use this server and the player's current world. Offline checks use this server alone. **Back** restores the prior search and page. Reopen a directory to read changed rules. The plugin records metadata for rule and group reads and effective checks, rechecks access on navigation and withholds results after a change of world, visibility or connection.

## Server selection

With network and Velocity routing enabled, use `/rivecore:server --menu` in game. The menu requires the server command permission and excludes the current backend. It lists only the configured destinations and groups. Search accepts part of a server ID or group name. Direct entries show player counts, capacity and TPS only with access to `/serverstatus`, `/servers` or `/network`.

A missing or expired heartbeat, zero capacity or a full server disables that entry. A group is disabled when none of its other members is available. Selecting an available entry reads the latest registrations again, then uses the normal audited, signed transfer path. A group chooses the least occupied eligible member at selection time. The destination makes the final admission decision. Reopen the menu to refresh availability. Use the direct text command for a configured backend that does not publish RiveCore heartbeats.

## Rank, grant and punishment prompts

Every menu uses its opening command's authority. The server checks that permission on click, page change and prompt submission. Selecting another operation can require additional access. The final SQL change still enforces the applicable policy, scope and target safeguards.

- `/rank editor` asks for confirmation before creating a rank or editing an existing one. Review the operation and value before accepting.
- `/grant <player>` requires access to both the grant and ogrant commands. Choose a rank with delegation permission and a duration, then type the reason. The scope is always the current server. The old `menus.yml` scope list is ignored. Use the console for other scopes.
- `/punish <player>` lists permitted actions and templates. A manual reason and a grant reason are literal chat input. Text such as `-s`, `#spam` or `delay=1d` in that input stays in the reason. Use a command to request command options directly.

## Staff review screens

Punishment history, case details, evidence, interactive case edits, report queues and appeal reviews bind results to the loading inventory. Closing it, starting another menu or leaving the server discards the pending display. The underlying read and its metadata audit may still finish. The plugin checks the command permission again when displaying results and when handling a button or changing pages. A player can still see an already displayed page until it closes. These checks use the backend’s current permission snapshot, subject to normal [network synchronization](Operations.md) delays.

## Layout

Edit the `directory` section of [menus.yml](../rive-paper/src/main/resources/menus.yml) and restart. Existing installations use bundled defaults for missing keys. Choose two through six rows and five distinct zero-based columns in the final row. Use valid non-air Paper item materials. Invalid geometry or icons prevent startup. Review screens use the loading indicator and close control from this section. Their populated layouts retain the existing six rows.

The filtered title accepts `<value>` for the directory and `<query>` for the filter. Item titles and lore accept `<value>` for the entry. Configure these templates with MiniMessage. Entry names and search text are inserted as literal text.

## Repeat the interaction checks

Run `./gradlew :rive-paper:test --tests dev.rive.paper.MenuDirectoryTest` for filter boundaries, page restoration, layout validation and permission filtering.

The optional [packet fixture](../tests/menu-check.mjs) uses protocol 779. Use a disposable Paper 26.4.1 server bound only to 127.0.0.1 on port 25584 with compression disabled, a whitelist and the default English menu layout. Use offline mode only in this isolated test. Keep other plugins and external services disabled.

1. Give the disposable RiveTest account permission to list and use homes, warps and kits. Prepare exactly 47 homes named home00 through home46 at a safe position. Use the 50-home tier when creating them with commands. Keep warps and kits empty.
2. Put a known quantity of stone in the first hotbar slot. Note the slot numbers and counts with `minecraft:data get entity RiveTest Inventory` on the server console.
3. Run `node tests/client.mjs RiveTest --menus` from the repository root. The test exercises shift-click, right-click, number-key swap, player inventory clicks, repeated next clicks, search, back, previous, empty results, closing, warps and kits. It exits unsuccessfully if the expected screens or items are missing.
4. Before disconnection, compare the server-side inventory with the original. The packet check alone cannot verify persistent inventory contents. Verify that search messages were absent from public chat. Separately exercise freezing during navigation, closing a loading screen while storage is delayed and real interactions with the deployment's other plugins.

For the separate staff fixture, use the same private server and default permissions. Prepare a SecondTest profile with one warning whose reason is `review fixture`. Have SecondTest submit `/request help fixture` as the only ticket. Keep the resolved queue empty. Grant RiveTest punishment history and evidence, reports, reportinfo and claimreport access. Run `node tests/client.mjs RiveTest --reviews`. It opens history, details, evidence and the ticket action menu. It checks that an empty resolved queue and an unknown case ID leave no open inventory. It does not modify the ticket or warning.

## Velocity server selector test

Use two disposable Paper 26.4.1 backends with the shipped English layout, PostgreSQL, modern forwarding and the configured [signed transfer channel](Operations.md). Keep the entire test on loopback. Use Velocity on port 25585 with compression disabled, the synthetic RiveTest account and an isolated offline whitelist. The backend IDs must be `lobby` and `survival`. Register both in `network.yml` with a group named `games` containing both. Start on lobby. Wait for both heartbeats.

On the disposable fixture only, assign RiveTest `rivecore.command.server` and `rivecore.admin.status` globally. Grant `rivecore.command.serverstatus` with the context `server=survival` only. Leave `rivecore.command.servers` and `rivecore.command.network` unset. Clear test client environment overrides. Run `node tests/server-menu-test.mjs`. The client verifies the text list, status visibility on both servers, filtered direct selection and the return trip through the group. It checks each destination with the backend's status command. For the optional `--revoke` check, use the lobby console to deny RiveTest `rivecore.command.server` when prompted. The client waits 12 seconds for the permission change before clicking. Confirm the click is refused and the player remains on lobby.

## Two-reviewer decision test

Run `./gradlew build`, then `node tests/decision-test.mjs` from the repository root with JDK 25 and Node 26. Leave port 25584 free and clear any RIVE_TEST_* overrides. Provide the Paper 26.4.1 build 93 launcher at `.work/paper.jar` and an existing private test installation under `.work/server` with an accepted EULA file and the cached `cache/mojang_26.4.1.jar`. The test requires prior acceptance for local testing. It copies that file into the disposable test installation without changing the agreement.

The runner creates a new private directory under `.work/decision-*`. It starts a whitelisted, loopback-only server with a fresh world, the packaged plugin and a separate SQLite database. Two synthetic staff accounts use commands, prompts and inventory clicks. The runner inspects persisted results through a read-only connection.

It checks cancellation, concurrent edits, evidence changes, permission loss during input, appeal approval and ticket handling. It also verifies player head UUIDs, navigation, hidden players, stale selections after reconnect, and access after losing permission or leaving duty. Profile checks cover the text command, menu aliases, access revocation, self and other accounts, return navigation, auditing, vanish and offline display.

Permission checks cover rule search, an out-of-scope denial, an inherited result, hidden players, revocation during input and an offline account. The test also covers a revoked rank prompt, delegation and action revocation at confirmation, literal reasons and appeal denial without punishment revocation.

For the inventory check, the fixture places known stacks of stone and diamonds in separate hotbar slots. A console query checks that the cursor is empty, that there are no dropped items within three blocks and that the full inventory matches the original. It repeats the checks after attempted quick moves, a right click, hotbar swap, throw, double click and regular inventory click, then after duty exit, ordinary actions and a reconnect.

Use `node tests/decision-test.mjs --social-spy` for a three-client check with a custom monitoring permission. It verifies private message and reply delivery, a hidden sender and recipient, permission revocation and opt-in.

Use `node tests/decision-test.mjs --duty-time` for a two-player check of the staff tool menu, active and ended duty, visibility changes, audited statistics, command usage and staff notes.

Use `node tests/decision-test.mjs --settings` to hold a SQLite writer during quick preference changes and verify double toggles, explicit values, account isolation and a reconnect. It uses the same private setup as the menu checks.

Use `node tests/decision-test.mjs --playtime` to compare the command with the active session start and the credited time in SQLite. It checks two logins, both logouts, offline reads, audit, vanish and permission revocation.

Use `node tests/decision-test.mjs --retention` to exercise opt-in cleanup on the disposable database. It seeds old names and sessions, checks the menus before cleanup, waits for a scheduled pass and checks the current account and logout. Repeat with `--retention-disabled` instead to verify that disabling the profiles module preserves all rows for a full maintenance interval.

Use `node tests/decision-test.mjs --interruptions` to run just the interruption cases. A separate connection to the disposable SQLite database temporarily holds a write lock and rolls it back without changing rows. The test dismisses, cancels or replaces a loading screen while the audit write is blocked. After the audit commits, it checks that the old screen never reopens. It also checks the inventory, cursor, nearby drops and private chat after freezing and unfreezing during selection and search.

The original world and database are never opened. The server stops after the run. The printed fixture path contains the logs and test database for inspection. Keep these local and remove the disposable directory when finished.
