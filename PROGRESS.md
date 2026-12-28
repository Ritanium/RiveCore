# RiveCore development record

The full acceptance checklist is [SPEC.md](SPEC.md). Each section remains open unless a line below records an implementation and its verification. Builds do not establish gameplay compatibility or production readiness.

| Phase | Scope | Status |
|---|---|---|
| 1 | Architecture, SQL, identity, commands, config, logging, services | Baseline validated, gaps below |
| 2 | Permissions, ranks, grants | Core implemented, partial |
| 3 | Moderation | Core implemented, partial |
| 4 | Utilities, teleport, economy | Core implemented, partial |
| 5 | Staff, reports, safety | Partial |
| 6 | Network, proxy, Redis | Partial |
| 7 | Chat, displays, cosmetics, disguise | Partial |
| 8 | Web, integrations, security, import | In progress |
| 9 | Release gates, benchmarks, packaging | Planned |

## Milestones

- Empty Git repository inspected. Paper API POM, sources, Maven metadata and server build 93 verified on PaperMC infrastructure. Beta build. Gradle/JDK toolchain setup under way. No tests yet.

### Phase 1 baseline

- Java 25 and Gradle wrapper 9.9.4 verified by checksum. clean build succeeded. 3 JUnit tests executed successfully, then reused by the wrapper. Checked the shaded JDBC provider list for all four drivers.
- Started Paper 26.4.1-93 on loopback. Hikari opened SQLite, schema 1 loaded, a protocol 779 test player joined, /rivecore version and help ran, console status, profile lookup, language reload and audit worked. The first test client needed whitelisting and a corrected teleport acknowledgement. A later connection stayed online. The test world and binaries are excluded from Git.
- Open work includes remote database validation, configuration migration, full lifecycle and API coverage, and session recovery. See docs/Operations.md. Continue with permission resolution and SQL grants.

### Phase 2

- Compiled Paper and ran Gradle tests, 7 successful including policy ordering, context, wildcard denial, cycle rollback, temporal boundaries, invalid input, grant application, revocation and delegation denial. Phase 1 client received an explicit denial and shutdown completed normally.
- Added SQL v2, rank and permission commands, grant scheduling, attachment refresh, rank editor and grant menus. See docs/Permissions.md. Inventory and attachment gameplay checks outstanding.
- Remaining includes promotion tracks, custom rank metadata, rich editor, tree pagination, migrations, distributed refresh, full escalation testing and benchmark coverage. Proceed to moderation.

### Phase 3

- Compiled Paper and ran the eight-test suite successfully. SQL v3 includes sanctions, HTTPS evidence links and optional keyed address association. Tests exercise active and expired bans, server scope, revocation, history and higher-rank immunity.
- Added command and menu entry points, offline targets, silent flags, template reasons, chat, initial login and join checks. Live sanctions validation pending. Remaining work includes appeals, editing, escalation rules, richer evidence menus and external notifications. See docs/Operations.md.

### Phase 4

- build succeeded. Eleven JUnit cases including 100 concurrent transfers retried once each, amount rejection and atomic rollback after a credit overflow. SQLite serializes writers. Remote database stress and production load are unverified.
- Actual Paper build 93 upgraded schema 1 to 3, recognized a timed VIP grant, allowed status then denied the same player after expiration without reconnecting. Test client login was refused while banned. Console removed the sanction and Hikari shut down.
- Added SQL v4, economy API and commands, per-server travel, utilities, kits, mail and messaging. See docs/Operations.md. Remaining includes runtime coverage for these commands, universal cooldowns and costs, richer completion and documentation, kit compensation, Vault and robust distributed concurrency.

### Phase 5

- Paper compiled and all 12 tests passed or remained up to date. Ticket tests cover duplicates, competing claims and resolution. Duty tools use an isolated menu without a gear swap. Added staff stats, chat, vanish, freeze, notes and report commands.
- Open gaps include duty return after abnormal exit, session expiry after crashes, silent logins across servers, freeze enforcement across reconnects, full GUI/security testing and network staff presence. No live inventory safety claim.

### Phase 6

- Gradle check including 13 JUnit tests passed or remained up to date. Verified Velocity 4.4.1 compile, generated descriptor and companion packaging. Authenticated envelope tests reject modified, replayed, malformed and stale messages. Network startup flags, SQL presence, allow list and optional Redis invalidations implemented.
- No live proxy transfer, Redis outage or multi-server SQL test yet. Remaining includes durable invalidation after pub/sub loss, global direct messages, server groups, more efficient presence deltas and authorized remote operations. No remote console execution surface.

### Phase 7

- build succeeded, 13 tests passed or were up to date. Velocity 4.4.1 build 1, verified against the official SHA-256, loaded the plugin and signed transfer channel on loopback and shut down normally. This is startup coverage only.
- Added opt-in displays, tags, cosmetic particles, nickname history, chat filters, local audience snapshots, global relay, public-message retention and PlaceholderAPI hook. Remaining includes live UI checks, reserved-name race handling across servers, full visual disguises, animations beyond scoreboard lines, skin integration and privacy review. See docs/Operations.md.

### Phase 8a

- All 16 JUnit cases passed or were up to date. Packaged Spring Boot 4.2.1 and React frontend and exercised the installed distribution with a disposable PKCS12 certificate. HTTPS returned 401 without auth, 200 on code exchange, 403 on reuse, 200 on authorized summary, audit and policy requests, and 401 after logout. Initial test trust-store setup required supplying the temporary password to the client.
- Live Paper upgraded SQLite through version 8, with network and display enabled. Test client joined, received balance 123.45, saved and visited a home, submitted and read a ticket, toggled duty and vanish, and invoked player tools and settings. No plugin exceptions were observed. Client did not visually inspect inventory or display rendering.
- Panel overview, read-only tables, write-enabled policy editor and optional Discord webhook implemented. See docs/Web.md. Remaining includes web management actions outside policy, bot integration, real webhook tests, advanced authentication controls, import tooling and production validation.
