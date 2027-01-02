# KeelCent architecture

KeelCent is a single Android app module. A local profile works without a Google account. The interface reads accepted Room data for both local and synchronized profiles, so the same calculations work offline.

## Follow a transaction

```mermaid
flowchart TD
    UI["Compose screens"] -->|User action| VM["KeelViewModel"]
    VM -->|Typed change| Store["LedgerStore"]
    Store -->|Validate| Domain["Kotlin financial model"]
    Store -->|Atomic write| DB[("Room")]
    DB -->|Observed snapshots| VM
    VM -->|UI state| UI
    DB <-->|Pending changes and accepted updates| Sync["SyncEngine"]
    Sync <-->|Authorized operations| Cloud["Cloud Firestore"]
    Auth["Firebase Authentication"] -->|Identity| Sync
```

1. For income and expenses, selecting a currency suggests a matching wallet. Selecting a wallet sets the amount currency unless the user chooses independent entry. The editor keeps the draft until Save. The ViewModel submits a typed change for the active workspace.
2. The store checks the current profile revision, permissions and financial invariants inside a Room transaction. It writes the affected records, advances the revision and records applicable history and pending work together.
3. Room emits the accepted state. Home, History, Reports and budgets read the ledger with shared financial calculations. Original amounts remain available by currency. Home and Reports can calculate read-only estimates without changing the ledger.
4. A missing rate on a local posting can enqueue a [rate request](exchange-rates.md). The app fetches public tables outside the database transaction. It rechecks the session, grant and posting revision before saving an estimate as a journaled edit.
5. For a linked profile, background and foreground synchronization exchange changes with Firestore. A network failure leaves the accepted local transaction available.

## Identity and data boundaries

| Concept | Responsibility |
| --- | --- |
| Signed-out workspace | Local profiles on this installation. Moving one to a signed-in account is an explicit local action. |
| Authenticated user | Google identity used for a private workspace and server authorization. A separate confirmation links a profile to the cloud. |
| Instance administrator | Can delegate profile creation. Administrative status alone grants no financial read access through the app. |
| Profile owner and participants | The owner controls membership. Firestore rules enforce each participant’s effective grant. Joined profiles use a separate Room cache per authenticated participant. |
| Payer and recorder | A payer describes who paid. The recorder identifies who created an entry. Linking a payer does not grant access. |

The [Firestore rules](../firestore.rules) are the server boundary. A revoked user may remain offline until the next connection. Confirmed revocation blocks the local shared view and preserves rejected edits separately. See [privacy and retention](../PRIVACY.md).

## Interrupted synchronization

```mermaid
flowchart LR
    Read["Read bounded page"] --> Stage["Commit page and cursor together"]
    Stage -->|More pages| Read
    Stage -->|Caught up| Check["Validate records, history and access"]
    Check -->|Valid| Activate["Activate in one Room transaction"]
    Check -->|Interrupted or invalid| Keep["Keep prior accepted snapshot"]
```

Financial records and history have separate cursors. Staged pages never feed totals, reports or backups. A resume continues from durable checkpoints and accounts for changes made during the download. Uploads use revision checks and operation identifiers to recover from lost acknowledgements. Independent edits merge by record. Competing edits require review. See [sync and recovery](synchronization.md).

## Where to work

Start in [the Kotlin source directory](../app/src/main/java/io/github/keelmatrix/keelcent).

| Area | Entry points | Important behavior |
| --- | --- | --- |
| Screens and state | `MainActivity.kt`, `KeelViewModel.kt`, `ui/` | Keep profile selection, locale, masking and editor state separate from financial records. |
| Financial calculations | `data/Ledger.kt`, `data/MoneyUnit.kt`, `data/Finance.kt` | Preserve original minor units, scale and stored settlements. See [ledger invariants](ledger.md) and [report definitions](reports.md). |
| Persistence | `storage/KeelDatabase.kt`, `LedgerStore.kt`, `Journal.kt` | Keep migrations reproducible with [committed schemas](../app/schemas). Never discard data to resolve an upgrade. |
| Sharing and sync | `cloud/Collaboration.kt`, `SyncEngine.kt`, `DownloadEngine.kt`, `RecordMerge.kt` | Validate identity and relationships before exposing records. |
| Scheduled work | `data/Recurrence.kt`, `storage/RecurringWorker.kt`, `rates/RateWorker.kt` | Reconcile missed dates using stable occurrence IDs. [Rate refresh](exchange-rates.md) never rewrites saved settlements. |
| Portable data | `portability/`, `ui/FileCenter.kt` | Use Android document grants. [Exports](exports.md) follow the selected scope. [Restoration](backup-format.md) creates a new local profile atomically. |

Use the [developer checks](development.md#continuous-integration) for both offline builds and the rules emulator. Keep physical tests isolated from personal records.
