# Changelog

## 0.1.0-dev · Unreleased

This is a private development build. Check [PROGRESS.md](PROGRESS.md) for verified coverage and outstanding release work.

- Added RiveMC message styling, descriptive command feedback, ranked player names, staff item lore, paged command help and argument-specific completion. Existing English overrides are preserved. Use `/rank help` and `/permission help` to browse actions.
- Added clickable teleport decisions and a 30-second confirmation before clearing mail. Each click applies only to its own prompt.
- Added the six-module Java 25 project, Paper plugin, optional Velocity companion, public services and standalone HTTPS panel.
- Added contextual permission evaluation, inheritance, grants, scoped moderation and durable audit entries. Administrative actions require explicit permissions. Sensitive writes also check rank, immunity and protected accounts.
- Added profile sessions, travel, kits, economy transactions, messages, staff duty, reports, chat formatting, tags, optional placeholders and network presence.
- Added authenticated network messages, optional Redis delivery, SQL change polling, staff login factors, reviewed imports and optional Discord workflows.
- Direct changes to policy root, editor access or matching user wildcards now retire pending editor links and active sessions for the affected account. Issue a fresh link after changing these rules.
- Bound evidence confirmations to the reviewed case and link list. Staff prompts recheck authorization before showing a confirmation.
- Restored automated GitHub Actions checks for pushes and pull requests. Successful runs include the development packages.
- A full build now produces one installation ZIP with the Paper plugin, Velocity companion, web distribution, [setup guide](SETUP.md) and checksums. The GitHub artifact contains the same files.
- Added permission batch counts and pending and discarded result counts to `/rivecore diagnostics`.
- Rank changes and SQL permission updates now reload affected online accounts in groups of up to 128. A newer request or disconnect invalidates only that account's pending result.
- Permission refreshes skip the registry scan when wildcards are inactive and allocate less memory while resolving registered permissions.
- Private PlaceholderAPI values now respect custom command permissions and block cross-account lookups and counters tied to disabled commands.
- `/socialspy` checks its configured permission and the visibility of both participants before forwarding each private message or reply.
- `/staffinfo` and `/staffstats` accept exactly one player. `/notes` and `/staffnotes` accept an optional note after the player.
- Added searchable name and completed session histories to `/profile --menu`. Reviewing another account's history requires separate permissions and a committed audit record.
- Freezing a player now closes the active RiveCore menu and cancels pending private input. Unfreezing cannot resume the interrupted action.
- Bound inventory actions and prompts to their opening command. Grant and punishment menus save the reviewed reason literally. In-game grants use the local scope and rank creation now requires confirmation in the editor.
- Added `/server --menu` with live capacity checks, permission-aware status details and group routing.
- Added `/permission menu` for audited rule searches and effective checks with matching rules and sources.
- Added `/profile --menu [player]` with local session time, audited account lookup, refresh and player browsing.
- Fixed a Paper profile lookup on each menu head without texture data. Added a local menu latency and network I/O check.
- Added searchable player heads for staff inspection and ticket assignment. Selections recheck visibility, permissions and the original connection.
- Added searchable home, warp and kit directories, configurable navigation and protection against stale loading results.
- Added SQL queue diagnostics and fixed pending requests left unresolved during forced worker shutdown.
- Added integration fixtures, isolated Compose services, a CI workflow and generated command, permission and dependency inventories.
- Schema 12 introduced tokenized kit reservations. Schema 13 records incomplete staff returns. Schema 14 indexes grant and punishment expiry for local subscribers. Schema 15 adds rank metadata. Back up before startup, migrate one backend at a time and use matching builds across all writers. Downgrading requires restoring the earlier schema and application together.
- Blank command permission overrides and malformed protected-account lists now fail startup. Restarting a backend clears editor sessions issued there. Private placeholders require explicit viewer-aware configuration.
