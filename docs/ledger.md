# Offline ledger

KeelCent 0.2.0 stores each application variant's ledger in its private Room database, `keelcent.db`. Android backup rules exclude the database. The two development builds use independent application IDs. Neither requires a network permission. A developer build is debuggable. Use synthetic records when sharing test output.

## Read and write paths

Compose sends actions to `KeelViewModel`. The ViewModel owns selection, load status and interface preferences. `LedgerRepository` accepts typed changes. `Finance` and `Profile.applyChange` contain Android-independent validation and calculation rules. `LedgerStore` reads the latest profile inside a Room transaction, checks its revision, applies the change, validates the result and updates the affected rows together. Failure rolls back the write. The UI reports an error without logging personal values.

Every committed change advances the profile revision. A Room invalidation flow rereads changed profiles in a consistent transaction and reuses unchanged snapshots. A StateFlow supplies the ViewModel. Keep the revision invariant when introducing new writers. A future remote reconciliation path should write through this boundary. Local revision counters alone cannot resolve concurrent edits on disconnected devices.

## Schema

The definitive column definitions, foreign keys and indices are in [schema 2](../app/schemas/io.github.keelmatrix.keelcent.storage.KeelDatabase/2.json).

| Table | Role |
| --- | --- |
| `identities` | Stable actor IDs with a nullable, unique future authentication association |
| `local_actor` | Device-local reference to the current actor |
| `profiles` | Owner, name, currency, revision and recoverable deletion |
| `members` | Payer names and optional identity links scoped to a profile |
| `accounts` | Opening amount, currency and archive time |
| `categories` | Expense or income type, names, symbol, colour, optional parent and archive time |
| `entries` | Original amount and currency, kind, account, optional destination, optional category, payer, date, time, zone and note |
| `budgets` | One monthly spending limit per parent expense category |
| `favorites` | Ordered category shortcuts within a profile |

Financial records have independently generated UUIDs and audit metadata for creation, modification, revision and optional deletion. Actor IDs identify who made a change. Payer IDs identify which local participant the transaction concerns. A named participant has no sign-in privileges. Ownership can later be linked to an authenticated identity while preserving record IDs. The device actor is local configuration.

Composite foreign keys pair the profile ID with referenced account, member or category IDs. Cross-profile references fail in SQLite. Local date and nanoseconds since midnight preserve the user's chosen wall time. The entry keeps its original zone ID. Reporting groups by that local date even after a time-zone change. Audit times are UTC epoch milliseconds.

## Financial invariants

* Each profile has one currency. New profiles default to USD. KZT, EUR, RUB, GBP, CNY, JPY, CHF, CAD, AUD, TRY, AED and KWD are also supported. JPY uses zero fraction digits, KWD three and the remaining currencies two. Store signed 64-bit integer minor units, with up to twelve whole digits per input. Reject excess precision. Checked arithmetic prevents wrapping.
* Currency is locked while any transaction exists, including Trash, or any opening balance or active monthly limit is nonzero. The default currency preference affects subsequent setup only. No conversion is performed.
* Opening balances may be negative. A confirmed opening correction changes the starting point of the entire account history. Income adds to the balance and expenses subtract. Transfers move a positive amount between two distinct accounts in one row. A transfer has no stored category and never contributes to spending or income.
* Subcategories have the same type as their parent. Type and parent remain fixed after creation. Parent totals count direct entries and children once. History drill-downs use the same membership rule. A monthly limit repeats across months until edited. Zero disables it. Unbudgeted spending counts toward the overall spending total.
* Archive hides an account, payer or category from new entries. The last active account, owner and last active parent of each type stay available. Clear an active limit before archiving its category. Archiving a parent hides its children. Archived balances stay in the total and historical entries remain visible.
* Editing retains the original transaction ID. Duplicating creates an independent entry. Deleted entries remain in Trash indefinitely and drop out of reports. Restoration can retain archived references. Deleted profiles preserve all child rows and can be restored from setup or profile management. The app reserves their names to avoid restore collisions.

## Migration and testing

Version 0.1.0 had no financial database. Its sample ledgers are never imported. Version 1 of the Room schema establishes the relational ledger. Migration 1 to 2 adds the chronological index on profile, day, time and ID. Keep both exports under version control. Register each further migration in `KeelDatabase`, test with populated older schemas and check both variants. There is no destructive migration fallback.

See [development checks](development.md) for host and physical verification. The Room integration tests use disposable file-backed SQLite databases. The migration test creates an older populated database from its committed schema, opens it through the application migration path and verifies the original KWD amount, balance, note and payer.
