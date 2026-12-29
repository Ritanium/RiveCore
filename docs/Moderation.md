# Moderation

Use the [command index](Reference.md) for entry permissions. The default labels below also work with the `rivecore:` namespace. Staff issue local cases. Console issues global cases and can manage all scopes. Staff writes recheck authority against the target and the current SQL policy. Protect administrative accounts as described in [Permissions](Permissions.md).

## Appeals

Players submit one appeal per unrevoked case with `/rivecore:appeal <case-id> <message>`. Omit the message to check its status and read the response. A command restriction permits this exact namespaced command once moderation data has loaded. For a disconnected player, verify identity through your existing support process and relay the appeal from the server console. The database records who submitted it. Keep messages free of secrets because server command logs may capture them.

Reviewers use `/appeals [page]` to see 45 pending cases at a time, oldest first. Select a case or use `/reviewappeal <case-id>` to inspect it. Use the confirmation menu or `/reviewappeal <case-id> approve|deny <response>`. The response is visible to the applicant. Review requires `rivecore.punishment.appeal.review`. Staff can only decide local cases and cannot decide their own sanctions or appeals. Silent sanctions require silent authority. Console reviews global cases and may handle any scope.

Approval requires the same permissions as revocation by ID. The decision and revocation commit together. A concurrent decision or case change invalidates an open confirmation. A separate revocation closes a pending appeal without disclosing the staff reason. A denial leaves the sanction in place. Back up appeals with the SQL database. The v1 interchange omits private appeal correspondence.

## Case review

- `/punishments <player>` opens the latest 50 cases. Select a case for details and permitted actions. `/history` and `/staffhistory` give text records. `/punishmentinfo <id>` uses the full UUID.
- `/evidence <id>` lists up to 50 links in a player menu or console output. Select a link to display it as text. Add one through the menu or with `/evidence <id> <https-url>`. The server stores the link and never fetches it. Avoid credentials and bearer tokens. Commands may appear in server logs. The audit row records the new evidence ID. Older audit rows may contain URLs.
- `/editpunishment <id> keep <reason>` corrects a reason. Replace `keep` with a duration such as `4h` or `permanent` to set expiry from the time of the edit. Only active timed or permanent sanctions can change expiry. Warnings and kicks retain their original time.
- `/revokepunishment <id> <reason>` voids only that case. Other active sanctions still apply. Revocation is final. The original record and evidence remain available. A past kick cannot be undone.
- Omit the arguments after the ID to use a confirmation menu for edits or revocations. This also requires `rivecore.punishment.history`. Refresh the case if another reviewer changed it. Use `cancel` to exit a chat prompt.
- `/punishmentstats [staff]` counts all local and global cases by type, optionally filtered by issuer. Active counts exclude revoked and expired cases. Totals include warnings, kicks and other historical cases.

Under `rivecore.punishment.`, edits require `edit` and the original kind. Voiding requires `revoke` and the corresponding reversal permission (`unban` covers IP bans, `unmute` covers shadow mutes, `unblacklist` covers blacklists, and `unrestrict` covers restrictions). Use `warn` or `kick` to void the corresponding historical action. Managing silent cases by ID also requires `silent`. These checks apply even with custom entry permissions.
