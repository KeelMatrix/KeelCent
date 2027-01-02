# The ledger and cloud synchronization

Each Android variant keeps private and owner profiles in `keelcent.db`. Shared profiles use a separate app-private Room file per authenticated participant so the same profile and row UUIDs can coexist across accounts on one installation. Room is the source of truth for the interface and for offline writes. Android backup excludes the database. A signed-in user can sync selected profiles through Firestore. Use synthetic records when testing or sharing diagnostics.

## Read and write paths

Compose sends typed changes through `KeelViewModel` and `LedgerRepository`. `LedgerStore` reads the latest visible profile in a Room transaction, checks the expected revision and calls `Profile.applyChange`. For an ordinary posting the store reads the persisted row, the profile's references and the effective grant. It checks the authenticated creator when required. A currency-specific upper bound uses a count of all openings and postings including Trash. If this count times the maximum representable posting cannot establish safe addition, the store validates the entire profile with checked arithmetic. Other changes affecting financial relationships retain full validation. A failed write rolls back. Domain logic is independent of Android, currency formatting and Firebase.

Every committed edit advances the profile revision. The Room flow observes `profiles`, `bindings` and `journal`. For a single save the observer may reuse the previous validated snapshot only when the immediately following revision and matching journal receipt are present. Coalesced changes and replaced receipts fall back to the authoritative Room rows. The ViewModel replaces the visible collection when the authenticated identity changes. Preserve the revision check for every new writer.

## Room schema and upgrades

The exported schemas define the exact columns, indices and foreign keys. Keep every export in Git. Register and test each migration in `KeelDatabase` without destructive fallback.

| Upgrade | Effect |
| --- | --- |
| [1](../app/schemas/io.github.keelmatrix.keelcent.storage.KeelDatabase/1.json) → [2](../app/schemas/io.github.keelmatrix.keelcent.storage.KeelDatabase/2.json) | Adds an index on profile, local day, time and transaction ID. The earlier 0.1.0 demo had no persistent ledger. |
| 2 → [3](../app/schemas/io.github.keelmatrix.keelcent.storage.KeelDatabase/3.json) | Adds `scale` to profiles, accounts, entries and budgets. Backfills JPY with 0, KWD with 3 and the other legacy currencies with 2. Adds empty `entries.quotes`. Existing amounts, currencies and IDs stay intact. |
| 3 → [4](../app/schemas/io.github.keelmatrix.keelcent.storage.KeelDatabase/4.json) | Adds an empty `bindings` table with a profile foreign key and UID index. Existing profiles remain device-local. Upgrading and signing in leave them unlinked. |
| 4 → [5](../app/schemas/io.github.keelmatrix.keelcent.storage.KeelDatabase/5.json) | Extends existing bindings with owner, permissions, linked payer, access version, blocked state, attempted event IDs and a history cursor. Creates the transaction journal without changing the financial tables. Previously linked profiles, pending attempts and acknowledgement checkpoints survive. |
| 5 → [6](../app/schemas/io.github.keelmatrix.keelcent.storage.KeelDatabase/6.json) | Adds nullable schedule IDs and nominal days to entries. Creates planning tables and profile-scoped foreign keys. Retains existing entry payloads, grants, financial history, pending receipts and monthly budget IDs. |
| 6 → [7](../app/schemas/io.github.keelmatrix.keelcent.storage.KeelDatabase/7.json) | Adds an empty `restore_receipts` table. No financial row, local permission or sync generation changes. |
| 7 → [8](../app/schemas/io.github.keelmatrix.keelcent.storage.KeelDatabase/8.json) | Adds isolated download staging and per-batch upload checkpoints. Existing ledger, journal, grant, attempt, backup receipt and cursor values stay intact. |
| 8 → [9](../app/schemas/io.github.keelmatrix.keelcent.storage.KeelDatabase/9.json) | Adds the empty local `rate_requests` table. No existing transaction is repriced by migration. |

| Table | Contents |
| --- | --- |
| `identities`, `local_actor` | Stable local actor IDs, optional unique Firebase UID association and the device actor reference |
| `profiles` | Local owner identity, name, reporting currency and scale, revision and recoverable deletion |
| `members` | Payers and optional local identity links within a profile |
| `accounts` | Opening amount, currency and scale, archive time |
| `categories` | Expense or income type, names, symbol, colour, optional parent and archive time |
| `entries` | Original amount, currency, scale, historical conversions, kind, account, optional destination and category, payer, local date, time, zone and note |
| `rate_requests` | Device-local work keyed by entry ID, with the expected revision, update time, writer and last attempt. Excluded from backups and sync. |
| `budgets` | A monthly limit with its own currency and scale per parent expense category |
| `plans` | Versioned budget limits with optional category, first period boundaries, currency, repeat and rollover flags |
| `schedules` | Income or expense template, account, payer, category, currency, manual conversions, time zone, calendar rule, effective day, end condition and pause or cancellation status |
| `skips` | Consumed schedule dates that must never post |
| `favorites` | Ordered category shortcuts |
| `bindings` | Local access scope and synchronization state for each user-bound profile |
| `journal` | One entry per transaction change, with event ID, profile and transaction references, actor, label, time, before/after snapshots, generation and sequence |
| `restore_receipts` | Restored profile primary and foreign key, hash of source ID and financial fingerprint. Local only. |
| `downloads` | Authenticated UID and profile primary key, owner, permission version, initial generations, frozen target, operation, expected row count and two separate cursor boundaries. |
| `download_rows`, `download_events` | Financial payloads and immutable history, respectively. Composite keys include the user and profile. Cascading deletion of a checkpoint only removes its isolated pages. |
| `binding_deltas` | Small acknowledged fingerprint batches ordered by generation. Compacted into the binding on successful completion. |

Financial rows have UUIDs and audit metadata for creation, modification, revision and optional deletion. The actor records who made a change. The payer records whom the transaction concerns. Composite foreign keys pair the profile ID with referenced account, member or category IDs. SQLite rejects cross-profile references. Local day and nanoseconds since midnight preserve the chosen wall time. Reports group by local day even if the device changes zones. Audit timestamps use UTC epoch milliseconds.

## Money and balances

* `MoneyUnit` uses the ISO 4217 List One monetary codes with defined minor units. Keep the registry current when updating the app. Store a signed 64-bit integer in minor units together with its code and scale. Input allows up to twelve whole digits and rejects excess precision. Checked totals guard against overflow per currency, including restorable entries.
* USD is the initial default. Changing the profile preference selects a default and reporting currency. It leaves existing accounts, budgets, transactions and conversions intact. An account has a fixed unit and a signed opening balance. A confirmed opening correction affects its full history.
* A fresh transaction starts in the profile currency. For income and expenses choose the currency to select a matching wallet, or the wallet to select its currency. The last saved source is remembered per identity, profile and currency on this device. Fallback uses recent personal entries and then a stable active wallet ID. If no wallet matches, create one or use another settlement currency. Existing entries and duplicates keep their original selections when opened.
* An entry has one original positive amount in any currency. `Entry.amountIn(unit)` returns that amount for the original unit, a recorded quote for a specified target, or `null` for an unresolved conversion. A quote stores a settlement, a manual conversion or a dated reference estimate. The rate is target major units per original major unit. `Quote.fromRate` multiplies in decimal and rounds once to the target precision using ties to even. It retains the decimal rate. A direct amount needs no inferred rate.
* `entries.quotes` stores target records ordered by code, separated by semicolons, each in `code:scale:minor:rate` format. A blank rate indicates a direct amount. A dated [Frankfurter estimate](exchange-rates.md) appends `:F:yyyy-MM-dd` with the observation date, at most seven days before the entry. Cached suggestions never mutate saved quotes. The original settlement and its provenance survive sync, deletion and restoration. The entry and its quotes share one revision and travel together.
* Income adds to its wallet and expenses subtract in the wallet's unit. A transfer is a single entry between distinct accounts, with no stored category. Each leg uses the amount for that wallet's unit. Different units can have independent amounts, including when neither is the original denomination. Same-unit legs use the same amount. Transfers never count as income or spending.
* A missing conversion leaves that posting unresolved. A known transfer leg still contributes to its wallet. See [automatic estimates](exchange-rates.md) for delayed settlement and [reporting](reports.md) for incomplete totals.
* Local saves and scheduled postings enqueue missing targets in the same Room transaction as the posting and journal event. The queue stores the row identifier, revision, update time, writer and retry ordering. After lookup, the writer rechecks the posting, grant, session, conflict and revision before an ordinary authorized edit. The journal and sync carry the completed quote. Work metadata stays outside the sync payload and backup.

## History, budgets and archives

Subcategories have the same type as their parent. Type and parent stay fixed after creation. Spending, history drill-downs and budgets count direct entries and each child once. Existing category limits remain the monthly baseline. Each change creates a version in `plans`. A new series starts with a random UUID. Subsequent versions derive their IDs from the series ID and version number. A baseline uses the category ID as its series. Versions apply from an inclusive period boundary. A zero version closes the series. Older periods retain the applicable limits and currency.

Weekly periods start on Monday. Calendar months and years vary in length, and custom periods repeat their inclusive number of days. A plan compares its own filtered expenses with its limit. Overall, parent and child comparisons may cover the same purchase. They are never summed to produce profile spending. Drills carry the same inclusive dates and scope into History. For rollover, each completed interval contributes its unused amount, floored at zero. Changing currency or turning off rollover starts a new chain. Incomplete conversions remain visible and prevent presenting an uncertain carry or allowance as exact. Date or settlement corrections affect the corresponding historical expense and downstream rollover.

Archiving hides an account, payer or category from new entries. The last active account, owner and last active parent of each type stay available. Clear an active limit before archiving its category. Archiving a parent hides its children. Archived balances and historical entries remain visible.

Editing retains the transaction ID. Duplicating creates an independent entry. Deleted transactions remain in Trash and drop out of totals. Restoration can retain archived references. Deleted profiles keep their child rows for restoration. The app reserves deleted profile names to avoid local restore collisions.

## Local reporting

Version 1.1.0 uses schema 9 and sync format 3. The reporting engine reads the existing authorized snapshot. The journal query projects only entry, actor and display label from non-superseded creation receipts in sequence order. The earliest valid creation agrees with transaction history. Rows with no such receipt keep an unknown creator. Edits and payer changes never reassign the creator. These derived maps are transient and do not change the wire representation.

Saved combinations belong to the viewer and profile on this device. Their storage is separate from financial records. Reporting changes neither the sync checkpoint nor the profile revision. See [report definitions and drill-downs](reports.md).

## Portable files and restoration

`PortableStore` selects a single authorized profile and reads its rows and journal in one transaction. It omits superseded receipts. Participant output requires a fresh server check of membership, grant version and generation before encoding and before copying to the destination. Private files need no server. Read [data portability](portability.md) for snapshot states and trust boundaries.

`BackupJson` and `BackupValidation` decode the [versioned archive](backup-format.md) fully before preview. `RestoreStore` maps IDs into new namespaces and derives budget versions and occurrence IDs from the new series and schedule keys. It keeps posted nominal dates even on edited or trashed entries. Skipped dates remain consumed. Imported actors get inert identities and history is private (generation -1). A signed-in owner gets a new local unlinked binding. Signed-out profiles have no binding.

A single Room transaction rechecks duplicate receipts and names and writes every row and the import receipt. Concurrent imports serialize. Failures roll back even after journal batches. Receipts follow the restored profile's workspace through a local claim. They are excluded from backup and sync. Importing another snapshot never overwrites a ledger.

## Recurring income and expenses

The recurring worker and foreground reconciliation use the same writer transaction. The initial eligibility check reads profile references, grants, schedules, skips and only previously scheduled entries. It includes moved occurrences and Trash. An idle tick never needs manual transaction contents or their authors. If any occurrence is due, the writer loads the full snapshot, rechecks permissions and validates the resulting financial totals before committing. The eligibility snapshot never reaches observers.

Each schedule owns a stable UUID. The template day anchors the interval. A separate effective day advances on edits and resumption. Positive intervals support daily, weekly (ISO weekdays), monthly (one or more days) and yearly posting. A missing month day clamps to month end. Colliding clamped dates count once. A February 29 anniversary returns to February 29 in leap years. The local time and zone travel with the template. A daylight-saving gap moves forward by the gap and an overlap uses its earlier offset. An optional count covers calendar slots, including skipped slots, or an inclusive end date may be specified.

The key for a posting or skip is derived from the schedule UUID and nominal local day. A posted entry keeps this pair when edited, including when its transaction date changes. An independent duplicate gets a fresh UUID. Trash and skips consume their dates. A pause, cancellation or later template change cannot rewrite prior transactions. Archived template references suspend generation. Manual conversions apply as specified by the template. Dated suggestions are never copied into subsequent periods. Missing conversions stay unresolved until a user supplies them.

A Room transaction rechecks visibility and permissions, validates the full financial result and commits up to 128 due entries, their receipts and the parent revision together. A foreground tick, resume, observed ledger updates and an hourly WorkManager task all use the same reconciliation operation. Background execution can be delayed. Subsequent passes include missed dates. Only posted entries affect totals. The first server-confirmed author owns the receipt. Independent generation of the same slot adopts that receipt and preserves any subsequent edits or deletion. A competing skip and posting require review with the already committed outcome protected. Private recovery copies have paused schedules.

## Identity and access

`CloudAuth` uses Android Credential Manager and a Google ID token. Firebase Authentication handles persisted sessions and token renewal. Signing out clears the credential session and hides that user's profiles. It preserves pending changes for the same UID's return. `SyncDao.visible` and `LedgerStore` enforce the following scopes.

| Binding | Visibility | Upload |
| --- | --- | --- |
| Absent | Device-local, usable only while signed out. A signed-in user can explicitly open the local move dialog | Never automatic |
| UID, `linked = false` | Only that signed-in user, including new profiles created while signed in and conflict recovery copies | Local until explicitly associated |
| UID, `linked = true` | Only the matching signed-in user | Eligible for synchronization |

Moving a device profile to the selected Google account is a separate, offline-capable action. It checks the revision and creates an unlinked binding in place. The move retains the UUID and does not upload data. Enabling synchronization on a private profile checks the current administrator grant, UID and profile revision before updating its binding. The initial upload includes current entries, archived rows and Trash. Private history and imported actor labels stay on the source installation. Cloud history begins with a creation receipt under the authenticated uploader for each uploaded entry. Keep the original backup for historical attribution on another installation. The developer provisions `instance/administrator` through a trusted administrative path. The [rules](../firestore.rules) require a verified Google sign-in, an exact match between the authenticated UID and the user path, and either administrator status or a delegated grant for ledger creation. Existing owners can update their ledgers. An administrator cannot read another UID's financial records through the client. Payer, actor and local owner fields grant no cloud access.

## Membership and consent

The permanent owner is the Firebase UID in `users/{owner}/ledgers/{profile}`. The instance administrator may authorize a specific verified Google email at `creators/{email}` to create cloud profiles. Delegation grants no read access to any ledger. Creation authority and invitation redemption require an online server decision. The app stores appearance, language, masking, selection and default currency independently for each signed-in identity.

An invitation uses 32 random bytes from SecureRandom encoded as 64 lowercase hexadecimal digits. Only an eligible manager can issue it. The recipient enters the code or opens a QR image. Native sharing is initiated by the sender. Do not put codes, invite emails or identities in logs, deep links, analytics or checked-in fixtures.

* The server binds `invites/{token}` to the exact normalized verified Google email and uses its own creation time and a strict 24-hour deadline. Revoked, rejected and redeemed tokens are terminal.
* Acceptance atomically changes the invitation, creates or reactivates `participants/{uid}` under the ledger and writes the recipient's `users/{uid}/joined/{profile}` pointer. The pointer is only for discovery. An active grant with VIEW is required to read the ledger. A new member starts read-only. A removed member needs a fresh invitation issued after removal.
* Owners cannot be removed. Delegates cannot edit themselves or manage a stronger role. Per-member rights separately govern creating, editing, deleting and restoring own or other transactions, financial management and administration. RECURRING authorizes managing schedules and skipping. Creating a schedule and posting its occurrences also require CREATE. BUDGETS covers budget versions. EXPORT together with VIEW enables transaction exports and full local backups.
* A grant may reference an existing payer. This supplies a default for new entries. Previous payer IDs, authorship and existing transaction history are preserved. Access never follows the payer reference.
* A confirmed removal or loss of VIEW marks the cache blocked and disconnects that profile. Blocked rows and pending changes stay in the app-private database, outside the UI and normal retry path. An old grant cannot reopen them. A disconnected device learns about server-side revocation on reconnect. A signed-in offline user can use the last confirmed permissions until then. Every upload is reauthorized by the server.

## Synchronization protocol

`CloudSession` uses network callbacks and observes financial revisions, the active UID and synchronization status. A stale grant in one profile cannot block revocation of another. `SyncGroup` watches personal ledger headers, membership pointers, grants and the corresponding shared headers. Membership monitoring continues when automatic financial sync is paused. Firestore uses memory-only caching. Cached snapshots cannot authorize membership changes. Room owns pending writes, while WorkManager provides a network-constrained retry.

1. Each ledger header records a generation, operation UUID, owner UID, format, row count and server timestamp. Children under `rows/{table}_{id}` carry the original IDs, immutable creation metadata and their last generation. Formats 1 and 2 remain readable. A new write uses format 3 for schedules, skips, plans and provenance. Ordinary entries keep the same wire fields. Install the updated clients when deploying format 3 rules. Earlier builds cannot bypass the new history requirements.
2. Every local edit advances the profile revision in a Room transaction. Transaction edits also append the full previous and new payloads to the journal. Zero is pending, positive generations are accepted server events, −1 denotes private history and −2 a superseded local edit. An offline edit followed by deletion or restoration keeps the intermediate states.
3. A [paged download](synchronization.md) uses independent saved cursors for the financial rows and journal. The first local copy has no visible ledger until validation and activation. Incremental loads use the last accepted generation. An existing copy and its pending edits stay usable. Offline posting edits can recover the baseline from their first before-images. When unrelated metadata also changed locally and no trustworthy baseline remains, reconcile from a full paged server snapshot.
4. The merge compares stable content fingerprints of individual rows to the accepted baseline. Older revision/time stamps remain readable during the upgrade. Audit-only changes to the profile header do not conflict with financial edits. Independent additions and edits merge by UUID. If two authors converge on the same values, the client adopts the server receipt and marks equivalent queued writes superseded. An offline edit followed by a revert still competes with another writer's different edit. Incompatible edits show the affected records for review. The decision rechecks both revisions and retains independent rows. Owners retain a private recovery copy. Shared members cannot fork the shared ledger to circumvent revocation.
5. An upload uses a Firestore transaction with a generation precondition and an idempotent operation ID saved in Room before sending. Initial owner-only inserts use at most four posting receipts on creation and five on later commits. Ordinary collaboration batches use at most three distinct transaction receipts per commit to stay within [Firestore rules access budgets](https://firebase.google.com/docs/firestore/security/rules-conditions#access_call_limits). A batch containing generated postings is limited to two transaction receipts. A further edit to the same entry waits for its prior receipt. Intermediate checkpoints remain pending. After a lost acknowledgement, the client recognizes the operation token on the header or confirms the intermediate generation from its own immutable receipts if the header has advanced. It checks the entry IDs and values before retiring queued changes.
6. Each transaction row has an immutable creator UID, separate from its payer. An older row without a creator is treated as owner-created for authorization. The app never fabricates an earlier history. `events/{operation}_{entry}` must match the pre-commit and post-commit data, the server time and the verified actor. Rules forbid client changes to historical events. The history viewer shows human-readable financial field differences, including retained currencies and quotes, even after the actor leaves.

### Large ledgers and interrupted synchronization

* `UploadPlan` computes a diff once, orders dependencies, queues multiple edits to one transaction in receipt order and limits each commit. It takes up to 64 metadata rows and separately limits skip batches to four or generated postings to two. The header and profile row are present in every commit. A retry verifies the receipt actor, operation, entry, generation and payload before acknowledging it. A server revert can advance revision counters without changing the content fingerprint.
* An initial multi-commit upload reserves header count `2147483647` until the last commit. Only the owner can stage the initial upload. Other devices wait for completion. The source keeps an incomplete acknowledgement and resumes from durable checkpoints. Keep the original installation and a manual backup until another device has verified the result. Loss of the source while staging requires recovery from a trusted copy. See [measured scale and quota costs](quality-history.md#capacity-and-release-assessment).
* `SyncDao` reads large fingerprint columns in 128 Ki-character slices inside a transaction to avoid Android cursor window failures. Intermediate acknowledgements append deltas and the final acknowledgement compacts the baseline. Progress projections omit large columns and must never replace a full binding. Room schema 9 preserves wire format 3.
* Room observers refresh attribution on journal writes even without a financial revision change. A missing view grant excludes a shared ledger from the visible workspace. Acknowledgements with unchanged financial data do not require rewriting every transaction.

See [development checks](development.md) for populated upgrades, cross-account exercises and authorization tests.
