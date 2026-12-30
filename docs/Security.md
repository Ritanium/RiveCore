# Access and second factors

## Command audit

`read.<label>` marks a completed sensitive lookup. The lookup result is released only after the metadata row commits. This covers another account's profile or finances, user rules, grant history, cases and evidence, IP-derived associations, staff notes and statistics, report details and queues, chat and disguise history, real-name lookup and audit searches. The subject is the known player, grant, case or ticket UUID, or the backend ID for a general query. No result text or raw arguments are stored by this read path.

Another account's [name and session histories](Permissions.md#profile-history) use separate audit actions, `read.profile-names` and `read.profile-sessions`. Both use the target UUID. Their audit records contain no historical names, session identifiers or session timestamps. The normal audit timestamp and actor identity remain.

A guarded game action can record `requested` before Paper applies it. This is not evidence that a teleport or other world change finished. A rejected handler check records `denied` on a best-effort basis without arguments. Some commands are hidden entirely by Brigadier or blocked before RiveCore receives them. There is no audit of those attempts. Service and web reads outside the command layer have separate authorization boundaries. Committed journal writes retain their own before and after values. Restrict SQL access and plan retention accordingly.

Use authenticated player identities. Require online mode or a private, firewalled backend with authenticated proxy forwarding. Never use an offline test configuration on a public network. Limit console, filesystem, logs, heap dumps, backups, SQL access and environment secrets to trusted operators. Keep hosts synchronized to a reliable time source. Protect the editor with HTTPS and a private network. See [access](Permissions.md) and [web](Web.md).

## Staff sign-in

An explicit UUID list controls the optional second factor independently of rank changes. Add every privileged and protected account on **every** backend it can reach. A missing file generates the disabled default. Deploy and verify this configuration before allowing joins. For an existing file, replace its accounts map. Do not duplicate YAML keys.

```yaml
version: 1
enabled: true
accounts:
  '00000000-0000-0000-0000-000000000000': RIVE_TOTP_OPERATOR
attempts: 5
lockout-seconds: 300
prompt-seconds: 45
session-minutes: 240
```

1. Replace the placeholder with the canonical lowercase account UUID. Generate 20 independent random bytes per person using a secure generator. Provision the corresponding 32 uppercase Base32 characters in an authenticator and in the named environment secret. Use SHA-1, six digits and a 30-second period. Keep secrets out of commands, chat, config and Git.
2. Optionally generate separate 16-byte random recovery values, each represented as 32 lowercase hexadecimal characters. Give the codes to their owner offline. Set RIVE_TOTP_OPERATOR_RECOVERY to comma-separated lowercase SHA-256 hex digests of the ASCII code strings, without whitespace or line endings. Never use passwords or short PINs for these values.
3. Restart privately. An invalid enabled configuration locks logins. The Paper configuration dialog accepts either factor before joining. The input is visible on screen. Avoid screen sharing. Only submit credentials to the intended server. A session expires on disconnect or at its maximum age. A backend switch also requires a fresh code.
4. Use the next interval after a successful login. SQL stores the highest accepted counter, spent recovery hashes and failed attempts. The time window includes one adjacent step on either side. The default fifth failure locks the UUID for five minutes. Database errors, cancellation and timeout deny entry. Limit connection attempts at the edge too. The login audit records outcomes without submitted values.
5. To recover a lost authenticator, verify identity out of band, remove access, rotate both sets of secrets, restart all backends privately and verify a successful sign-in. Restoring an old database may also restore spent codes and sessions. Rotate credentials and invalidate web sessions before reopening.

The disposable offline client in tests/client.mjs accepts RIVE_TEST_FACTOR for loopback dialog tests only. Use a fresh synthetic credential. Verify admission, then reconnect with the spent value and confirm the server rejects it before join.

### Private forwarding regression

Use the [two-backend fixture](Operations.md) on a machine where both 127.0.0.1 and 127.0.0.2 are available. Use the default English messages. Enroll only the disposable RiveTest account on both backends with a fresh shared TOTP secret and two different disposable recovery digests. Set `staff-networks: ['127.0.0.1/32']` on each backend and grant RiveTest `rivecore.command.glist` and `rivecore.command.server`.

Run `node tests/proxy-login-test.mjs` with three test environment values supplied by the fixture. `RIVE_TEST_FACTOR` is the current six-digit code, `RIVE_TEST_NEXT_FACTOR` is the first recovery value and `RIVE_TEST_DENIED_FACTOR` is the second recovery value. The test expects a separate prompt on transfer, refuses the used recovery value on the original backend, and checks the disallowed loopback source is rejected before any prompt. Use fresh values for each run. Never supply operator secrets or use public servers.

References include [RFC 6238](https://www.rfc-editor.org/rfc/rfc6238.html), [Paper dialogs](https://docs.papermc.io/paper/dev/dialogs/) and [OWASP MFA guidance](https://cheatsheetseries.owasp.org/cheatsheets/Multifactor_Authentication_Cheat_Sheet.html).

## Optional network restrictions

These two security.yml settings apply independently of the second-factor switch. Confirm verified client address forwarding first. Otherwise a proxy address could be matched for all players.

* To use an offline VPN provider list, install a trusted UTF-8 copy as plugins/RiveCore/vpn-networks.txt and set vpn-file to true. Put one IPv4 or IPv6 CIDR per line. Empty lines and full-line comments starting with # are supported. Use canonical network addresses. Limit the file to 5 MiB and 100,000 ranges. An absent, empty or invalid required feed fails startup. Update the list locally and restart. No IP lookup service is called. Coverage depends on the feed, with possible false positives and stale entries.
* To restrict staff sign-ins, set staff-networks to a YAML list of allowed CIDR strings. The list applies to UUIDs in config.yml protected and to accounts enrolled for TOTP. Empty disables this restriction. A denied VPN range takes precedence over an allowed staff range.

Test from an allowed and a denied network before enabling public connections. Use the local console for recovery. These rules use the connecting address in memory. See [operations](Operations.md) for separate optional address association.
