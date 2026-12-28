# RiveCore — Advanced All-in-One Minecraft Network Core

## 1. Project objective

Act as a senior Java software engineer, Minecraft plugin developer, database architect, and cybersecurity engineer.

Develop a complete, production-ready, enterprise-grade Minecraft network core plugin named **RiveCore** for Minecraft Java Edition 26.4.1.

The plugin must combine and improve upon the functionality of:

- LuckPerms: https://github.com/LuckPerms/LuckPerms
- EssentialsX: https://github.com/essentialsx/essentials
- Phoenix: https://refinedev.org/product/phoenix

Study their publicly available documentation, features, and APIs before implementing the project.

RiveCore must be an original, standalone implementation. Do not copy proprietary source code or violate open-source licenses.

The objective is to allow server owners to replace multiple administration plugins with one powerful, lightweight, configurable, and scalable solution.

Do not create a basic demonstration, prototype, or incomplete plugin. Build a fully functional product suitable for production Minecraft networks.

## 2. Technical requirements

- Minecraft version: 26.4.1
- Server software: Paper
- Programming language: Java 25
- Build system: Gradle Kotlin DSL
- API version: 26.4.1
- Use the official Paper Maven repository.
- Resolve and pin a verified Paper API 26.4.1 build.
- Use Adventure API and MiniMessage.
- Use modern Java language features where appropriate.
- Use Paper Brigadier command registration.
- Support intelligent command suggestions and tab completion.
- Avoid NMS, reflection, and version-specific internals whenever possible.
- Use HikariCP for SQL connection pooling.
- Support SQLite, MySQL, MariaDB, and PostgreSQL.
- Support optional Redis for cross-server synchronization.
- Support Velocity through a dedicated companion plugin.
- Support standalone servers without Redis or a proxy.
- Provide optional PlaceholderAPI and Vault integrations where compatible.
- Provide a comprehensive public developer API.
- Use GitHub Actions for automated building and testing.

Verify all dependencies against official documentation. Never invent dependency versions, classes, methods, or API functionality.

## 3. Architecture

Design RiveCore as a modular monolith with independent services and clearly defined interfaces.

Suggested Gradle modules:

- rive-api
- rive-common
- rive-storage
- rive-paper
- rive-velocity
- rive-web

Suggested internal feature modules:

- permissions
- ranks
- grants
- profiles
- punishments
- essentials
- teleportation
- economy
- moderation
- staff
- chat
- reports
- disguise
- tags
- cosmetics
- scoreboard
- network
- security
- audit
- integrations
- configuration
- localization
- menus
- commands

The Paper build must produce one deployable plugin JAR containing all enabled server-side functionality. Velocity and the optional web application may have separate artifacts.

Each module must support:

- Independent configuration.
- Explicit lifecycle management.
- Dependency injection.
- Service interfaces.
- Event-driven communication.
- Asynchronous storage operations.
- Proper initialization and shutdown.
- Unit and integration testing.
- Clear separation between business logic and Minecraft platform code.

Disabling a module must unregister or disable its commands, listeners, tasks, and integrations without breaking unrelated modules.

## 4. Advanced permissions system

Implement a powerful permissions engine comparable to LuckPerms.

Features:

- UUID-based user management.
- Permission groups and ranks.
- Multiple groups per user.
- Direct player permissions.
- Group permission inheritance.
- Nested inheritance.
- Positive and negative permissions.
- Wildcard permissions.
- Temporary permissions.
- Permanent permissions.
- Permission expiration.
- Server-specific permissions.
- World-specific permissions.
- Custom permission contexts.
- Rank weights and priorities.
- Primary group selection.
- Permission calculation caching.
- Automatic cache invalidation.
- Online permission updates without reconnecting.
- Offline player permission management.
- Permission tree visualization.
- Permission search.
- Effective permission inspection.
- Permission check debugging and verbose mode.
- Import and export.
- LuckPerms migration support.
- Compatibility with Bukkit and Paper permission checks.

The permissions engine must integrate with standard Player#hasPermission checks so other plugins can consume permissions normally.

Implement deterministic permission resolution, inheritance cycle detection, context matching, and explicit conflict-resolution rules.

Never require players to be operators for standard administrative functionality.

Commands:

- `/permission user <player> info`
- `/permission user <player> set <node> <true|false>`
- `/permission user <player> unset <node>`
- `/permission user <player> settemp <node> <value> <duration>`
- `/permission user <player> check <node>`
- `/permission group <group> set <node> <value>`
- `/permission group <group> unset <node>`
- `/permission tree`
- `/permission verbose`
- `/permission search <node>`
- `/permission editor`
- `/permission import`
- `/permission export`

Provide aliases such as `/perm` and `/perms`.

## 5. Rank management system

Implement a complete rank system with:

- Unlimited custom ranks.
- Configurable display names.
- Prefixes and suffixes.
- RGB colors and MiniMessage formatting.
- Rank weights.
- Rank inheritance.
- Default ranks.
- Staff ranks.
- Donor ranks.
- Hidden ranks.
- Server-specific ranks.
- Rank metadata.
- Chat formatting.
- Nametag formatting.
- Tablist formatting.
- Promotion and demotion tracks.
- Multiple simultaneous ranks.

Default example ranks:

| Rank | Weight |
|---|---:|
| Owner | 1000 |
| Developer | 950 |
| Manager | 900 |
| Administrator | 800 |
| Senior Moderator | 700 |
| Moderator | 600 |
| Helper | 500 |
| Builder | 400 |
| Media | 300 |
| MVP | 200 |
| VIP | 100 |
| Default | 0 |

All ranks must be fully customizable.

Commands:

- `/rank create <name>`
- `/rank delete <name>`
- `/rank rename <rank> <name>`
- `/rank list`
- `/rank info <rank>`
- `/rank setprefix <rank> <prefix>`
- `/rank setsuffix <rank> <suffix>`
- `/rank setweight <rank> <weight>`
- `/rank setcolor <rank> <color>`
- `/rank inherit <rank> <parent>`
- `/rank editor`
- `/promote <player> <track>`
- `/demote <player> <track>`

Provide inventory-based rank creation and editing menus.

## 6. Grant system

Implement a complete rank grant system.

Every grant must contain:

- Unique grant ID.
- Target UUID.
- Rank.
- Issuer UUID or console identity.
- Reason.
- Creation timestamp.
- Expiration timestamp.
- Server scope.
- Current status.
- Revocation information.

Support permanent grants, temporary grants, scheduled grants, multiple grants, grant history, automatic expiration, and cross-server synchronization.

Commands:

- `/grant <player>`
- `/ogrant <player> <rank> <duration> <reason>`
- `/grants <player>`
- `/ungrant <player> <grant-id>`
- `/grantinfo <grant-id>`

Create an interactive grant workflow:

1. Select rank.
2. Select duration.
3. Select server scope.
4. Enter reason.
5. Confirm grant.

Staff members must not be able to grant ranks or permissions beyond their delegated authority.

All grant changes must be audited.

## 7. Punishment system

Implement a complete network-wide moderation and punishment engine.

Punishment types:

- Permanent ban.
- Temporary ban.
- IP ban.
- Blacklist.
- Temporary mute.
- Permanent mute.
- Shadow mute.
- Kick.
- Warning.
- Temporary command restrictions.

Features:

- Unique punishment IDs.
- Punishment templates.
- Configurable escalation rules.
- Silent punishments.
- Public punishment announcements.
- Offline player punishments.
- Server-specific punishments.
- Network-wide punishments.
- Punishment history.
- Evidence URLs.
- Staff notes.
- Punishment appeals.
- Automatic expiration.
- Punishment editing and revocation.
- Alt-account investigation.
- Punishment statistics.
- Custom disconnect screens.
- Custom muted-player messages.
- Staff immunity and hierarchy checks.
- Optional Discord notifications.

Commands:

- `/ban <player> <reason>`
- `/tempban <player> <duration> <reason>`
- `/ipban <player> <reason>`
- `/blacklist <player> <reason>`
- `/mute <player> <reason>`
- `/tempmute <player> <duration> <reason>`
- `/shadowmute <player> <reason>`
- `/kick <player> <reason>`
- `/warn <player> <reason>`
- `/unban <player> <reason>`
- `/unmute <player> <reason>`
- `/unblacklist <player> <reason>`
- `/punish <player>`
- `/history <player>`
- `/punishments <player>`
- `/punishmentinfo <id>`
- `/alts <player>`
- `/staffhistory <staff>`

Provide interactive punishment menus, history menus, evidence menus, and confirmation menus.

Support human-readable durations such as `30s`, `10m`, `2h`, `7d`, `30d`, `1y`, and `permanent`.

Never automatically punish accounts solely because they share an IP address.

## 8. Essential commands

Implement a comprehensive collection of commands comparable to EssentialsX.

### Player utilities

- `/fly`
- `/flyspeed`
- `/walkspeed`
- `/speed`
- `/gamemode`
- `/gmc`
- `/gms`
- `/gma`
- `/gmsp`
- `/god`
- `/heal`
- `/feed`
- `/repair`
- `/repairall`
- `/hat`
- `/near`
- `/suicide`
- `/extinguish`
- `/clearinventory`
- `/enderchest`
- `/invsee`
- `/workbench`
- `/anvil`
- `/smithing`
- `/stonecutter`
- `/grindstone`
- `/loom`
- `/cartographytable`
- `/enchant`
- `/give`
- `/item`
- `/more`
- `/skull`
- `/itemname`
- `/itemlore`
- `/potion`
- `/effect`
- `/kit`
- `/kits`
- `/createkit`
- `/deletekit`

### Teleportation

- `/tp`
- `/tphere`
- `/tpall`
- `/tppos`
- `/back`
- `/spawn`
- `/setspawn`
- `/warp`
- `/warps`
- `/setwarp`
- `/delwarp`
- `/rtp`
- `/top`
- `/jump`

Include teleport cooldowns, warmups, safety checks, request expiration, movement cancellation, combat restrictions, and permission-based home limits.

### World management

- `/day`
- `/night`
- `/time`
- `/weather`
- `/sun`
- `/rain`
- `/thunder`
- `/difficulty`
- `/gamerule`
- `/world`
- `/setworldspawn`
- `/mobkill`
- `/lightning`
- `/fireball`
- `/tree`

### Server utilities

- `/ping`
- `/tps`
- `/mspt`
- `/ram`
- `/uptime`
- `/serverinfo`
- `/list`
- `/seen`
- `/whois`
- `/playtime`
- `/afk`
- `/realname`
- `/gc`
- `/sudo`
- `/maintenance`
- `/whitelist`
- `/restart`
- `/shutdown`

Every command must include:

- Permission nodes.
- Permission-aware tab completion.
- Configurable aliases.
- Configurable usage messages.
- Target validation.
- Console support where appropriate.
- Self and other-player permission separation.
- Cooldowns where applicable.
- Optional command costs.
- Audit logging for sensitive operations.
- Clear error handling.

Administrative commands such as sudo must have strict authority checks and must not become permission-escalation mechanisms.

## 9. Staff management system

Implement a professional staff management suite.

Features:

- Staff mode.
- Staff duty mode.
- Staff visibility controls.
- Vanish.
- Silent join and leave.
- Staff chat.
- Admin chat.
- Management chat.
- Builder chat.
- Staff teleportation.
- Random player inspection.
- Player freezing.
- Staff inventory tools.
- Inventory inspection.
- Ender chest inspection.
- Player information inspection.
- Staff activity tracking.
- Staff playtime.
- Staff punishment statistics.
- Staff report statistics.
- Staff notes.
- Staff alerts.
- Staff join and leave notifications.
- Cross-server staff messaging.
- Staff server switching notifications.
- Staff permission hierarchy.

Commands:

- `/staff`
- `/staffmode`
- `/staffduty`
- `/staffchat`
- `/adminchat`
- `/managementchat`
- `/builderchat`
- `/stafflist`
- `/staffinfo <player>`
- `/staffstats <player>`
- `/vanish`
- `/freeze <player>`
- `/unfreeze <player>`
- `/randomtp`
- `/inspect <player>`
- `/staffnotes <player>`
- `/alerts`

### Staff mode inventory

Provide configurable tools:

- Compass: teleportation tool.
- Book: player inspection.
- Ice: freeze player.
- Ender pearl: random teleport.
- Chest: inventory inspection.
- Clock: online staff list.
- Paper: report management.
- Dye: vanish toggle.
- Barrier: exit staff mode.

Staff mode must safely preserve and restore the player's original inventory, armor, offhand, location, gamemode, flight status, and relevant state.

Handle disconnects, server crashes, restarts, deaths, and server transfers without item duplication or inventory loss.

### Vanish

Vanish must properly handle:

- Player visibility.
- Tablist visibility.
- Join and quit messages.
- Server list counts where supported.
- Player targeting.
- Item pickup.
- Entity interactions.
- Mob targeting.
- Collision.
- Pressure plates where supported.
- Staff-only visibility.
- Optional action-bar indicators.

Never expose vanished staff through ordinary player-facing commands or placeholders.

## 10. Reports and player requests

Implement a complete ticket-based reporting system.

Features:

- Player reports.
- Help requests.
- Configurable report categories.
- Report cooldowns.
- Duplicate report detection.
- Evidence attachments.
- Report assignment.
- Report claiming.
- Report resolution.
- Report history.
- Staff notifications.
- Cross-server reports.
- Report priority levels.
- Staff performance statistics.
- Optional Discord integration.

Commands:

- `/report <player> <reason>`
- `/request <message>`
- `/reports`
- `/reportinfo <id>`
- `/claimreport <id>`
- `/closereport <id>`
- `/tickets`

Create professional inventory interfaces for report management.

## 11. Player profiles

Each player must have a persistent UUID-based profile containing:

- Username and username history.
- First join.
- Last seen.
- Current server.
- Online status.
- Total playtime.
- Session playtime.
- Assigned ranks.
- Direct permissions.
- Rank grants.
- Punishment history.
- Staff notes.
- Reports.
- Economy balance.
- Selected tag.
- Player preferences.
- Homes.
- Mail.
- Ignored players.
- Optional login history.

Commands:

- `/profile <player>`
- `/playerinfo <player>`
- `/userinfo <player>`
- `/settings`
- `/notes <player>`

Implement privacy controls, data retention policies, and restricted access to sensitive information.

## 12. Chat management

Implement a fully configurable modern chat engine.

Features:

- Rank-based chat formatting.
- Per-server chat formats.
- Global chat.
- Local chat.
- Staff chat.
- Private messages.
- RGB and gradient formatting.
- Clickable messages.
- Hover information.
- Player mentions.
- Mention sounds.
- Anti-spam.
- Anti-flood.
- Duplicate message prevention.
- Caps filter.
- Advertisement filter.
- Configurable profanity filter.
- Regex filters.
- Blocked words.
- Chat cooldowns.
- Slow mode.
- Chat locking.
- Chat clearing.
- Social spy.
- Command spy.
- Chat snapshots.
- Chat reports.
- Join and quit formatting.

Commands:

- `/chat`
- `/mutechat`
- `/clearchat`
- `/slowchat <duration>`
- `/chatfilter`
- `/chatlog <player>`
- `/chatcolor`

Use modern Paper chat events and Adventure components.

Do not unnecessarily break Minecraft's signed chat behavior. Properly escape untrusted MiniMessage input.

## 13. Economy system

Implement an optional built-in economy with:

- Player balances.
- Starting balance.
- Multiple currencies.
- Payment transactions.
- Offline player support.
- Transaction history.
- Balance leaderboards.
- Configurable transaction limits.
- Payment toggles.
- Administrative balance management.
- Vault economy compatibility where supported.
- Cross-server synchronization.
- Atomic database transactions.

Commands:

- `/balance`
- `/bal`
- `/baltop`
- `/pay <player> <amount>`
- `/paytoggle`
- `/eco give <player> <amount>`
- `/eco take <player> <amount>`
- `/eco set <player> <amount>`
- `/eco reset <player>`
- `/transactions <player>`

Use exact decimal arithmetic or integer minor units for currency.

Prevent negative payments, overflow, race conditions, duplicated transactions, and unintended money creation.

## 14. Disguise system

Implement a configurable disguise system using supported APIs or an explicitly documented optional integration.

Features:

- Nickname disguises.
- Display name changes.
- Skin disguises where supported.
- Visual rank disguises.
- Random nicknames.
- Disguise history.
- Disguise inspection.
- Automatic nickname validation.
- Restricted and reserved names.
- Staff-only real identity lookup.

Commands:

- `/disguise`
- `/undisguise`
- `/nick <nickname>`
- `/unnick`
- `/skin`
- `/realname <nickname>`
- `/disguisehistory <player>`

Disguises must never change a player's real permissions, UUID, economy identity, punishment identity, or audit identity.

If complete skin disguises cannot be implemented using supported APIs, clearly document the limitation instead of using fragile undocumented internals.

## 15. Tags and cosmetics

Implement optional cosmetic modules.

Features:

- Custom player tags.
- Tag categories.
- Tag permissions.
- Tag previews.
- Animated announcements.
- Join messages.
- Join sounds.
- Kill messages.
- Kill effects.
- Projectile trails.
- Particle cosmetics.
- Configurable cosmetic cooldowns.

Commands:

- `/tags`
- `/tag`
- `/cosmetics`
- `/chatcolor`
- `/namecolor`

All cosmetics must be configurable and independently disableable.

## 16. Scoreboard, tablist and nametags

Implement an optional display system with:

- Per-world scoreboards.
- Per-server scoreboards.
- Animated scoreboard lines.
- Configurable refresh rates.
- Tablist headers and footers.
- Rank-based player sorting.
- Rank prefixes and suffixes.
- Nametags.
- Below-name objectives.
- Placeholder support.
- Individual player visibility preferences.
- Server-specific layouts.
- Vanish compatibility.
- Disguise compatibility.

Avoid flickering, unnecessary packet traffic, and recreating objectives every tick.

Support coexistence with third-party scoreboard and tablist plugins when the corresponding RiveCore module is disabled.

## 17. Network management

Support both standalone Paper servers and Velocity networks.

Network features:

- Global permissions.
- Global ranks and grants.
- Global punishments.
- Shared player profiles.
- Cross-server messaging.
- Cross-server staff chat.
- Cross-server reports.
- Cross-server economy.
- Global player lookup.
- Server registration.
- Server heartbeat.
- Server status monitoring.
- Server player counts.
- Maintenance mode.
- Network whitelist.
- Server groups.
- Server-specific permissions.
- Network announcements.
- Authorized remote command execution.

Commands:

- `/server`
- `/servers`
- `/send <player> <server>`
- `/find <player>`
- `/glist`
- `/globalbroadcast`
- `/network`
- `/serverstatus`
- `/maintenance`
- `/networkwhitelist`

Use Redis for optional distributed messaging and cache invalidation.

Use authenticated, versioned network messages with correlation IDs, idempotency, retry policies, duplicate-event handling, and replay protection.

Never trust arbitrary client plugin messages as administrative instructions.

## 18. Security system

Implement security as a fundamental requirement.

Features:

- Staff rank hierarchy.
- Permission escalation prevention.
- Staff action restrictions.
- Configurable protected accounts.
- Sensitive command auditing.
- Rate limiting.
- SQL injection prevention.
- Input validation.
- Secure database credentials.
- Optional staff two-factor authentication.
- TOTP authentication.
- Hashed recovery codes.
- Configurable login restrictions.
- Optional VPN detection integration.
- Administrative session management.

Provide optional account association using protected IP-derived identifiers.

Restrict access to raw IP addresses and avoid storing them unnecessarily.

Never include backdoors, hidden operator accounts, developer bypasses, hardcoded credentials, undisclosed telemetry, or unauthorized remote access.

Security-sensitive modules must fail safely when required services are unavailable.

## 19. Web administration panel

Build an optional, self-hosted web administration application.

Use:

- Java 25 backend.
- Spring Boot version compatible with Java 25.
- REST API.
- React and TypeScript frontend.
- Responsive design.
- Light and dark modes.
- Secure authentication.
- Role-based access control.

Pages:

- Dashboard.
- Online players.
- Player profiles.
- Rank management.
- Permission editor.
- Grant management.
- Punishment management.
- Reports.
- Staff activity.
- Server monitoring.
- Economy statistics.
- Audit logs.
- Settings.

The permission editor must support:

- Editing player permissions.
- Editing rank permissions.
- Editing inheritance.
- Searching permission nodes.
- Editing contexts.
- Temporary permissions.
- Visual permission states.
- Unsaved change detection.
- Change previews.
- Conflict detection.
- Atomic change application.
- Audit history.

Implement secure, short-lived editor sessions generated from `/rivecore editor`.

Never expose the dashboard publicly without authentication. Require HTTPS for production deployments.

The Minecraft plugin must operate normally without the web panel.

## 20. Discord integration

Implement optional Discord webhook and bot integrations.

Supported notifications:

- Punishment creation.
- Punishment removal.
- Rank grants.
- Rank revocation.
- Staff join and leave.
- Staff server switching.
- Reports.
- Server startup and shutdown.
- Security alerts.
- Maintenance events.
- Administrative errors.

Support configurable embed colors, messages, fields, webhook destinations, and notification types.

Optional bot features:

- Minecraft account linking.
- Discord role synchronization.
- Staff chat bridge.
- Server status.
- Player lookup.
- Authorized moderation actions.

Protect Discord bot tokens and webhook URLs. Apply the same authorization checks to Discord actions as in-game actions.

## 21. Configuration system

Generate well-documented configuration files on first startup.

Suggested files:

- `config.yml`
- `database.yml`
- `redis.yml`
- `modules.yml`
- `messages.yml`
- `permissions.yml`
- `ranks.yml`
- `punishments.yml`
- `punishment-templates.yml`
- `essentials.yml`
- `teleportation.yml`
- `economy.yml`
- `staff.yml`
- `chat.yml`
- `filters.yml`
- `reports.yml`
- `tags.yml`
- `cosmetics.yml`
- `scoreboard.yml`
- `tablist.yml`
- `network.yml`
- `security.yml`
- `discord.yml`
- `menus.yml`
- `sounds.yml`
- `web.yml`
- `lang/en_US.yml`

Support:

- MiniMessage.
- RGB colors.
- Gradients.
- Configurable prefixes.
- Configurable command aliases.
- Configurable GUI titles and items.
- Configurable sounds.
- Configurable cooldowns.
- Configurable permissions.
- Localization.
- Configuration validation.
- Configuration versioning.
- Automatic configuration migration.
- Environment-variable-based secret configuration.

Implement `/rivecore reload` and module-specific configuration reloading where safe.

Do not use Bukkit's global reload mechanism.

## 22. GUI framework

Develop a reusable inventory GUI framework.

Features:

- Paginated menus.
- Searchable menus.
- Confirmation dialogs.
- Item builders.
- Custom player heads.
- Dynamic menu updates.
- Configurable layouts.
- Configurable item materials.
- MiniMessage titles and lore.
- Previous and next page buttons.
- Permission-aware buttons.
- Input dialogs.
- Menu history.
- Loading states.
- Error messages.

Create GUIs for ranks, grants, permissions, punishments, player profiles, reports, staff, homes, warps, kits, tags, cosmetics, and server selection.

Prevent item stealing, duplication exploits, stale asynchronous menu updates, unauthorized actions, and inventory interaction vulnerabilities.

## 23. Database and storage

Implement repository abstractions so supported storage providers can be changed without rewriting feature modules.

Create appropriate schemas for:

- players
- player_sessions
- username_history
- ranks
- rank_inheritance
- rank_permissions
- player_permissions
- grants
- punishments
- punishment_evidence
- reports
- staff_notes
- staff_sessions
- balances
- transactions
- homes
- warps
- kits
- kit_cooldowns
- tags
- player_settings
- mail
- ignored_players
- disguises
- login_history
- audit_logs
- servers

Requirements:

- UUID-based identity.
- Prepared statements.
- Database indexes.
- Foreign keys where appropriate.
- Schema migrations.
- Connection pooling for remote SQL databases.
- Transactional consistency.
- Pagination.
- Optimized queries.
- Graceful database reconnects.
- Backup and restore documentation.
- Protection against concurrent data modification.

Do not use YAML as the primary database for player information.

Never perform blocking database operations on the Minecraft main thread.

## 24. Public developer API

Expose a stable API allowing external plugins to interact with RiveCore.

Suggested services:

- RiveAPI
- PermissionService
- RankService
- GrantService
- ProfileService
- PunishmentService
- EconomyService
- StaffService
- ReportService
- ChatService
- TagService
- NetworkService
- AuditService

Expose documented events for:

- Rank creation and modification.
- Permission changes.
- Grant creation, revocation and expiration.
- Punishment creation, removal and expiration.
- Staff mode changes.
- Vanish changes.
- Balance changes.
- Report creation and resolution.
- Profile loading.
- Network server status changes.

Register appropriate services through the Bukkit ServicesManager.

Clearly document event thread guarantees, asynchronous API methods, nullability, error handling, and backwards compatibility expectations.

## 25. PlaceholderAPI integration

Implement placeholders such as:

- `%rivecore_rank%`
- `%rivecore_rank_prefix%`
- `%rivecore_rank_suffix%`
- `%rivecore_rank_weight%`
- `%rivecore_displayname%`
- `%rivecore_balance%`
- `%rivecore_balance_formatted%`
- `%rivecore_tag%`
- `%rivecore_playtime%`
- `%rivecore_ping%`
- `%rivecore_server%`
- `%rivecore_online%`
- `%rivecore_network_online%`
- `%rivecore_staff_online%`
- `%rivecore_punishment_count%`
- `%rivecore_reports_open%`
- `%rivecore_vanished%`
- `%rivecore_first_join%`
- `%rivecore_last_seen%`

Sensitive placeholders must not expose private player information to unauthorized viewers.

Provide a complete placeholder reference.

## 26. Audit logging

Every sensitive administrative action must create an audit record.

Record:

- Actor UUID.
- Actor name.
- Target UUID.
- Action type.
- Previous value.
- New value.
- Reason.
- Server.
- Timestamp.
- Correlation ID.
- Operation result.

Support filtering by player, staff member, action, server, and time range.

Commands:

- `/audit`
- `/audit <player>`
- `/audit staff <player>`
- `/audit action <type>`

Prevent ordinary staff members from deleting or modifying audit records.

Never log passwords, authentication tokens, recovery codes, database credentials, or other secrets.

## 27. Migration tools

Provide migration utilities for existing servers.

Support migration from:

- LuckPerms.
- EssentialsX.
- Compatible punishment plugins.
- Existing SQL or JSON data exports.

Migrate supported data including:

- Players.
- Groups.
- Ranks.
- Permissions.
- Inheritance.
- Temporary permissions.
- Prefixes and suffixes.
- Economy balances.
- Homes.
- Warps.
- Kits.
- Punishments.

Include dry-run mode, validation reports, duplicate detection, backup instructions, rollback procedures, and detailed migration logs.

Never modify or delete original plugin data during import.

Only claim support for migration formats that have actually been implemented and tested.

## 28. Performance requirements

Design for large Minecraft networks with thousands of registered and concurrent players across multiple servers.

Requirements:

- No blocking database calls on the main thread.
- Bounded thread pools.
- Thread-safe caches.
- Efficient permission calculations.
- Event-driven synchronization.
- Batched database operations where safe.
- Efficient asynchronous profile loading.
- Configurable cache expiration.
- Proper task cancellation.
- Proper resource cleanup.
- Minimal unnecessary allocations.
- No busy loops.
- No excessive repeating tasks.
- No unnecessary per-tick database or network operations.

Use Paper schedulers correctly.

Never access non-thread-safe Minecraft APIs from arbitrary asynchronous threads.

Measure performance using benchmarks and profiling instead of making unsupported performance claims.

## 29. Permission naming conventions

Use consistent permission nodes.

Examples:

- `rivecore.command.fly`
- `rivecore.command.fly.others`
- `rivecore.command.gamemode`
- `rivecore.command.gamemode.creative`
- `rivecore.command.heal`
- `rivecore.command.heal.others`
- `rivecore.command.home`
- `rivecore.command.sethome`
- `rivecore.home.limit.5`
- `rivecore.staff.mode`
- `rivecore.staff.chat`
- `rivecore.staff.vanish`
- `rivecore.staff.vanish.see`
- `rivecore.staff.freeze`
- `rivecore.punishment.ban`
- `rivecore.punishment.mute`
- `rivecore.punishment.silent`
- `rivecore.punishment.history`
- `rivecore.rank.manage`
- `rivecore.permission.manage`
- `rivecore.grant.manage`
- `rivecore.economy.admin`
- `rivecore.admin.reload`
- `rivecore.admin.audit`
- `rivecore.admin.editor`
- `rivecore.bypass.cooldown`
- `rivecore.bypass.teleport`
- `rivecore.bypass.chatfilter`

Generate a complete permission reference automatically.

Administrative permissions must default to denied unless explicitly assigned or authorized through a documented bootstrap procedure.

## 30. Main plugin commands

Implement:

- `/rivecore`
- `/rivecore help`
- `/rivecore version`
- `/rivecore reload`
- `/rivecore modules`
- `/rivecore status`
- `/rivecore debug`
- `/rivecore diagnostics`
- `/rivecore editor`
- `/rivecore migrate`
- `/rivecore export`
- `/rivecore import`

The main help menu must dynamically show available commands based on installed modules and player permissions.

Detect command conflicts with other plugins and allow configurable command ownership and aliases.

## 31. Testing and quality assurance

Implement automated tests using JUnit 5 and appropriate compatible testing frameworks.

Test:

- Permission inheritance.
- Wildcard permission resolution.
- Negative permissions.
- Context matching.
- Cyclic inheritance.
- Temporary permission expiration.
- Rank weights.
- Grant expiration.
- Punishment expiration.
- Punishment hierarchy.
- Economy transaction concurrency.
- Database migrations.
- Configuration validation.
- Redis synchronization.
- Command permission checks.
- Input validation.
- Inventory duplication prevention.
- Staff mode state restoration.
- Network message authentication.
- Web API authorization.

Run integration tests against an actual Paper 26.4.1 server.

Verify that the plugin successfully starts, registers commands, loads configuration, connects to storage, processes player joins, handles administrative actions, and shuts down cleanly.

Do not claim tests have passed unless they were actually executed successfully.

## 32. Documentation and deliverables

Provide:

- Complete source code.
- Gradle project configuration.
- Gradle wrapper.
- Compiled Paper plugin JAR.
- Velocity companion JAR.
- Optional web panel source code.
- Default configuration files.
- Installation guide.
- Database setup guide.
- Redis setup guide.
- Velocity setup guide.
- Command documentation.
- Permission documentation.
- Developer API documentation.
- Migration guide.
- Troubleshooting guide.
- Security documentation.
- CHANGELOG.md.
- README.md.
- LICENSE.
- THIRD_PARTY_NOTICES.
- GitHub Actions workflows.
- Docker Compose development environment.

The following command must build the project successfully:

`./gradlew clean build`

Do not require server owners to manually modify Java source code to configure the plugin.

## 33. Development execution strategy

Build the project in clearly defined phases:

**Phase 1 — Foundation:** Project architecture, configuration, command framework, database, migrations, player profiles, logging, and public API.

**Phase 2 — Permissions:** Permission resolution, ranks, inheritance, grants, contexts, expiration, permission commands, and integration with Paper.

**Phase 3 — Punishments:** Bans, mutes, warnings, history, evidence, moderation menus, and hierarchy enforcement.

**Phase 4 — Essentials:** Core commands, homes, warps, kits, teleportation, messaging, economy, and player utilities.

**Phase 5 — Staff:** Staff mode, vanish, freeze, staff chat, reports, notes, inspections, and activity tracking.

**Phase 6 — Network:** Velocity integration, Redis, synchronization, global profiles, and server management.

**Phase 7 — Visual systems:** Chat formatting, tags, nametags, scoreboard, tablist, cosmetics, and disguises.

**Phase 8 — Advanced systems:** Web editor, administration dashboard, Discord integrations, security, and migration tools.

**Phase 9 — Production readiness:** Testing, bug fixing, optimization, security review, documentation, and final packaging.

After each phase:

- Compile the project.
- Execute available automated tests.
- Fix discovered errors.
- Update documentation.
- Update a persistent `PROGRESS.md` file.
- Record remaining tasks and known limitations.
- Verify that previously implemented features still work.

## 34. Strict implementation rules

- Do not provide pseudocode instead of working code.
- Do not leave empty method bodies.
- Do not leave unfinished TODO implementations.
- Do not create fake implementations.
- Do not invent Minecraft API methods.
- Do not suppress errors merely to make compilation succeed.
- Do not hardcode configurable messages.
- Do not place all logic inside the main plugin class.
- Do not create unnecessary dependencies.
- Do not require LuckPerms, EssentialsX, or Phoenix.
- Do not copy proprietary code.
- Do not add hidden functionality.
- Do not silently skip requested features.
- Do not claim unsupported compatibility.
- Do not claim production readiness without testing.

If a feature is technically impossible with the supported API, document the limitation, explain the reason, and implement the closest safe and maintainable alternative.

## 35. Final instruction

You are responsible for implementing this project, not merely describing its architecture.

Begin by inspecting the existing repository and verifying official Paper 26.4.1 APIs and dependencies.

Create the project structure, technical architecture, implementation roadmap, and feature tracking document. Then immediately begin implementing Phase 1.

Continue implementing the phases in order, using actual files and working Java code.

Make reasonable engineering decisions independently when details are not specified.

The final result must be a polished, maintainable, secure, highly configurable, and extensible Minecraft network core that can serve as the central administration plugin for professional Minecraft servers.

## Continuous Development and Usage Efficiency

Implement all phases sequentially without stopping unnecessarily after each phase.

- Automatically proceed to the next phase once the current phase is implemented and validated.
- Do not ask for confirmation between phases unless a critical decision requires user input.
- Maintain a persistent PROGRESS.md containing completed features, current tasks, remaining tasks, known issues, and test results.
- Update PROGRESS.md after every significant implementation milestone, not only at the end of each phase.
- Keep the project in a compilable state whenever possible.
- Create Git checkpoints after successfully validated milestones.
- Minimize unnecessary token consumption, redundant analysis, repository scans, and excessive explanations.
- Do not sacrifice code quality, security, or correctness to reduce usage.
- If execution is interrupted by context limitations, usage limits, or other constraints, ensure development can resume from the latest saved checkpoint.
- Do not stop merely because one phase is completed.
- Continue until the entire specification is implemented and validated or an actual execution limitation is reached.

Never mark incomplete or untested functionality as completed.
