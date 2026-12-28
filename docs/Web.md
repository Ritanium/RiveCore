# Optional private panel

Build with Node.js 26, npm and Java 25. Unpack the distribution under rive-web/build/distributions and use bin/rive-web or bin/rive-web.bat. This is a separate Spring Boot process. Keep it loopback-bound or inside a private network. Use the same remote SQL database as Paper, configured via RIVE_JDBC_URL, RIVE_DB_USER and RIVE_DB_PASSWORD. Configure RIVE_KEYSTORE with the absolute path to a PKCS12 TLS key store matching the hostname and RIVE_KEYSTORE_PASSWORD through a service secret manager. TLS is mandatory, including on loopback. Keep the backend HTTPS connection when using a reverse proxy. Block request header logging and third-party analytics. Port defaults to 8443.

Set enabled and the HTTPS origin without a trailing slash in web.yml. Start Paper with permissions enabled. Grant rivecore.admin.editor only to trusted auditors. /rivecore editor sends the requesting player a clickable private link. Never share it. The URL fragment is removed on load. Only the public sign-in shell and static application assets load before authentication. Each 60-second code is single-use and replaced with an in-memory bearer token for ten minutes. Reopening invalidates the previous session. Revoking the editor grant disables subsequent requests. DB stores token hashes. All authorized viewers can read the listed administrative records across the network. Only trusted policy roots may commit edits, using a direct permanent unscoped root assignment. Editing these grants is console-only.

Select a player or rank in the table to open its policy. Review direct rules, use comma-separated context pairs, and queue edits before applying. Conflicting database revisions reject the entire change. Editor sessions never accept raw SQL or console commands. Use the management forms to review and confirm rank changes, local grants and revocations, local bans, mutes, restrictions, warnings and removals, and report claims or resolutions. Rank and report changes apply across servers. Unban and unmute cover all active matching cases on the issuing server, including IP bans or shadow mutes respectively. Each action requires the policy root, editor access and the corresponding in-game node. Grants additionally need assignment rights. Hierarchy, immunity and protected accounts are checked as in game. Only the server stored in the session can determine local scope. Reports include user-supplied text. Only trusted auditors should have access.

When web or network mode is enabled Paper polls the SQL change index every five seconds. It refreshes affected accounts and sanctions, reloading the full graph on rank changes. More than 256 pending subjects trigger a full refresh. A failed poll disconnects current players. Login also checks storage. All backends must use the same protected UUID configuration and database. Close old sessions and restart privately when changing protected IDs. Other dashboard pages are read-only. The settings page shows session details. Close the session using Sign out. This build has no lost-session recovery except issuing a new link.

## Local test

Run `./gradlew :rive-web:installDist`, then `node tests/web-test.mjs` with JDK 25 on PATH. This creates a temporary test key store and SQLite database under .work, checks login, session replay, reads, authorization, a moderation action and logout on loopback port 18443, then removes the fixtures. For a live check use a new isolated database shared by a private Paper server and the panel. Enable web.yml before starting Paper and verify a local ban disconnects the corresponding online test account.

## Discord

See [Discord](Discord.md) for the optional event relay and privacy controls.

## Upstream documentation

[Spring Boot requirements](https://docs.spring.io/spring-boot/system-requirements.html), [React and TypeScript](https://react.dev/learn/typescript), [OWASP guidance on authorization](https://cheatsheetseries.owasp.org/cheatsheets/Authorization_Cheat_Sheet.html) and [session management](https://cheatsheetseries.owasp.org/cheatsheets/Session_Management_Cheat_Sheet.html), [Discord webhook reference](https://docs.discord.com/developers/resources/webhook).
