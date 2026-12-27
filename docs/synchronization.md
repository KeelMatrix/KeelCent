# Synchronization, recovery and free-tier capacity

Version 0.8.1 keeps [Room](ledger.md) authoritative. Firestore format 3, the authenticated identity boundary and the existing rules and indexes remain in effect. Each installation uses its own durable checkpoints. Keep a [manual backup](portability.md) before a large move.

## What the user sees

* Open the cloud controls in Settings or from the profile screen. During a first download, progress shows staged financial rows and history events separately. The header provides the financial row count. It cannot predict history size, future edits or remaining project capacity. Incremental transfers therefore show counts without a percentage. Privacy masking hides the counts.
* Keep using a previously accepted ledger while updates arrive. New profiles appear only after validation. If the owner is still uploading a profile for the first time, other devices wait for the completed header. Keep the source installation available until upload succeeds.
* Stop the current sync to pause automatic work. Saved pages and offline edits remain intact. Resume automatic sync or continue manually. Signing out hides that workspace. Confirmed loss of membership discards unactivated pages and blocks access to the prior cache. A disconnected device learns about remote revocation after reconnecting.
* A capacity message means the service reported resource exhaustion. The next automatic attempt is shown in device time when automatic sync is on. Continue recording locally. Use the explicit capacity check to retry sooner after a temporary throttle. The message cannot tell which client consumed the allocation, or how much remains.
* Owner exports always describe a local snapshot. An outstanding download marks sync incomplete. Shared exports require a current server permission check and a complete local state. A backup restored into a separate profile starts a new independent ledger. It cannot continue a partially staged cloud transfer.

## Download protocol

1. Resolve the current owner or member route using the authenticated UID. Confirmed listener snapshots provide initial discovery. Explicit refresh and recovery can fetch headers directly. Session changes invalidate in-flight work. WorkManager checks unbound stages too, including profiles that have no financial row yet.
2. Capture the target generation, operation ID, expected financial count, owner, grant version and start generations. Fetch rows and events independently with server-only queries. The bounds are `generation > since` and `generation <= target`, ordered by generation then ascending document ID. A [query cursor](https://firebase.google.com/docs/firestore/query-data/query-cursors) stores both last field values and resumes with `startAfter`. The app requests at most 250 documents per page, uses no offsets and never needs to refetch a boundary document. A completely full last page may require one empty query.
3. Check the response and write every page with its cursor and progress in one Room transaction. A failed request or uncommitted page can be retried. An accepted page is already durable. Keys include UID, profile and the row or event ID. A row changed in a later generation replaces its staged value. Immutable receipt IDs cannot be inserted twice. Staging has no observer path into financial totals, upcoming transactions or file exports.
4. Re-read the header after both streams finish. For a shared profile recheck the exact current membership and header together. If a writer advanced the generation, retain the completed pages and fetch only the later interval. A document that changed while the first interval was being read now belongs to a later interval, even if it moved past an old cursor. Continue until the header is stable. A new commit after this check will be observed on the next sync.
5. Decode SQL pages to typed records. Check identifiers, counts, money, references, historical attribution and ledger invariants. For an incremental pull, overlay the changes on the accepted baseline. Locally queued posting edits use their earliest before-images when those match the accepted fingerprints. A changed local metadata record without a trustworthy baseline calls for a full paged comparison. Reuse staged conflict data on review. Keep both edits pending until a genuine conflict is resolved.
6. Inside one transaction recheck the binding, local revision, current session and persisted checkpoint. Publish receipts in generation order. During conflict resolution, server receipts precede any locally rebased event. Check event references against the installed result. Advance the accepted generation and history cursor and consume the stage only on success. Rollback leaves the previous ledger available. A revoked checkpoint cannot authorize installation. SQLite foreign keys remove only the associated stage pages.

A long transfer needs space for staged rows and history alongside the old and new local state, SQLite's journal and indexes. Keep the app installed and do not clear its data. Storage failure or a bad payload cannot partially replace an accepted ledger. Recover storage or correct the source and retry. If the original first uploader is lost before completion, the incomplete cloud copy is insufficient for recovery. Restore an independent verified backup instead.

## Conflicts between otherwise valid edits

Archiving different wallets can leave no active account in the merged profile. The same issue can affect the last active root categories of an income or expense group. KeelCent presents the competing archives together. Unrelated postings remain separate from that decision. Open the conflict, compare the two versions and choose the one with the account and category you want to keep active. Wait for synchronization to finish. Entries already assigned to archived records keep their original references.

Two devices can create distinct accounts, payers or sibling categories with matching names. Selecting one version could lose a new reference. The conflict dialog identifies the two records instead. Rename one from Settings, then synchronize again. Ask an authorized member to rename the other record if necessary. If more than one pair conflicts, resolve each in turn. The original identifiers and pending edits remain intact.

If a recurring occurrence was already posted or skipped by another installation, keep that result. Enter any correction separately. For ordinary competing edits, review the conflicting records before confirming. An owner retains the other version in a local recovery copy. A member can review unsent transaction edits in history while access remains active. If access has been withdrawn, contact the profile owner. Retrying a blocked copy cannot restore permission.

The [two-account checks](quality.md#targeted-follow-up-on-081) cover both competing archive decisions, all three name collisions, interrupted transfers and withdrawal of membership with an unsent posting.

## Writes and retries

* The writer freezes one local revision and orders its dependencies. An initial owner upload uses at most four fresh ordinary postings when creating a ledger, then five per continuation batch. Existing ordinary, generated and skip paths retain limits of three, two and four respectively. Metadata is bounded to 64 rows. The profile and header still advance in every commit. The same entry cannot consume two revisions in a single batch.
* Every posting still has its own immutable receipt. An initial insert declares a null before-image, which the rules reject for an existing ID. The newly successful transaction reads one receipt to verify the exact operation, actor, entry, submitted payload and server timestamp. The other inserts retain their own IDs and payloads and the [common transaction timestamp](https://firebase.google.com/docs/firestore/manage-data/add-data). Unknown outcomes and replayed operations fetch authoritative receipts. Edits retain server before-images. No client clock supplies a receipt time.
* Room stores the pending token before network I/O. Small accepted fingerprint batches are appended to `binding_deltas` and folded into the binding after completion. Restart reads the compact base and subsequent deltas in generation order. Unchanged accepted rows reuse their fingerprints on incremental downloads. Financial data remains exact even if a worker or listener presents an older header.
* A connection failure uses normal network recovery and backoff. Permission failures do not trigger a quota delay. Firestore `RESOURCE_EXHAUSTED` parks further financial requests for the installation across identities. The stored retry deadline is 00:10 on the next Pacific calendar day. This is a conservative scheduling choice because daily allowances reset around Pacific midnight and some service throttles are shorter. A surviving membership listener can still remove access when reads are available. If it also receives a refusal, reopening the app does not restart the loop during the delay. A network-constrained worker and foreground observers provide retry opportunities. Android can defer background execution.

## Planning capacity

The [Firestore free quota and charging rules](https://firebase.google.com/docs/firestore/pricing) give a project one eligible free database, 50,000 reads/day, 20,000 writes/day, 20,000 deletes/day, 1 GiB of stored data and 10 GiB/month outbound. Check the console for your project. The app has no authoritative remaining-quota counter. Other installations, retries, listeners, queries that return no records, [dependent rules checks](https://firebase.google.com/docs/firestore/security/rules-conditions#access_call_limits) and index reads also consume capacity. Unsubscribing and reconnecting can incur new reads. With a generation range and explicit document-ID ordering, budget for index entries in batches of up to 1,000 per query. A cursor avoids paying for skipped offsets.

### Everyday use

A single independently posted ordinary transaction on an existing ledger writes four documents (header, profile, posting and receipt). The uploader explicitly reads the header, a previous posting or miss and one receipt. An up-to-date second device needs the changed profile and posting, the receipt and a final header check. A shared route also rechecks its grant. Header listeners observe changes. For **20 individually synchronized postings per day** and one profile, allow roughly 80 writes and 60 direct uploader reads before listeners. A second shared installation adds about 100 direct document reads plus listener, index and rules overhead. A practical planning allowance is several hundred reads daily in this example, assuming stable connectivity. This is an estimate for ordinary posting activity, not a project-wide ceiling.

At 20 new postings a day, ten years is about 73,000 postings. If the average stored posting, receipt, names and indexes together occupied 4 KiB, that would use about 285 MiB. At 12 KiB it would use about 855 MiB. Those sizes are illustrative inputs. Notes, revisions, conversions, multiple profiles and indexes can materially increase storage. Unlike daily reads, **storage does not reset at midnight**. Never delete audit history to meet a quota. Monitor the actual storage graph, maintain verified local backups and reassess before capacity is exhausted.

### Large initial upload

The table models 50,000 ordinary transactions, 18 default metadata rows and no concurrent edits, retries or generated entries. Both protocols retain the profile revision document and the ledger header in every commit. The new planner counts are asserted by FreshCommitTest. Request consumption is derived from the code, not measured production billing.

| Cost | 0.8.0 | 0.8.1 |
| --- | ---: | ---: |
| Successful write transactions | 16,667 | 10,001 |
| Posting and history writes | 100,000 | 100,000 |
| All writes including headers and metadata | 133,352 | 120,020 |
| Explicit attempted document reads on the uploader | 116,664 | 20,002 |
| Minimum daily write allocations | 7 | 7 |

The new writer sends four fresh entries first and five thereafter. It removes 6,666 commits and 13,332 writes. The estimated direct read reduction is about 83%, before rules, index, discovery, listener and retry overhead. Server-side rule checks can dominate charged reads during a bulk upload. A lower bound of seven daily write windows does not promise completion in seven days. The tested [rules](../firestore.rules) continue to enforce permissions and immutable history. Existing generation indexes suffice. No Firestore deployment is required for this version.

### Large initial download

A default ledger of 50,000 ordinary postings contains 50,019 live rows and at least 50,000 immutable receipts. That is 100,019 document results before any overhead, at least three daily read allocations on an otherwise idle project. At 250 results per page, this particular shape takes 201 row queries and 201 receipt queries including the final empty receipt query. Real history includes prior edits, deletions and restorations. The pages prevent repeated full pulls and allow progress on subsequent days. They do not reduce the number of authoritative records required for a first copy.

With 40,000 results/day available after other use and overhead, 100,019 results need three windows. With 20,000/day available, they need six. These estimates assume a stable source, adequate storage and no repeated failures. If the owner is still uploading, recovery on another installation starts only when the initial header is complete. New edits can extend recovery. The [quality report](quality.md) separates the simulated capacity exercise from real device checks.
