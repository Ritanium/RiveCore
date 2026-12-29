# Utility costs and cooldowns

Utility rules are off by default. In `essentials.yml`, replace `command-rules: {}` and restart all backends sharing SQL. Keep the settings consistent across the network.

```yaml
command-rules:
  heal: {cost: '2.50', currency: coins, cooldown: 30s}
  workbench: {cooldown: 5s}
  item: {cost: '1.00'}
```

Use the primary label from the [command reference](Reference.md). Configured aliases share that label. Independent shortcuts such as `gmc` and `gamemode` need separate rules. Costs are quoted decimal strings with up to two fractional digits. The default currency comes from `economy.yml`. A fee requires an enabled economy and a known currency. Use durations such as `45s`, `2h` or `1d`. Cooldown-only rules work with the economy disabled. Invalid labels and settings fail startup.

## Scope

The player running the command pays, including when targeting another player. Console is exempt. `rivecore.bypass.cooldown` skips the utility timer while retaining any previous timer and the fee.

- Player utility actions include flight, speeds, game modes, god mode, healing, feeding, extinguishing, repairs, hat, clearinventory, enderchest, invsee, give, effect, suicide, near, afk and the seven workstations.
- Item actions include item, more, enchant, skull, itemname, itemlore and potion. World actions include time, day, night, weather, sun, rain, thunder, difficulty, gamerule, setworldspawn, mobkill, lightning, fireball and tree.
- Kits and travel have separate timing settings. Server control, diagnostic commands, messaging and other modules do not use this pricing table.

## Accounting and recovery

The database serializes reservations by player and command across all servers. It debits integer hundredths, appends a transaction and records the request in one commit. The server rechecks the session, permission and target before applying the action. A known failure, a disconnect before execution or shutdown cancellation refunds the reservation and restores the previous timer. Cooldowns start at reservation time. The server rejects an action that has waited 30 seconds. Successful execution means the handler completed. External plugin effects may still differ.

Use `/transactions` to check debits and refunds. Incoming credits must leave room for pending refunds. Absolute balance changes wait for those reservations to settle. If a server crashes or settlement fails, the command can remain locked. A pending row alone cannot prove whether the game action happened. Before manual reconciliation, stop all writers and take a full database backup. Inspect `command_uses` for `pending=1`, correlate each token with the request and debit, check game state and avoid replaying deliveries. The v1 interchange omits pending claims. Use full SQL backups for recovery.
