# RiveCore handoff · 2026-12-29

**Verified through Phase 3 follow-up · case management. Development build only.** Start with `git status --short` and `git log -1 --stat`. Follow [AGENTS.md](AGENTS.md) and push and verify each commit on GitHub. [SPEC.md](SPEC.md) is the original acceptance checklist. Treat unlisted requirements as open. Continue from the working implementation and checkpoint each verified milestone.

## Exact next task

**Phase 3 follow-up — appeals.** Implement case-owner submissions, status and a guarded review queue with transactional decisions. Follow with configurable template escalation, then Phase 4 gaps.

## Build and verification

From the repository root in PowerShell with Node 26.15.1 and npm 11.21.3 available, use the ignored local Temurin JDK 25. The machine defaults to Java 8. On another machine set JAVA_HOME to a JDK 25 installation. Gradle wrapper 9.9.4 is committed.

```powershell
$env:JAVA_HOME = (Resolve-Path '.work\jdk-25.0.5.1+2').Path
$env:Path = "$env:JAVA_HOME\bin;$env:Path"
.\gradlew.bat clean build --no-build-cache
```

- Phase 9k clean build with :rive-web:installDist and --no-build-cache succeeded in 1 min 39 s. All 60 default tests passed, with zero failures, errors or skips. Counts were common 10, Paper 12, storage 35 and web 3. SQLite native-access and Gradle 10 deprecation warnings remain.
- Verified archive contents in `rive-paper/build/libs/RiveCore.jar`, `rive-velocity/build/libs/RiveCore-Velocity.jar` and `rive-web/build/distributions/rive-web-0.1.0-dev.zip`. Use the packaged artifacts. Build products, local toolchains, test worlds and credentials are ignored.
- Separately ran `:rive-storage:providerTest` successfully against fresh PostgreSQL 18.7, MariaDB 11.8.6 and MySQL 8.4.13.1 on loopback. Schema 15, rollback, profiles, cross-pool grants and 40 payment IDs submitted twice all passed. Verified 40 transfers. `:rive-paper:redisTest` passed on the Windows Redis 8.4.7 port, including signed delivery, duplicate suppression and recovery after disconnecting the subscriber. All temporary servers stopped.
- [CI](.github/workflows/verify.yml) and [Compose](compose.yaml) YAML parsed locally. Docker is absent and GitHub Actions was not run. Follow [operator instructions](docs/Operations.md) to repeat the explicit service tests. Compose uses MariaDB 11.4.14 and Redis 7.4.12, which still need verification.
- Earlier private Paper 26.4.1-93 runs verified startup, commands, joins, expiry, grants, sanctions, homes, tickets, duty, vanish, LuckPerms import, a native kit round trip and cooldown, one-use login recovery, a panel ban applied within five seconds without Redis, CIDR rejection and shutdown. Velocity 4.4.1 build 1 loaded and stopped separately. Packaged HTTPS smoke passed with `node tests/web-test.mjs` after `:rive-web:installDist`. The HTTPS check ran again after the 9k clean build. No public deployments or live Discord calls were made.

## Development checkpoints

- **3 follow-up · case management** [Moderation](docs/Moderation.md) adds single-case edits and revocations, scoped statistics and evidence menus. Stale confirmations fail. Audit new evidence IDs without copying URLs. Passed all 77 tests and Paper 93 command checks for an edit, revoke, rejected reactivation and statistics. A client received history, case and evidence inventories using older YAML files. Full click sequences still need live testing. Refreshed the 180-command sample.
- **9k + rank metadata** Schema 15 adds rank flags, display name and custom metadata, privileged service reads and web and command editing. Native export/import retains metadata. 73 tests and all three SQL providers passed. Paper 93 with PlaceholderAPI 2.12.3 showed the visible VIP name and weight below a hidden moderator. An independent plugin observed actual permission transitions 00, 10, 11, 10, 00 on one client. See [fixture instructions](docs/DeveloperAPI.md).
- **9k + rank tracks** [Promotion and demotion](docs/Permissions.md) move one step in a serialized transaction. Validate track, scope, both delegated ranks and immunity. Preserve expiry and reject conflicts. 72 tests passed including rollback. On Paper 93 a connected player alternated denied/allowed as expected across default, vip, mvp, vip and default. Verified read.grants metadata. Regenerated 177-command default sample.
- **9k + command audit** [Command audit](docs/Security.md) now gates sensitive reads on committed metadata, distinguishes requested actions from committed changes and records handler denials without arguments. 67 tests passed, including refused audit inserts, private result suppression and rollback. Brigadier-hidden attempts, non-command lookups and final game-world outcomes are separate limits.
- **9k + lifecycle events** Schema 14 indexes expiry time and ID. Added [local lifecycle notifications](docs/DeveloperAPI.md). 66 tests passed with tied expiry pages, revocation, observation and rollback checks. All three SQL providers passed schema 14. Paper 93 with the independent fixture observed a loaded profile, server discovery, grant and mute expiry and actual vanish/unvanish. Delivery is best effort and scoped to active subscribers.
- **9k + configuration** Migrates config.yml v1 to v2 with original backup, value checks, atomic replacement and optional reference generation. Language reloads read on a worker and swap only after authorization. All 64 tests passed. Paper 93 migrated the old file with an identical backup, displayed a custom prefix, rejected a malformed translation while retaining that prefix, then reloaded the original.
- **9k** Added [release instructions](docs/Release.md), troubleshooting, license status, changelog, SHA-256 input inventories, notices and a CI archive check. Removed the older transitive Gson from Jedis. Verified Redis reconnect and private Paper 93 login, permissions, uptime and profile. Clean build, all 60 tests, java tests/CheckPackages.java and packaged HTTPS smoke passed. No publishing or licensing decision was made.
- **9j** 60 default tests passed including a populated SQLite offline restore with integrity, foreign keys, service reads and isolated writes. On private loopback, MariaDB and MySQL logical dumps and a stopped PostgreSQL 18.7 cluster copy preserved schema 13, 40 transfers, 84 audit rows, Unicode grant data and balances. Confirmed writes stayed in the restored databases. The PostgreSQL package lacked pg_dump and pg_restore. Production backups and point-in-time recovery remain untested.
- **9i** Added [private viewer-aware placeholders](docs/PlaceholderAPI.md), staff count and batched metric reads. 59 tests passed. On Paper 93 the PlaceholderAPI 2.12.3 compile JAR lacked bStats. Verified the published release digest and passed the public, self and unauthorized checks using two players. All three SQL provider suites passed schema 13, duty, audit and metrics assertions.
- **9h** Added rank, grant, audit, chat and tag reads and ISO time filters for /audit. Notifications run after connection release on the SQL worker. All 57 default tests passed. The [independent fixture](docs/DeveloperAPI.md) discovered 13 services on Paper 93 and checked grant notifications plus profile, rank, grant and audit reads. Console audit filters included and excluded the test grant at the expected boundaries.
- **9g** Paper writes REFERENCE.md with enabled commands, overrides, aliases and additional permission checks. 53 default tests passed. All 175 default labels matched /rivecore help on Paper 93. Saved the [generated sample](docs/Reference.md) with 210 indexed permission names and templates.
- **9f** Canonicalized protected IDs, rejected malformed permission overrides, restricted operator fallback, invalidated old editor sessions on backend restart and enforced protected/root and hierarchy checks on targeted changes. 51 tests passed. Private Paper 93 denied four player actions despite wildcard and explicit root. Confirmed protected coordinates, balance and direct policy remained unchanged. External permissions and multi-plugin interactions still require staging.
- **9e** [Measured policy evaluation](docs/Performance.md) and indexed snapshot rules. Same synthetic checksums, median 7,185 to 312 ns per lookup. 47 tests passed including 1,760 differential decisions. Paper build 93 confirmed wildcard grant, exact context deny/allow, removal and timed expiry on one connected client. No load or tick latency claim.
- **9d** Schema 13 preserves pending staff returns by session and backend. 45 default tests passed including crash-state and stale-callback fixtures. Paper 26.4.1-93 kept the two stone and restored the original position after logout, permission removal, restart and reconnect, and separately after death/respawn and mid-duty permission revocation. The restored player could not reopen staff mode without authority. The three-provider task passed the new duty assertions in 9i.
- **9c** Schema 12 adds scoped kit reservations with preflight and final main-thread checks, cancellation and token-specific settlement. Fixed English fallback for older language files. All 42 tests and Paper packaging passed. All three SQL providers passed cross-pool claims, retry and stale release tests. Paper build 93 refused a full inventory, displayed the new message on an old configuration, delivered exactly two stone on retry and blocked a second claim.

## Completed and partial work

| Phase | Implemented and saved | Remaining or unverified |
|---|---|---|
| 1 | Six modules, Brigadier, SQL migrations, UUID sessions, service registration and audit | Additional file migrations as schemas evolve, final game-action outcomes and coverage review |
| 2 | Weighted graph, contexts, wildcards, grants, promotion tracks, attachments, menus and inherited authority checks | Broader third-party wildcard and plugin interoperability tests |
| 3 | Login and chat sanctions, case review, editing, revocation, statistics, evidence menus and keyed IP association | Appeals, escalation and additional live interaction tests |
| 4 | Utilities, travel, kits, messaging and integer economy | Vault, costs, cooldowns and gameplay tests |
| 5 | Staff tools, visibility, duty, notes and ticket claims | Live transfers, third-party inventory and teleport hooks, privacy tests |
| 6 | Signed proxy transfers, SQL presence and cache refresh, optional Redis | Live proxy transfers, prolonged outages, remote TLS and server groups |
| 7 | Adventure chat, tags, displays, nicknames and optional placeholders | Skins, full cosmetics and visual privacy checks |
| 8 | [HTTPS panel](docs/Web.md), policy editor, management forms, [Discord](docs/Discord.md), [TOTP and CIDR](docs/Security.md), [reviewed migrations](docs/Migration.md) | Browser review, real Discord and authenticator testing, forwarding and additional source formats |
| 9 | Clean packages, provider and Redis tests, CI workflow and isolated Compose definitions | Run CI and Compose, profile server workloads, review security, obtain owner licensing decision and pass remaining release gates |

## Architecture and known limitations

- [Architecture](docs/Architecture.md) separates API contracts, pure policy and SQL services. Paper owns game state. Bounded workers run SQL. The shared write guard serializes mutations and limits throughput. Migration previews roll back DML only. Native kit files require trusted, same-version sources. Third-party punishment data needs normalization.
- [Console bootstrap](docs/Permissions.md) controls root authority. Web writes recheck privileges in SQL. Discord staff requests require in-game confirmation. Role reconciliation is on demand and unlinking does not remove existing roles. Paper webhooks do not reflect independent web commits.
- With web or network enabled, SQL change tracking backs up best-effort Redis every five seconds. Updates can lag. A failed poll disconnects players. Unknown third-party permission checks can differ from Paper attachment results.
- Interrupted kit settlement or a failed inventory rollback may retain a conservative cooldown. See [operations](docs/Operations.md). Duty tools use an isolated menu. A blocked origin requires repair and /staffreturn. Crash intervals without a recorded end credit zero time. Vanish is connection-local. Nicknames are visual. Perform remaining validation in private staging before any release.
