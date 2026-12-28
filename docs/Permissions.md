# Access model

Use the server console to assign the first staff member. For a local operator with a known UUID grant only the nodes needed. For example:

```
permission group moderator set rivecore.punishment.mute true
permission group moderator set rivecore.punishment.history true
ogrant <uuid> moderator permanent scope=local initial staff assignment
permission user <uuid> check rivecore.punishment.mute server=local
```

Ranks seed once from ranks.yml. Each user has default plus all active grants. Use rank create, setprefix, setsuffix, setcolor, setweight, inherit, uninherit, rename, delete, list, info or editor. Manage explicit nodes with permission user or group followed by the subject and set, settemp, unset or info. Context arguments follow the value or duration, as in `permission user Alex settemp rivecore.command.fly true 1h server=local world=world`. Unset with the same contexts. Use tree, search and verbose for inspection.

Exact nodes win, then longer wildcard prefixes, more matching contexts, direct user then shortest inheritance path, higher rank weight, denial, finally lexical owner. All context pairs must match. Intervals are start inclusive and end exclusive. A configured high-weight parent raises authority. Use only trusted parents. Paper attachments expand wildcards over registered permissions and known commands on refresh. Arbitrary unregistered third-party checks cannot be intercepted through supported attachments. Expiration is checked at use in RiveCore and at half-second intervals for attachments.

List protected accounts in config.yml as full hyphenated UUIDs. Case is normalized. A permanent direct root is also protected from player-initiated grants, moderation, direct policy edits, forced summons and administrative balance changes. The same checks cover authenticated editor writes. Class-wide rank edits still affect members. Treat all root holders as trusted administrators. Restarting a backend invalidates its outstanding editor links and sessions.

Set command overrides under `permissions` to a single concrete node. Empty, wildcard and non-string overrides fail startup. Overrides control entry to commands. Existing operation-specific requirements, such as `rivecore.economy.admin` for a balance adjustment, still apply. With the permission module disabled a player must have a positive external Paper attachment for a non-public route. Operator defaults alone do not qualify. SQL-guarded actions also require a seeded RiveCore policy and authority on the issuing server. Keep the permission module enabled for staff operations.

The local console can edit policy. For a fully trusted human editor also assign the required manage command node and the direct permanent unscoped user node rivecore.policy.root via console. Treat this as console-equivalent. Ordinary grants require rivecore.grant.manage and explicit delegation through rivecore.grant.assign.<rank>, with a lower target and rank on this server. Delegation authorizes everything the assigned rank inherits. Keep root permissions out of delegated ranks. Use /grant player or /ogrant player rank duration [scope=server] [delay=duration] reason. Console defaults to global. Inspect with /grants and /grantinfo and revoke using /ungrant player id reason. Console can issue grants for absent UUIDs. Store times in epoch milliseconds.
