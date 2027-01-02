# Move your financial data

KeelCent writes files only when you request them. Open **Settings → Data and backup** in the intended profile.

| Goal | Action | What the file contains |
| --- | --- | --- |
| Analyze selected transactions | **Export transactions** | [CSV or transaction JSON](exports.md) of the exact posted transactions you choose |
| Keep or move a complete local profile | **Create full backup** | [Profile JSON](backup-format.md) including history, archives, Trash, templates, nominal slots, budgets and opening balances |
| Recover or migrate a profile | **Restore from backup** | Reads a full backup and creates an independent local copy |

## Which amounts travel with the file?

Both formats keep original amounts and saved conversions. A combined total in [Reports](reports.md#display-currency) can include estimates calculated only for that view. Those estimates, current wallet valuations and pending rate requests stay out of the file. If a wallet settlement is missing, save the actual amount or wait for a dated estimate before making a backup that needs to include it.

## Before saving

**Files are readable plain text.** Masking hides values on the screen only. Files can reveal balances, conversions, dates, email labels, payer names and notes. Choose a private destination and share only with intended recipients. A provider you select in the [Android document picker](https://developer.android.com/training/data-storage/shared/documents-files) may itself sync files online. Choose local storage for offline use. Protect and remove external copies yourself when no longer needed. Revoking access in the app cannot recall a saved file.

For a transaction export you can also start in History or Reports. Use the download icon to keep the active period and filters. To export one chart segment, open its transactions first. Review the count, dates and selection before saving. Apply saved combinations or clear the filters to widen the selection. For spreadsheets, choose a delimiter matching the importer and use UTF-8. For lossless analysis use JSON.

The app saves through the system picker. **Share** appears after a successful save and uses a [temporary read grant](https://developer.android.com/training/secure-file-sharing/share-file) for the selected document. If saving fails or you cancel during a write, the destination can contain an empty or partial document. Save a new file and verify it before discarding older copies.

### Which records are available?

- A local owner can save offline. Linked owners see a local snapshot that can include pending local edits. If sync is incomplete, a file may lack changes or history from other devices. Resolve conflicts first. For the latest shared state, finish synchronization on each device and check the status again.
- A participant needs active **VIEW** and **EXPORT** rights. Finish syncing and connect to verify access before writing or sharing. KeelCent checks the current server grant and profile generation and rejects pending, incomplete, stale, conflicted or revoked member copies. The export action controls file creation in KeelCent. Members with read access can still copy information they can see.
- For a shared member, KeelCent verifies access on the server before preparing the file and again before opening the destination. After opening, it checks the active workspace and local grant. If at least one second has passed since authorization, it also reconfirms the **same** grant and profile generation on the server before writing. A replacement grant requires a fresh export, even if it still grants **EXPORT**. If confirmation fails, check access and connectivity and start again.
- A document provider cannot participate in the authorization transaction. Revocation can race a fast open or arrive during a write. KeelCent checks the session between 64 KiB blocks and rechecks local membership after each elapsed second between blocks. That interval does **not** bound listener propagation or a blocked write. There is no continuous server polling. A provider may truncate an existing destination on open or leave an empty or partial file on failure. Use a new filename. Access changes cannot recall bytes delivered to a provider or recipient.
- Backups cover just one workspace and profile. Login credentials, Firebase IDs used for authentication, grants, invitation tokens, rejected changes, sync cursors, personal filters, interface settings and the exchange-rate cache stay out. Historical labels can include personal information. Stored conversions remain part of financial history.
- A backup is a point-in-time copy of the selected local ledger. It cannot attest to the contents of another device or the entire cloud project.

## Restore or migrate

1. In the source installation, create a **full backup** for each profile you want to keep. Keep the original installation and files until verification is complete.
2. Transfer each JSON file intact to the destination. Do not edit or reformat it. Use a trusted source. The checksums detect damage and cannot establish who made a backup.
3. In the destination choose the intended workspace. A signed-out restore belongs to the local device workspace. A signed-in restore stays local to that account on this installation. On a fresh install, choose **Restore from backup** on the welcome screen. Otherwise use **Settings → Data and backup**.
4. Select the file. After validation, review creation time, currency, counts, history and any prior-version warning. Choose a distinct profile name. Confirm **Restore as a new profile** only if you want that copy. Cancel before confirmation to leave the ledger unchanged.
5. Compare balances by currency, a known report, historical conversion details, Trash, archives, payer labels, recurring schedules and upcoming dates. Active schedules can post genuinely missed occurrences. Existing generated, deleted and skipped slots remain consumed.
6. The restored ledger has new IDs. No profile is merged or replaced. The app blocks the same financial snapshot in the same workspace even after restarting. Use the existing restored profile for that snapshot. A different version of the source can be restored separately after review.

The same process works across Android devices, independently installed development variants, different Firebase projects and the [production APK](migration.md). No project credentials, original sign-in or network connection are needed to read a backup. An app update with the same package and signing identity normally upgrades Room in place. A different package needs an explicit transfer.

Former members retain historical attribution only. The restored profile has no cloud link, invitees or inherited access. If you later choose synchronization, check the destination account and project first. An authorized owner must explicitly link the new profile and grant any new memberships. Imported history stays private to the restored copy. Another installation downloading the newly linked ledger sees the uploader as its initial recorder. Retain the backup to carry prior actor labels and changes. Keep only one active copy for future entries and schedules to avoid running two separate ledgers.
