# RiveCore

Development build for Paper 26.4.1 build 93 (beta). Check [PROGRESS.md](PROGRESS.md) before evaluating it. The [requested specification](SPEC.md) lists requirements, not release claims.

## Install a development build

Follow the [setup guide](SETUP.md). For standalone Paper, only `paper/RiveCore.jar` from the installation bundle goes in `plugins/`. A successful [GitHub Actions run](https://github.com/Ritanium/RiveCore/actions/workflows/verify.yml) includes the same folder layout in the `RiveCore-development` artifact.

## Build and run

Use a Java 25 JDK and Node.js with npm for the web frontend. The tested versions are Node.js 26.15.1 and npm 11.21.3. Run `./gradlew clean build` or `.\gradlew.bat clean build` in PowerShell. The full build writes `build/distributions/RiveCore-0.1.0-dev.zip` and the unpacked installation under `build/installation/`. Copy only `rive-paper/build/libs/RiveCore.jar` into the Paper plugins directory. Start on a private staging server with a backup. Check for the ready line before allowing logins. Use the console for initial administration. Never deploy an unauthenticated backend on a reachable interface.

See [installation and service tests](docs/Operations.md), [commands and permissions](docs/Permissions.md), [inventory menus](docs/Menus.md), [developer API](docs/DeveloperAPI.md), [placeholders](docs/PlaceholderAPI.md), [security](docs/Security.md), [data migration](docs/Migration.md), [the web panel](docs/Web.md), [Discord](docs/Discord.md) and [performance measurements](docs/Performance.md).

The server companion is `rive-velocity/build/libs/RiveCore-Velocity.jar`. The standalone web distribution is `rive-web/build/distributions/rive-web-0.1.0-dev.zip`. Use `java tests/CheckPackages.java` after a successful clean build to check contents. Keep integration fixtures out of deployment directories.

Read the [changelog](CHANGELOG.md), [license status](LICENSE), [third-party notices](THIRD_PARTY_NOTICES) and [release checklist](docs/Release.md) before sharing any artifacts.

See [architecture and upstream references](docs/Architecture.md). Configuration is generated under plugins/RiveCore. Restart after structural changes. `rivecore reload` rereads language strings. Administrative operations should use UUIDs for offline users.
