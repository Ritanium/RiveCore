# RiveCore handoff · 2026-12-28

**Phase 9 active. Development build only.** [SPEC.md](SPEC.md) is the original request and acceptance checklist. Unlisted work remains open. See [architecture](docs/Architecture.md), [operations](docs/Operations.md), [access rules](docs/Permissions.md) and [panel setup](docs/Web.md). Git history contains a checkpoint for each phase.

## Resume here

**Next task** — Exercise the SQL integration task on MariaDB and MySQL. Add Compose, CI and a live Redis test before addressing remaining release review and packaging.

## Build and verification

From the repository root in Windows PowerShell with Node 26.15.1 and npm 11.21.3 available.

```powershell
$env:JAVA_HOME = (Resolve-Path '.work\jdk-25.0.5.1+2').Path
$env:Path = "$env:JAVA_HOME\bin;$env:Path"
.\gradlew.bat clean build --no-build-cache
```

The machine's default Java is 8. The ignored local JDK above is a verified Temurin 25 toolchain. On another machine use a JDK 25 installation. Gradle wrapper 9.9.4 is committed. Test worlds, disposable credentials, build products and logs are ignored. All local test servers have stopped.

- Previous checkpoint 76af958 uncached clean build succeeded in 1m 1s. All 17 JUnit tests passed with zero skipped, failures or errors (common 4, storage 12, web 1). Coverage includes policy resolution, message replay, ledger retries and overflow, moderation, exclusive ticket claims, HTTPS and editor authorization, and the final preview rollback test on success and failure. Warnings remain for SQLite native access and Gradle 10 deprecations.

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
| 8 | HTTPS panel, scoped policy editor, rank, grant, report and sanction controls, Discord notifications and signed actions, reviewed import/export, staff TOTP and offline CIDR feeds | External Discord testing, proxy address verification, further source formats |
| 9 | Local builds and smoke tests | Remote SQL tests, benchmarking, security review, CI, Compose, generated references, license, notices, changelog and release gates |

## Architectural decisions and known risks

- `rive-api` holds contracts, `rive-common` pure policies, `rive-storage` transaction services. Paper owns main-thread state. SQL runs on bounded workers. A shared SQL write guard serializes writes for consistency and limits throughput. SQLite and loopback PostgreSQL 18.7 have test coverage. Preview rolls back DML only. Keep DDL, external calls and nested database submissions out of previews.
- The console bootstraps authority. Never delegate `rivecore.policy.root` to ordinary staff. Wildcards expand to registered Paper permissions and known commands. Unregistered third-party checks can differ. Redis is best effort. A SQL change index backs up permission and sanction invalidation every five seconds with web or network enabled. Updates can lag.
- Duty tools use an isolated menu, leaving gear untouched. Abnormal exit can lose the return location. Kit cooldowns can be consumed before delivery. Vanish is connection-local and network presence can lag. Nicknames are visual only.
- The web editor rechecks privileges and uses a revision guard. Web and Velocity are optional. Use a private staging environment until the missing authorization, privacy, recovery, integration and performance checks are complete.

## Resumed development

- Phase 8b, LuckPerms preview. Resumed from 76af958 using SPEC.md. No project AGENTS.md or SPECIFICATION.md is present. Four focused JUnit tests passed. Strict JSON and gzip fixtures exercise expiry conversion, scoped rules, grants, affixes, duplicates, cyclic inheritance and malformed files. Compared ten SQL tables including audit, lock and policy revision plus source bytes before and after. No live writes or command entry point in this checkpoint.
- Phase 8c. Added digest-confirmed console import and audit with an expiring one-use review, pre-commit revalidation and policy invalidation. Gradle test and Paper packaging succeeded, 23 tests in current reports. A disposable Paper 26.4.1-93 server previewed and committed the fixture, showed the import audit, rejected the duplicate and returned DENY at spawn and ALLOW elsewhere on hub. No user database was modified.
- Phase 8d. Added individual EssentialsX user and warp YAML imports with exact balances, matching ledger entries, UUID world locations, input limits and collision checks. Eight migration tests passed and Paper classes compiled. Synthetic YAML fixture coverage only.
- Phase 8e. Added audited, bounded native RiveCore JSON export and transactional import from reviewed projections. Ten migration tests passed and Paper compiled. Tests include round-trip scope, balance, mute, evidence, location, kit framing, excluded private fields, duplicate files and unknown tables. SQL or third-party punishment sources must first be normalized to this documented format. Native kits require trusted input and same-version Paper validation.
- Phase 8f. Added [pre-world staff verification](docs/Security.md) for configured UUIDs, schema 9, expiry, lockout, replay protection, hashed recovery codes, bundled language fallback and loopback test client support. Gradle test and Paper packaging succeeded, 29 tests with no failures or skips. Paper 26.4.1-93 admitted a disposable recovery code and rejected replay before join. A native kit created on Paper was exported, previewed and imported into a fresh SQLite database. A second player claimed the kit and hit its cooldown on retry. Both servers stopped cleanly. Visual inventory content, live authenticator app and proxy transfers remain untested.
- Phase 8g. Added server-scoped web management and audit, inherited delegation ceilings, schema 10 change tracking, Paper refresh and React forms. Storage, web and common suites passed (31 tests). Packaged HTTPS app on loopback denied a viewer change, rejected an unknown action, accepted an authorized ban and invalidated logout. Paper 26.4.1-93 on the same temporary SQLite file disconnected the online target within five seconds without Redis. Browser interactions and remote providers remain unverified.
- Phase 8h. Added [Discord](docs/Discord.md) bot and webhook event destinations, staff presence, lifecycle, error and security notifications. Two offline route tests and Paper packaging passed. Delivery is best effort. No live Discord credentials were used. Panel commits are outside the local Paper relay.
- Phase 8i. Added signed interactions, hashed pairing, one-to-one links, optional role reconciliation, status, UUID lookup, staff chat and confirmed staff actions (schema 11). All 35 tests passed and Paper and web distribution tasks succeeded. Repeated the packaged HTTPS smoke with Discord disabled. Only ran registration preview. Role synchronization is on demand, and real Discord requests, membership changes and in-game confirmation UI are unverified.
- Phase 8j. Added optional offline VPN network list and allowlisted staff networks. All 37 tests passed. Paper 26.4.1-93 reached ready and refused the test client before join when loopback was in the temporary deny feed. Removed the feed, restored the local config and stopped Paper. Real provider coverage and authenticated forwarding remain unverified.
- Phase 9a. Added an isolated :rive-storage:providerTest. A fresh PostgreSQL 18.7 instance on loopback passed schema 11 migration, independent pools, profile sessions, rollback, grant visibility, 40 concurrent payment pairs with an identical retry on the second pool and an insufficient-funds check. The temporary database stopped. This was a local functional test, not a remote TLS or throughput test.
