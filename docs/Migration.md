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
