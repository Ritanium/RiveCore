# Migration and rollback

Use a private test copy first. The storage preview accepts a **copy** of a LuckPerms export in UTF-8 JSON or gzip-compressed JSON. The original plugin directory is never a work directory. The format follows the public [exporter](https://github.com/LuckPerms/LuckPerms/blob/master/common/src/main/java/me/lucko/luckperms/common/backup/Exporter.java) and [node codec](https://github.com/LuckPerms/LuckPerms/blob/master/common/src/main/java/me/lucko/luckperms/common/node/utils/NodeJsonSerializer.java). See the [tested fixture](../rive-storage/src/test/resources/migration/luckperms.json).

## Before making changes

1. Stop the proxy, web app, scheduled writers and all Paper instances. Take a consistent backup of the destination database, configuration and installed JARs. Keep the source export separately and restrict access. Never use a live server's plugin data directory for imports.
2. Restore that backup to an isolated database and start one private instance. Confirm the existing ranks, a sample of user histories, account totals and the current schema version. See [storage setup](Operations.md).
3. Review every proposed permission, default group, grant, group weight and scope. In particular, wildcard grants can confer new privileges. The source must be trusted. A structural validator cannot establish equivalent effective permissions in two different engines.
4. Use the preview first. Reads and parsing run on a separate bounded worker. Staging uses the same SQL write guard as other mutations. Successful and unsuccessful staging rolls back all SQL including lock revision, source marker and audit state. A dry run still holds a write lock. Schedule large previews off peak.

## LuckPerms subset

Group and user maps, canonical UUIDs, optional usernames, single plain prefix, suffix and numeric weight per rank, explicit boolean permissions, permanent positive group parents, and positive user memberships are supported. Expiry uses epoch seconds in the source. Expired nodes are counted and skipped. Permission contexts accept one server and/or one world. Grant scope can be one server. User primary rank is recalculated by weight. Tracks are excluded. Missing usernames create no invented player data. New profiles use the migration time for initial timestamps.

A conflict aborts the batch. Matching player UUID/name pairs and the preexisting bare default rank are retained. Other existing ranks, conflicting profiles, duplicate rules or grants, unknown parents, cycles, unrepresentable conditions, unknown node types, root assignments and unsafe formatted affixes fail validation. Resolve issues in a separate copy. Keep inputs below 16 MiB both compressed and expanded, with at most 400,000 JSON values and 24 levels of nesting. The digest covers the uncompressed bytes.

## Roll back a committed import

Keep other writers offline until verification finishes. If checks fail, stop the staging or destination instance, save its failure logs, then restore the pre-import snapshot into an empty database. For SQLite restore the closed database and matching sidecars together, never mix files from different snapshots. For remote databases restore to a separate empty database and switch the JDBC URL after validation. Restore the matching plugins and configuration, then compare counts, sample permission decisions and account totals before reopening. Restoring an old snapshot discards later writes. Never delete individual rows or edit version markers to simulate rollback.

## Local console workflow

Create plugins/RiveCore/imports and place only reviewed copies there. Use filenames made of letters, digits, underscores and hyphens plus .json or .json.gz. From the local server console use the following commands in order. Replace DIGEST with the 64 characters printed by the preview.

```text
rivecore migrate luckperms example.json.gz
rivecore import luckperms example.json.gz DIGEST
audit action permission.import
```

Only the latest successful preview can be used, once, within ten minutes on the same running server. Changes to the source content, expiry counts or policy revision require another review. File access is confined to regular files in imports. Both steps temporarily lock new logins and apply requires zero online players. Use a private instance with other writers off. The transaction rechecks conflicts and writes the import marker, audit record and policy revision together. No prior data is overwritten. Check effective decisions with permission user UUID check NODE server=NAME world=NAME.

## EssentialsX YAML

Use a single UUID-named copy from userdata with format `essentials`, or a single warp file with format `warp`. For example, run `rivecore migrate essentials 229272dd-3f29-487a-9ea2-90a9865e4acd.yml` or `rivecore migrate warp market.yml`. Replace migrate with import and append the reviewed digest to commit. For these formats the digest binds both filename and contents. The YAML limit is 1 MiB. Only scalar data under the selected fields is read.

Supported user fields are last-account-name, nonnegative money with at most two decimal places and named homes. Money goes to the configured default currency with an import ledger entry. The world field must be a UUID. Locations require x, y and z. Yaw and pitch are optional. Homes and warps are bound to the receiving server, so confirm that world UUIDs match. A warp uses its name field or the filename stem. Inventory, password, IP, third-party metadata, name-only world references and EssentialsX kit syntax are excluded. The supported shapes are covered by synthetic fixtures in EssentialsTest. See the upstream [user fields](https://github.com/EssentialsX/Essentials/blob/2.x/Essentials/src/main/java/com/earth2me/essentials/config/holders/UserConfigHolder.java) and [locations](https://github.com/EssentialsX/Essentials/blob/2.x/Essentials/src/main/java/com/earth2me/essentials/config/entities/LazyLocation.java).

## AdvancedBan active account sanctions

Use a reviewed JSON copy of selected rows from the active `Punishments` table. The adapter follows the upstream [SQL definitions](https://github.com/DevLeoko/AdvancedBan/blob/master/core/src/main/java/me/leoko/advancedban/utils/SQLQuery.java), [punishment writer](https://github.com/DevLeoko/AdvancedBan/blob/master/core/src/main/java/me/leoko/advancedban/utils/Punishment.java) and [TimeDiff handling](https://github.com/DevLeoko/AdvancedBan/blob/master/core/src/main/java/me/leoko/advancedban/manager/TimeManager.java). Only the documented JSON projection has been tested with synthetic data. **Never supply PunishmentHistory rows.** Historical removals cannot be inferred from individual rows.

```json
{
  "format": "advancedban-active-v1",
  "source": "old-network",
  "scope": "hub",
  "timeDiffHours": 0,
  "operators": {"Console": "console"},
  "Punishments": [
    {
      "id": 27,
      "uuid": "229272dd3f29487a9ea290a9865e4acd",
      "reason": "Example only",
      "operator": "Console",
      "punishmentType": "TEMP_MUTE",
      "start": 1700000000000,
      "end": 1700003600000
    }
  ]
}
```

This example is expired. Supply at least one active row in the reviewed copy. Use the same lowercase source ID for every batch from the same original database. The case UUID derives from that ID and the original row ID. Choose the receiving server ID or explicitly use `*` for network scope. Set the source's whole-hour offset in `timeDiffHours` between −24 and 24. The adapter subtracts it from epoch millisecond values. Map exact operator names to verified UUIDs or `console` for a console issuer. No lookup by display name is performed.

Accepts BAN and MUTE with end −1, and TEMP_BAN and TEMP_MUTE with a later end. Supply UUIDs with or without hyphens. Name and calculation columns are optional and ignored. Filter out IP punishments, warnings, notes and unsupported rows before preview. Duplicate IDs, overlapping active cases, unmapped operators, malformed records and future starts fail validation. Expired temporary rows are counted and skipped. The limit is 20,000 rows with the same JSON and gzip bounds as LuckPerms.

Run `rivecore migrate advancedban active.json` on the local console. Check the counts, scope, mappings and file contents before using `rivecore import advancedban active.json DIGEST` under the same offline precautions as above. Use a full backup for rollback.

### Verify in staging

On an empty disposable destination, preview a synthetic export with a permanent ban, one unexpired temporary mute and one expired row. Check that the digest matches the source file and that `history UUID` is still empty. Apply the reviewed digest once, then verify that history contains only the two active cases with the intended issuers, timestamps and scope. A second preview of the same file must fail. A different source with a conflicting global case must also fail. Keep the original export unchanged.

The [provider test](../rive-storage/src/test/java/dev/rive/storage/ProviderIT.java) also checks for an intervening sanction committed through another server's pool between preview and apply. Run it only against an isolated test database as described in [Operations](Operations.md).

## RiveCore JSON interchange

Schema 15 adds the optional `rank_metadata` array with `rank_id`, `meta_key` and `meta_value` strings. Back up before applying a snapshot. Older RiveCore builds reject unknown tables. Upgrade the destination before transferring metadata.

On the local console use `rivecore export backup.json`. Copy the resulting file from plugins/RiveCore/exports into the isolated destination's imports directory. Use `rivecore migrate rivecore backup.json` and then `rivecore import rivecore backup.json DIGEST`. The permission command also accepts the import and export subcommands. The export never replaces a file. Protect the directory with host filesystem permissions. Check the snapshot command result and verify the file before using it. An audit entry records SQL snapshot generation even if later file writing fails.

This is a data transfer format. Take a full SQL backup to recover sessions, audit, transactions and settings. Exports omit IP bans and their evidence, address history, root assignments, live credentials and web sessions. All other transferred records may be sensitive. Apply only administrator-controlled files. Native kit bytes are for the same Paper version. Validation checks array framing and size but does not decode the embedded Minecraft item data. Never accept kits or rich text from untrusted sources.

For normalized SQL or punishment data, export rows to one JSON object with `"format":"rivecore-v1"` and one or more named table arrays. Every column is a JSON string, even numbers. Use epoch milliseconds, integer minor currency units, UUIDs, 1/0 flags and the exact column lists in [Interchange.Table](../rive-storage/src/main/java/dev/rive/storage/migration/Interchange.java). Omit unused tables. The supported non-IP punishment kinds are ban, blacklist, mute, shadowmute, kick, warn and restrict. Use 0 for revoked_at and empty strings for revoked_by and revoke_reason when active. No raw SQL is executed from files. For the separate AdvancedBan projection use the workflow above. Limit one file to 20,000 total rows and 16 MiB. Only exactly matching rank, permission and inheritance rows may already exist.
