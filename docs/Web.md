# Optional private panel

Build with Node.js 26, npm and Java 25. Unpack the distribution under rive-web/build/distributions and use bin/rive-web or bin/rive-web.bat. This is a separate Spring Boot process. Keep it loopback-bound or inside a private network. Use the same remote SQL database as Paper, configured via RIVE_JDBC_URL, RIVE_DB_USER and RIVE_DB_PASSWORD. Configure RIVE_KEYSTORE with the absolute path to a PKCS12 TLS key store matching the hostname and RIVE_KEYSTORE_PASSWORD through a service secret manager. TLS is mandatory, including on loopback. Keep the backend HTTPS connection when using a reverse proxy. Block request header logging and third-party analytics. Port defaults to 8443.

Set enabled and the HTTPS origin without a trailing slash in web.yml. Start Paper with permissions enabled. Grant rivecore.admin.editor only to trusted auditors. /rivecore editor sends the requesting player a clickable private link. Never share it. The URL fragment is removed on load. Only the public sign-in shell and static application assets load before authentication. Each 60-second code is single-use and replaced with an in-memory bearer token for ten minutes. Reopening invalidates the previous session. Revoking the editor grant disables subsequent requests. DB stores token hashes. All authorized viewers can read the listed administrative records across the network. Only trusted policy roots may commit edits, using a direct permanent unscoped root assignment. Editing these grants is console-only.

Select a player or rank in the table to open its policy. Review direct rules, use comma-separated context pairs, and queue edits before applying. Conflicting database revisions reject the entire change. Editor sessions never accept raw SQL or console commands. Paper polls the policy revision every five seconds with web or network mode enabled. Other dashboard pages are read-only. The settings page shows session details. Close the session using Sign out. This build has no lost-session recovery except issuing a new link.

## Discord

Set RIVE_DISCORD_WEBHOOK via the environment and enable discord.yml only if authorized to disclose server ID, action name and correlation ID. Select event names in that file. No personal message bodies or moderation reasons are transmitted. Webhooks are optional and best-effort. No bot commands are accepted.

## Upstream documentation

[Spring Boot requirements](https://docs.spring.io/spring-boot/system-requirements.html), [React and TypeScript](https://react.dev/learn/typescript), [OWASP guidance on authorization](https://cheatsheetseries.owasp.org/cheatsheets/Authorization_Cheat_Sheet.html) and [session management](https://cheatsheetseries.owasp.org/cheatsheets/Session_Management_Cheat_Sheet.html), [Discord webhook reference](https://docs.discord.com/developers/resources/webhook).
