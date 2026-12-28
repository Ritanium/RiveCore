# RiveCore development record

The full acceptance checklist is [SPEC.md](SPEC.md). Each section remains open unless a line below records an implementation and its verification. Builds do not establish gameplay compatibility or production readiness.

| Phase | Scope | Status |
|---|---|---|
| 1 | Architecture, SQL, identity, commands, config, logging, services | Baseline validated, gaps below |
| 2 | Permissions, ranks, grants | In progress |
| 3 | Moderation | Planned |
| 4 | Utilities, teleport, economy | Planned |
| 5 | Staff, reports, safety | Planned |
| 6 | Network, proxy, Redis | Planned |
| 7 | Chat, displays, cosmetics, disguise | Planned |
| 8 | Web, integrations, security, import | Planned |
| 9 | Release gates, benchmarks, packaging | Planned |

## Milestones

- Empty Git repository inspected. Paper API POM, sources, Maven metadata and server build 93 verified on PaperMC infrastructure. Beta build. Gradle/JDK toolchain setup under way. No tests yet.

### Phase 1 baseline

- Java 25 and Gradle wrapper 9.9.4 verified by checksum. clean build succeeded. 3 JUnit tests executed successfully, then reused by the wrapper. Checked the shaded JDBC provider list for all four drivers.
- Started Paper 26.4.1-93 on loopback. Hikari opened SQLite, schema 1 loaded, a protocol 779 test player joined, /rivecore version and help ran, console status, profile lookup, language reload and audit worked. The first test client needed whitelisting and a corrected teleport acknowledgement. A later connection stayed online. The test world and binaries are excluded from Git.
- Open work includes remote database validation, configuration migration, full lifecycle and API coverage, and session recovery. See docs/Operations.md. Continue with permission resolution and SQL grants.
