# PlaceholderAPI

Use the [published PlaceholderAPI 2.12.3 plugin](https://github.com/PlaceholderAPI/PlaceholderAPI/releases/tag/2.12.3) on Paper. Its compile artifact lacks bundled dependencies. The built-in RiveCore expansion registers during startup when the plugin is present. No eCloud expansion is needed.

## Public values

Use the complete names below with an online subject. The cache refreshes every 200 ticks. Missing snapshots, vanished subjects and unknown keys return an empty string. Counts can lag joins, transfers and vanish changes. The network value uses the last heartbeat when networking is enabled.

| Placeholder | Value |
|---|---|
| `%rivecore_rank%` | Highest visible direct rank ID or default |
| `%rivecore_rank_display%` | Visible rank display name or ID |
| `%rivecore_rank_prefix%` | Configured prefix template |
| `%rivecore_rank_suffix%` | Configured suffix template |
| `%rivecore_rank_weight%` | Integer weight |
| `%rivecore_displayname%` | Current visible nickname or name |
| `%rivecore_tag%` | Active tag in plain text |
| `%rivecore_ping%` | Milliseconds |
| `%rivecore_server%` | Configured backend ID |
| `%rivecore_online%` | Local visible count |
| `%rivecore_network_online%` | Network visible count or local fallback |
| `%rivecore_staff_online%` | Non-vanished on-duty staff on this backend |

## Private values

Ordinary single-player placeholders for the following keys always return empty. They cannot identify who will see the result. To opt in, set `private-relational: true` in placeholders.yml and restart. Use a trusted integration that passes the actual viewer first and subject second to [PlaceholderAPI's relational interface](https://wiki.placeholderapi.com/developers/creating-a-placeholderexpansion/#making-a-relational-expansion). Keep commands that let players pick both participants restricted. A plugin swapping these arguments or republishing a private rendering can disclose data.

Both players must be online, the request must run on the main thread and the viewer must see the subject. For another vanished player the viewer also needs `rivecore.staff.vanish.see`. The relevant module must be active. Snapshots are read asynchronously in groups of up to 128 accounts. On a failed refresh, values dependent on SQL are cleared.

| Placeholder | Value | Default viewer requirement |
|---|---|---|
| `%rel_rivecore_balance%` | Default currency in decimal units | Self or `rivecore.command.balance.others` |
| `%rel_rivecore_balance_formatted%` | Decimal units and currency ID | Same as balance |
| `%rel_rivecore_first_join%` | First recorded join, ISO instant | Self or `rivecore.command.profile.others` |
| `%rel_rivecore_last_seen%` | Last recorded join or leave, ISO instant | Self or `rivecore.command.seen.others` |
| `%rel_rivecore_playtime%` | Completed sessions in seconds | Self or `rivecore.command.playtime.others` |
| `%rel_rivecore_vanished%` | true or false | Self or `rivecore.staff.vanish.see` |
| `%rel_rivecore_punishment_count%` | All recorded cases for the subject | `rivecore.punishment.history` |
| `%rel_rivecore_reports_open%` | Network-wide unresolved tickets | `rivecore.command.reports` |

The expansion reads command permissions at startup and checks the viewer on every request. Setting `permissions.balance` to `site.coins` in config.yml means that another account's balance requires `site.coins.others`. Both balance formats use the same permission. The other account fields follow `profile`, `seen` and `playtime` in the same way. The counters use the configured `history` and `reports` permissions directly, even for self.

A disabled or unavailable command blocks its associated cross-account lookup or staff counter. Players can still read their own balance, first join, last seen and playtime when the corresponding module is active.

The relational playtime value comes from the last SQL snapshot and excludes the active session. The ordinary `%rivecore_playtime%` stays empty. Use [the playtime command or profile card](Menus.md#player-profiles) for a total that includes the visible local session.

## Private verification

Use the [isolated Paper test setup](Menus.md#two-reviewer-decision-test) and save the published plugin JAR as `.work/PlaceholderAPI-2.12.3.jar`. Run the following from the repository root.

```sh
./gradlew :rive-paper:serviceCheckJar :rive-paper:shadowJar
node tests/decision-test.mjs --placeholders
```

This runs two test accounts with private relational support, custom permissions and disabled commands. It checks all 13 services as well as public, self and restricted placeholder values. Keep the check plugin off production servers.

For the manual [service fixture](DeveloperAPI.md), enable private relational support in the isolated test server, use default zero coins and whitelist SecondTest. Join SecondTest and RiveTest together using the two loopback clients. The check plugin verifies public, self and unauthorized relational renderings after 260 ticks.
