# RiveCore handoff · 2026-12-28

**Paused by request in Phase 8, migration tooling. Development build only.** [SPEC.md](SPEC.md) is the original request and acceptance checklist. Unlisted work remains open. See [architecture](docs/Architecture.md), [operations](docs/Operations.md), [access rules](docs/Permissions.md) and [panel setup](docs/Web.md). Git history contains a checkpoint for each phase.

## Resume here

**Next task** — implement a fixture-tested, read-only LuckPerms JSON/JSON.GZ dry run in `rive-storage`. Start with a small export containing a group, user UUID, inheritance edge, temporary node and server context. Validate duplicates, unsupported contexts and cycles. Report counts and errors. Use `Database.preview` for transactional DML and assert unchanged SQL rows, lock revision and audit history. Do not enable a live import until tests pass and rollback is documented. No import parser or command is implemented yet.

The [upstream exporter](https://github.com/LuckPerms/LuckPerms/blob/master/common/src/main/java/me/lucko/luckperms/common/backup/Exporter.java) uses groups/users with node arrays, and the [node serializer](https://github.com/LuckPerms/LuckPerms/blob/master/common/src/main/java/me/lucko/luckperms/common/node/utils/NodeJsonSerializer.java) uses epoch seconds for expiry. RiveCore stores milliseconds. Paper's POM lists Gson 2.15.0. Add parser dependencies only when needed. Keep source data read-only. Then continue §27 and the remaining §33 phases in order, testing and checkpointing each milestone.

## Build and verification

From the repository root in Windows PowerShell with Node 26.15.1 and npm 11.21.3 available.

```powershell
$env:JAVA_HOME = (Resolve-Path '.work\jdk-25.0.5.1+2').Path
$env:Path = "$env:JAVA_HOME\bin;$env:Path"
.\gradlew.bat clean build --no-build-cache
```

The machine's default Java is 8. The ignored local JDK above is a verified Temurin 25 toolchain. On another machine use a JDK 25 installation. Gradle wrapper 9.9.4 is committed. Test worlds, disposable credentials, build products and logs are ignored. All local test servers have stopped.

- Final uncached clean build succeeded in 1m 1s. All 17 JUnit tests passed with zero skipped, failures or errors (common 4, storage 12, web 1). Coverage includes policy resolution, message replay, ledger retries and overflow, moderation, exclusive ticket claims, HTTPS and editor authorization, and the final preview rollback test on success and failure. Warnings remain for SQLite native access and Gradle 10 deprecations.

- Outputs are `rive-paper/build/libs/RiveCore.jar`, `rive-velocity/build/libs/RiveCore-Velocity.jar` and `rive-web/build/distributions/rive-web-0.1.0-dev.zip`. Ignore thin JARs.
- Earlier loopback checks used official Paper 26.4.1 build 93 beta, SQLite upgrades through schema 8 and `tests/client.mjs` protocol 779. Verified startup, join, profile, permission expiry during a session, grants, denied commands, ban login refusal, revocation, balance, home, ticket, duty and vanish responses, shutdown. No visual inventory inspection. Velocity 4.4.1 build 1 loaded the companion and shut down. Packaged HTTPS app accepted one-time exchange and authorized reads, rejected reuse and unauthenticated reads, and invalidated logout. These were separate smoke runs before the preview-only change.

## Implemented scope and remaining gaps

| Phase | Implemented baseline | Partial or remaining |
|---|---|---|
| 1 | Six modules, wrapper, Paper Brigadier, SQL migrations, UUID sessions, service registration, audit | Config migrations, full API and event coverage, command-wide auditing |
| 2 | Weighted graph, contexts, wildcard rules, grants, attachments, rank and grant menus | Tracks, richer metadata, exhaustive delegation and attachment tests |
| 3 | Login and chat sanctions, history, evidence, keyed IP association | Appeals, editing, escalation, richer menus |
| 4 | Player and world tools, travel, kits, messaging, integer economy | Vault, universal costs and cooldowns, gameplay coverage |
| 5 | Staff tools, visibility, duty, notes, tickets and claims | Crash/transfer recovery, staff presence and inventory safety tests |
| 6 | Signed proxy transfer channel, SQL presence, optional Redis | Live transfers, Redis outage tests, durable synchronization, server groups |
| 7 | Adventure chat, tags, displays, nicknames and optional placeholders | Skin integration, complete cosmetics, privacy and visual verification |
| 8 | HTTPS panel, scoped policy editor, read-only admin tables, Discord webhook, transaction preview | Import/export, TOTP, Discord bot, advanced controls and management pages |
| 9 | Local builds and smoke tests | Remote SQL tests, benchmarking, security review, CI, Compose, generated references, license, notices, changelog and release gates |

## Architectural decisions and known risks

- `rive-api` holds contracts, `rive-common` pure policies, `rive-storage` transaction services. Paper owns main-thread state. SQL runs on bounded workers. A shared SQL write guard serializes writes for consistency and limits throughput. SQLite is the only tested provider. Preview rolls back DML only. Keep DDL, external calls and nested database submissions out of previews.
- The console bootstraps authority. Never delegate `rivecore.policy.root` to ordinary staff. Wildcards expand to registered Paper permissions and known commands. Unregistered third-party checks can differ. Redis is best effort and stale permissions or sanctions are possible after lost events.
- Duty tools use an isolated menu, leaving gear untouched. Abnormal exit can lose the return location. Kit cooldowns can be consumed before delivery. Vanish is connection-local and network presence can lag. Nicknames are visual only.
- The web editor rechecks privileges and uses a revision guard. Web and Velocity are optional. Use a private staging environment until the missing authorization, privacy, recovery, integration and performance checks are complete.
