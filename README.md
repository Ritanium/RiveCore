# RiveCore

Development build for Paper 26.4.1 build 93 (beta). Check [PROGRESS.md](PROGRESS.md) before evaluating it. The [requested specification](SPEC.md) lists requirements, not release claims.

## Build and run

Use a Java 25 JDK and Node.js with npm for the web frontend. The tested versions are Node.js 26.15.1 and npm 11.21.3. Run `./gradlew clean build` or `.\gradlew.bat clean build` in PowerShell. Copy only `rive-paper/build/libs/RiveCore.jar` into the Paper plugins directory. Start on a private staging server with a backup. Check for the ready line before allowing logins. Use the console for initial administration. Never deploy an unauthenticated backend on a reachable interface.

See [installation and service tests](docs/Operations.md), [commands and permissions](docs/Permissions.md), [developer API](docs/DeveloperAPI.md), [placeholders](docs/PlaceholderAPI.md), [security](docs/Security.md), [data migration](docs/Migration.md), [the web panel](docs/Web.md), [Discord](docs/Discord.md) and [performance measurements](docs/Performance.md).

See [architecture and upstream references](docs/Architecture.md). Configuration is generated under plugins/RiveCore. Restart after structural changes. `rivecore reload` rereads language strings. Administrative operations should use UUIDs for offline users.
