# Release verification

The current artifacts are for private evaluation. Passing a build covers only the exercised checks. Use the current [handoff](../PROGRESS.md) and [specification](../SPEC.md) to review open work.

## Repeat on a clean checkout

Pushes and pull requests start [Verify RiveCore](../.github/workflows/verify.yml). You can also start it from the Actions tab. Successful runs publish the contents of `build/installation/` in the `RiveCore-development` artifact, including the [setup guide](../SETUP.md) and SHA-256 manifest. Local builds also put this layout in `build/distributions/RiveCore-0.1.0-dev.zip`. Run the following checks locally before release.

Use the Java and Node versions in the [README](../README.md). Install Google Chrome or set `RIVE_CHROME` to a local Chromium executable for the [browser regression](Web.md#browser-regression). From the root run the following, replacing ./gradlew with .\gradlew.bat on Windows.

```sh
./gradlew clean build :rive-web:installDist --no-build-cache
java tests/CheckPackages.java
node tests/web-test.mjs --browser
```

The archive check compares the staged installation files, checksums and outer ZIP with the original outputs. It rejects unexpected files. It reads both deployment plugins and the web ZIP, verifies the provider entries, SQL migrations and application resources, rejects test fixtures and unwanted libraries and checks that the web JAR matches the one inside the ZIP. Inspect the runtime inventory in each package. Hashes identify resolved build inputs. They do not validate a dependency publisher.

## Private startup checks

For Paper, prepare the [private test cache](Menus.md#two-reviewer-decision-test), keep port 25584 free and run `node tests/paper-smoke.mjs`. This starts a fresh private server using the staged Paper JAR. It checks the generated files, console commands in [SETUP.md](../SETUP.md), the profile menu and a temporary test assignment and removal of status access.

Run `node tests/messages.mjs` against the same cache with the Paper shadow JAR built. This opens a separate, whitelisted fixture on port 25584. Two test accounts check legacy English defaults and a custom override, the exact prefix and colors in chat packets, rank labels, help pages, context-aware completion, stale teleport and mail buttons, and staff lore. Run the Paper fixtures one at a time.

### Velocity companion

With Java 25 and Node 26, place a local Velocity 4.4.1 launcher at `.work/velocity.jar` and run `node tests/velocity-smoke.mjs` after the full build. Leave port 25585 free. This creates a new loopback-only proxy directory with temporary secrets, verifies plugin loading and transfer channel registration, and shuts the proxy down. Test actual player transfers separately with two private backends.

## Before rollout

- Run the [isolated service tests](Operations.md) for all supported engines and Redis. Verify Compose against the pinned images. Rehearse backup recovery with the deployed storage version and key material.
- Exercise login, permissions, punishment timing, inventory, staff recovery, audit, migration and visibility on the exact target Paper build with the proposed plugin set. Repeat [API and placeholder checks](DeveloperAPI.md) separately using test identities.
- Test two private backends behind the target proxy, including transfer refusal, lost connectivity, authenticated forwarding and cache recovery. Validate real TLS and optional integrations in a controlled environment. Test access revocation while a panel session is open.
- Profile main-thread time, worker queue saturation, SQL contention and memory under representative loads. Repeat the [saturation test and private server profile](Performance.md) with the target configuration and workload.
- Resolve the [project license](../LICENSE) and [dependency distribution requirements](../THIRD_PARTY_NOTICES) with the rights holder before sharing builds. Inspect the actual resolved connectors. Oracle documents the [Universal FOSS Exception](https://oss.oracle.com/licenses/universal-foss-exception/). Logback documents its [license choices](https://logback.qos.ch/license.html). No redistribution determination has been made.
- Save a reviewed commit, artifact hashes and reversible deployment instructions. Reject an upgrade on any unexplained data difference, exposed secret, unauthorized action or unresolved critical test failure. Do not publish test server files, runtime credentials or local worlds.
