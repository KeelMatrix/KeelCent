# The ledger and cloud synchronization

Each Android variant has its own private Room database, `keelcent.db`. Room is the source of truth for the interface and for offline writes. Android backup excludes the database. A signed-in user can sync selected profiles through Firestore. Use synthetic records when testing or sharing diagnostics.

## Read and write paths

Compose sends typed changes through `KeelViewModel` and `LedgerRepository`. `LedgerStore` reads the latest visible profile in a Room transaction, checks the expected revision and calls `Profile.applyChange`. `Finance` validates the complete result before the store writes the affected rows. A failed write rolls back. Domain logic is independent of Android, currency formatting and Firebase.

Every committed edit advances the profile revision. The Room flow observes `profiles` and `bindings`, rereads changed profiles consistently and reuses unchanged snapshots. The ViewModel replaces the visible collection when the authenticated identity changes. Preserve the revision check for every new writer.

## Room schema and upgrades

The exported schemas define the exact columns, indices and foreign keys. Keep every export in Git. Register and test each migration in `KeelDatabase` without destructive fallback.

| Upgrade | Effect |
| --- | --- |
| [1](../app/schemas/io.github.keelmatrix.keelcent.storage.KeelDatabase/1.json) → [2](../app/schemas/io.github.keelmatrix.keelcent.storage.KeelDatabase/2.json) | Adds an index on profile, local day, time and transaction ID. The earlier 0.1.0 demo had no persistent ledger. |
| 2 → [3](../app/schemas/io.github.keelmatrix.keelcent.storage.KeelDatabase/3.json) | Adds `scale` to profiles, accounts, entries and budgets. Backfills JPY with 0, KWD with 3 and the other legacy currencies with 2. Adds empty `entries.quotes`. Existing amounts, currencies and IDs stay intact. |
| 3 → [4](../app/schemas/io.github.keelmatrix.keelcent.storage.KeelDatabase/4.json) | Adds an empty `bindings` table with a profile foreign key and UID index. Existing profiles remain device-local. Upgrading and signing in leave them unlinked. |

| Table | Contents |
| --- | --- |
| `identities`, `local_actor` | Stable local actor IDs, optional unique Firebase UID association and the device actor reference |
| `profiles` | Local owner identity, name, reporting currency and scale, revision and recoverable deletion |
| `members` | Payers and optional local identity links within a profile |
| `accounts` | Opening amount, currency and scale, archive time |
| `categories` | Expense or income type, names, symbol, colour, optional parent and archive time |
| `entries` | Original amount, currency, scale, historical conversions, kind, account, optional destination and category, payer, local date, time, zone and note |
| `budgets` | A monthly limit with its own currency and scale per parent expense category |
| `favorites` | Ordered category shortcuts |
| `bindings` | Local access scope and synchronization state for each user-bound profile |

Financial rows have UUIDs and audit metadata for creation, modification, revision and optional deletion. The actor records who made a change. The payer records whom the transaction concerns. Composite foreign keys pair the profile ID with referenced account, member or category IDs. SQLite rejects cross-profile references. Local day and nanoseconds since midnight preserve the chosen wall time. Reports group by local day even if the device changes zones. Audit timestamps use UTC epoch milliseconds.

## Money and balances

* `MoneyUnit` uses the ISO 4217 List One monetary codes with defined minor units. Keep the registry current when updating the app. Store a signed 64-bit integer in minor units together with its code and scale. Input allows up to twelve whole digits and rejects excess precision. Checked totals guard against overflow per currency, including restorable entries.
* USD is the initial default. Changing the profile preference selects a default and reporting currency. It leaves existing accounts, budgets, transactions and conversions intact. An account has a fixed unit and a signed opening balance. A confirmed opening correction affects its full history.
* An entry has one original positive amount in any currency. `Entry.amountIn(unit)` returns that amount for the original unit, a recorded quote for a specified target, or `null` for an unresolved conversion. A quote stores either an explicitly entered converted amount or the result of a manual rate. The rate is target major units per original major unit. `Quote.fromRate` multiplies in decimal and rounds once to the target precision using ties to even. It retains the decimal rate. A direct amount needs no inferred rate.
* `entries.quotes` stores target records ordered by code, separated by semicolons, each in `code:scale:minor:rate` format. A blank rate indicates a direct amount. The entry and its quotes share one revision and travel together.
* Income adds to its wallet and expenses subtract in the wallet's unit. A transfer is a single entry between distinct accounts, with no stored category. Each leg uses the amount for that wallet's unit. Different units can have independent amounts, including when neither is the original denomination. Same-unit legs use the same amount. Transfers never count as income or spending.
* A missing conversion leaves that posting unresolved. A known transfer leg still contributes to its wallet. Balances group wallets by unit. Reports and budgets include only amounts available in the requested unit and mark incomplete results. Enter the missing conversion on the original transaction to complete the total. No current rate is applied retroactively.

## History, budgets and archives

Subcategories have the same type as their parent. Type and parent stay fixed after creation. Spending, history drill-downs and budgets count direct entries and each child once. A limit repeats monthly until edited. Zero disables it. Limits are grouped by their own units. Spending without a budget still counts toward reported expenses.

Archiving hides an account, payer or category from new entries. The last active account, owner and last active parent of each type stay available. Clear an active limit before archiving its category. Archiving a parent hides its children. Archived balances and historical entries remain visible.

Editing retains the transaction ID. Duplicating creates an independent entry. Deleted transactions remain in Trash and drop out of totals. Restoration can retain archived references. Deleted profiles keep their child rows for restoration. The app reserves deleted profile names to avoid local restore collisions.

## Identity and access

`CloudAuth` uses Android Credential Manager and a Google ID token. Firebase Authentication handles persisted sessions and token renewal. Signing out clears the credential session and hides that user's profiles. It preserves pending changes for the same UID's return. `SyncDao.visible` and `LedgerStore` enforce the following scopes.

| Binding | Visibility | Upload |
| --- | --- | --- |
| Absent | Device-local, usable only while signed out. A signed-in user can explicitly open the local move dialog | Never automatic |
| UID, `linked = false` | Only that signed-in user, including new profiles created while signed in and conflict recovery copies | Local until explicitly associated |
| UID, `linked = true` | Only the matching signed-in user | Eligible for synchronization |

Moving a device profile to the selected Google account is a separate, offline-capable action. It checks the revision and creates an unlinked binding in place. The move retains the UUID and does not upload data. Enabling synchronization on a private profile checks the current administrator grant, UID and profile revision before updating its binding. The initial upload includes its history, archived rows and Trash. The developer provisions `instance/administrator` through a trusted administrative path. The [rules](../firestore.rules) require a verified Google sign-in, an exact match between the authenticated UID and the user path, and a matching Google subject for ledger creation. Existing owners can update their ledgers. An administrator cannot read another UID's financial records through the client. Payer, actor and local owner fields grant no cloud access.

## Synchronization protocol

`CloudSession` observes linked Room revisions and server ledger headers for the current user. Firestore uses an in-memory cache. `FirestoreRemote` ignores cached and pending snapshots when deciding which revision to accept. Manual sync fetches fresh headers. Automatic retries use backoff. While automatic sync is enabled, `LedgerWorker` supplies a network-constrained WorkManager retry for pending edits.

1. Each `users/{uid}/ledgers/{profileId}` header contains `ownerId`, format, generation, operation UUID, server update timestamp and live row count. Child documents under `rows/{table}_{id}` carry kind, row UUID, generation, operation, removal flag and flat row data. `RowCodec` maps the seven financial tables. Identity mappings, device actor and bindings stay local.
2. A linked profile is pending when its revision differs from `bindings.acknowledged`. `SyncEngine` compares per-row revision and update stamps against those accepted at the last generation. It persists the pending operation token, attempted revision and attempted stamps before uploading. The first upload includes all records. Subsequent uploads include the profile row and changes.
3. A Firestore transaction checks the base generation and commits the next header plus rows atomically. Rules require matching operation and generation and prohibit standalone row writes and client hard deletes. Recoverable deletions remain full rows with `deletedAt`. A row removed during reconciliation uses an empty payload with `removed = true`.
4. The client acknowledges only the attempted revision. If the server committed but the app stopped before acknowledgement, the pending token identifies the accepted operation on retry. Newer local edits stay pending.
5. First download fetches a complete ledger. A clean update queries `generation > lastAcceptedGeneration`, merges changed rows and checks the header again. The engine verifies counts, identities, references and financial invariants, then installs the snapshot and checkpoint in a single Room transaction. A stale local revision or invalid snapshot prevents partial installation.
6. Pending local edits plus a newer server generation produce a profile-level conflict. The engine reads the full remote version and records `conflictAt`. Resolution rechecks both versions and saves the unchosen profile as a separate private offline copy with fresh IDs and remapped references. Keeping the local version queues its rewrite. Keeping the cloud version installs it locally. Neither choice automatically uploads the recovery copy.

See [development checks](development.md) for populated database upgrades, two-database synchronization tests, authorization tests and physical-device exercises.
