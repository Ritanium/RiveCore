# RiveCore setup

**Private development build · 0.1.0-dev · Java 25**

For one Paper server, install only **`paper/RiveCore.jar`**. The default setup uses a local SQLite database. Velocity, the web panel, Redis, Vault and PlaceholderAPI are optional. No build tools are needed to run the packaged files.

| File in the download | Install on | Destination |
|---|---|---|
| `paper/RiveCore.jar` | Each Paper server | `plugins/RiveCore.jar` |
| `velocity/RiveCore-Velocity.jar` | Optional Velocity proxy | The proxy's `plugins/` folder |
| `web/rive-web-0.1.0-dev.zip` | Optional HTTPS panel host | Extract into a separate application directory |
| `SHA256SUMS` | Administrator's machine | Compare with the three files before installing |

To verify an extracted file on Windows, open PowerShell in the extracted folder and run `Get-FileHash .\paper\RiveCore.jar -Algorithm SHA256`. Compare the result with the matching line in `SHA256SUMS`. On Linux, `sha256sum -c SHA256SUMS` checks all three files.

## 1. Start one Paper server

1. Use an isolated staging server. This build was tested with **Paper 26.4.1 build 93** and Java 25. Run `java -version` in the server's launch environment. Keep normal player authentication enabled on a standalone server.
2. Stop Paper and back up its world, plugins and database. For an existing RiveCore installation, stop every writer and take a matching backup before startup. Schema upgrades run automatically.
3. Extract the outer download. Copy `paper/RiveCore.jar` to the server's `plugins` folder. Replace any older RiveCore JAR, leaving a single copy. Keep the Velocity JAR, panel ZIP, test fixtures and thin JARs out of Paper. [Paper plugin installation](https://docs.papermc.io/paper/adding-plugins/)
4. Start Paper normally. Look for `RiveCore ready on local` in the console. The last word is the server ID. Stay in staging if startup fails.
5. Run these commands in the **server console**, without a leading slash.

```text
rivecore:rivecore version
rivecore:rivecore status
rivecore:rivecore diagnostics
```

Expect version `0.1.0-dev`, server `local` and schema `23` on a fresh default install. Join with a test account and try `/rivecore help`, `/profile --menu`, `/playtime` and `/ping`. Use the `/rivecore:` namespace if another plugin owns a short command, for example `/rivecore:ping`.

## 2. Configure and grant access

Paper generates `plugins/RiveCore/` on first startup. Stop the server before changing structural settings.

| File | What it controls |
|---|---|
| `config.yml` | Server ID, locale, aliases, disabled commands and permission overrides |
| `lang/en_US.yml` | Message prefix, colors, replies, hover text and button labels |
| `help.yml` | Command descriptions, help sections and page size |
| `staff-tools.yml` | Staff tool titles, subtitles, descriptions and left-click hints |
| `modules.yml` | Optional systems such as display and networking |
| `ranks.yml` | Initial ranks and permissions for a new database, plus promotion tracks |
| `REFERENCE.md` | Generated list of commands and permissions for this server |
| `core.db` | Default SQLite data. Back it up with the server stopped. |

Ranks have no automatic administrative powers. To let one trusted player check server health, replace `<uuid>` with the player's verified, hyphenated UUID. Run the first line in the console, test `/rivecore status` in game, then use the second line to remove the test grant.

```text
rivecore:permission user <uuid> set rivecore.admin.status true
rivecore:permission user <uuid> unset rivecore.admin.status
```

Use the [permission guide](https://github.com/Ritanium/RiveCore/blob/main/docs/Permissions.md) for staff roles. Keep root authority restricted. Restart after changing modules, security, storage, aliases or permissions in configuration. `rivecore reload messages` refreshes translations only.

### Messages and help

Keep your current language file on upgrade. Unchanged messages from the previous English defaults inherit the new wording in memory. Custom values stay in place. New keys fall back to the bundled English file. The prefix accepts legacy colors and MiniMessage and automatically adds one trailing space. Use `<value>` and `<detail>` for data. Text entered by players stays literal.

Try `/rank`, `/permission help 2` and `/rivecore help`. Click a row to fill the chat input. Click the left or right gold divider at the bottom to change pages. Existing menu commands also accept `help`, for example `/tag help`. Help and staff tool layout changes take effect on restart.

The displayed rank prefix comes from the rank in the database. To use the gold Owner example, run `rivecore:rank setprefix owner &6Owner &8|` in the console. This affects everyone displaying that rank. Use the current prefix if you prefer its styling.

Teleport buttons only answer their original request. `/mail clear` prompts for confirmation for 30 seconds. New mail received after the prompt is preserved.

## 3. Optional Velocity network

Skip this section for standalone Paper. This companion was tested with Velocity 4.4.1.

1. Protect the backend ports so only the proxy can connect. Configure [Velocity modern forwarding](https://docs.papermc.io/velocity/player-information-forwarding/) and [backend access restrictions](https://docs.papermc.io/velocity/security/).
2. Prepare one empty PostgreSQL, MariaDB or MySQL database. Set `RIVE_JDBC_URL`, `RIVE_DB_USER` and `RIVE_DB_PASSWORD` in the environment of each Paper process. Use verified TLS for remote connections. Start one backend first for migrations. Changing the JDBC URL does not transfer existing SQLite data.
3. Give each Paper backend a unique lowercase `server` in `config.yml`, matching its Velocity server name. Set `network: true` in `modules.yml`. Start each backend privately once to generate `network.yml`, then stop it.
4. In each backend's `network.yml`, set `velocity: true` and list the actual destinations under `servers`. Put `RiveCore-Velocity.jar` in the proxy's `plugins` directory. Set the same random `RIVE_TRANSFER_KEY` of at least 32 characters on the proxy and backends. Use a separate value from the forwarding secret.
5. Restart the proxy and backends. Check for `RiveCore transfer channel ready` on the proxy. Grant `rivecore.command.server` to a test account on the source backend and try `/rivecore:server --menu`. See [network and Redis setup](https://github.com/Ritanium/RiveCore/blob/main/docs/Operations.md#network-redis-and-velocity) for destinations, optional Redis settings and limitations.

### Proxy command permissions

Install the matching Paper and Velocity JARs. Enable the Paper permissions module. Set `RIVE_PROXY_PERMISSION_KEY` to the same independent random secret of at least 32 characters on Velocity and every trusted backend. Restart them. Keep the secret separate from the transfer, Redis and forwarding keys. The permission bridge works independently of the optional transfer feature.

Check for `RiveCore proxy permissions ready` on Velocity. Run `rivecore:permission proxy` in the Paper console to see the supported nodes and whether that backend is sending updates. Test with one verified account, using its UUID in place of the placeholder.

```text
rivecore:permission user <uuid> set velocity.command.info true
rivecore:permission user <uuid> check velocity.command.info
```

Try `/velocity info` in game. Remove the test with `rivecore:permission user <uuid> unset velocity.command.info`. Only trusted administrators should receive `velocity.command.*`, which includes moving other players, reloading the proxy and creating sensitive heap dumps. See [proxy permissions](https://github.com/Ritanium/RiveCore/blob/main/docs/Permissions.md#velocity-permissions).

## 4. Optional web panel

Use the same remote SQL database as Paper. Keep the panel private. The default listener is `127.0.0.1:8443`.

1. Extract the inner web ZIP. Configure the three database variables above and set `RIVE_KEYSTORE` to the absolute path of a PKCS12 key store for the HTTPS hostname. Set `RIVE_KEYSTORE_PASSWORD` through the process environment. Keep credentials out of source control and logs.
2. From the extracted directory run `bin\rive-web.bat` on Windows or `bin/rive-web` on Linux. Confirm HTTPS works from the intended administrator's browser.
3. In Paper's `web.yml`, set `enabled: true` and set `origin` to that reachable HTTPS origin without a path or trailing slash. Keep permissions enabled and restart Paper.
4. Grant `rivecore.admin.editor` only to a trusted administrator. Run `/rivecore editor` in game and open the private one-use link within 60 seconds. Do not share the link. See the [panel guide](https://github.com/Ritanium/RiveCore/blob/main/docs/Web.md) for authorization and revocation.

## Troubleshooting and rollback

If the ready line is missing, check `logs/latest.log`, the Java version, YAML indentation, directory permissions and database connectivity. If commands are missing, inspect `REFERENCE.md`, module settings and permission grants. Use a full restart after repairs.

For rollback, stop all writers and restore the previous JARs, configuration and matching database backup together. Follow the [operator guide](https://github.com/Ritanium/RiveCore/blob/main/docs/Operations.md) before any migration. This build still requires target-environment testing and a license review before wider distribution. See `LICENSE` and `THIRD_PARTY_NOTICES`.
