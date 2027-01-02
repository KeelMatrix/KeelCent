# Move a development profile to the production app

**Updating an existing production installation?** Follow the [update instructions](private-install.md) instead. Restoring a backup creates a separate local profile.

The production app (`io.github.keelmatrix.keelcent`) installs beside the two development apps (`.debug` and `.debug2`). Check the package and version before opening a file. The primary development app and production can both display **KeelCent**. Keep the original installations and backups until everyone has verified the move.

## Transfer once, as the owner

1. Agree when everyone will stop editing the old profile. On every participating installation, finish synchronization and resolve conflicts. Check **Account and sync** for pending changes. If the source is local only, use the device that holds it.
2. Check any unresolved wallet settlements. The backup includes saved rates, but pending rate requests stay on the original device. Select the source profile. Choose **Settings → Data and backup → Create full backup**. Save a new JSON file in a private location accessible through Android's file picker. Transaction exports cannot restore a profile. Repeat for each profile you own.
3. In production, sign in with the intended Google account first if you want the copy in that account's workspace. Alternatively, restore offline while signed out. That copy belongs to the device workspace. After signing in, use **Move a device profile** to bring it into your account locally.
4. Select **Restore from backup** on the welcome screen or under **Settings → Data and backup**. Check the creation time, currency and counts. Choose a unique name and confirm **Restore as a new profile**. This creates a separate local ledger. It never merges profiles. If the same snapshot was already restored, find the previous copy.
5. Compare balances by currency, transfers, line items, transaction history, archived references, budgets and upcoming schedules. Reopen the app and check again. Overdue occurrences can post after restoration. Existing generated, skipped and deleted slots remain accounted for.

**Protect the file.** Backup JSON is readable plain text, including notes and historical labels. Store it encrypted outside the phone. Share invitation codes with members, never the owner's backup. See [backup contents and safeguards](portability.md).

## Reconnect only when ready

The restored profile has fresh identifiers. No login, cloud association, active invitation or access grant transfers. Imported history remains available on the restored copy. A new installation downloading the linked profile sees the uploader as the initial recorder. Retain the original backup for prior attribution.

1. The administrator or a user granted cloud profile creation can select **Account and sync → Link this profile → Link and upload**. Check the account and profile before confirming. Wait for **Up to date**. This uploads financial records, notes, archives and Trash to the new project.
2. Under **Sharing and invitations → Invite a member**, create one invitation per verified Google email. Send each code privately. Each member signs into production with that account and selects **Join with a code or QR** within 24 hours. The code works once.
3. Members start with read-only access. Review **Permissions** individually. **Linked payer** sets the default payer for future entries without changing past transactions or granting access.

Use production for future entries and schedules. The old ledger remains independent and may continue posting scheduled entries. After verifying the move, pause old schedules on the source if needed. Never edit both copies expecting them to reconcile.
