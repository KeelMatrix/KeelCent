# Engineering review · 0.8.0

**Decision:** suitable for further private validation with controlled data. Hold production distribution until the scale and operational risks below are accepted or addressed. The review covers the two development APKs, Room schema 7 and sync format 3. No production provisioning, signing or distribution was attempted.

## Findings and corrections

| Severity | Reproduction or cause | Change and evidence |
| --- | --- | --- |
| High | A shared profile without VIEW could enter a Room projection. A waiting save or a conflict dialog could outlive the grant. A stale membership could prevent another revocation from being handled. | Require the current viewer, grant, profile and workspace for visibility and completion. Stop waiting on revoked writes. Isolate stale grants. See LedgerStoreTest, WorkspaceTest, SyncTest and the two-account device check. |
| High | Rules confused archival with deletion and accepted invalid financial tombstones. The new staging marker also needed authorization to prevent a completed ledger from being hidden. | Check archival fields independently and restrict initial staging and completion to the owner. Refuse re-staging a complete profile. Rule tests include maximum planned ordinary batches, invitation races, revocation and cross-user isolation. |
| High | A large initial upload could expose partial schedules. A receiver could post a date before its existing posting or skip arrived. Large metadata writes and whole checkpoint reads also exceeded safe practical sizes. | Wait for the final count, bound batches and read the checkpoint in slices. The interrupted restored-ledger test blocks generation on a second install. The scale test reopens a multi-megabyte baseline and attempt. |
| High | A lost response and a stale header could replace an in-flight operation token. Mismatched receipts or a remote edit followed by a revert could incorrectly advance or strand local revisions. | Refresh stale heads under the writer lock. Match immutable receipts to the attempted changes. Rebase revision counters and preserve independent rows. Exercise retries, rename during interruption, deletes, restores and a second writer. |
| Medium | Creator labels could stay stale after an acknowledgement without a financial revision change. Incremental downloads rewrote unrelated rows. | Observe journal changes. Apply changed children inside the snapshot transaction. A SQLite trigger rejects mass deletion and proves one edited transaction updates just one transaction row. |
| Medium | A partial cached week could hide the most recent eligible exchange-rate pair. Draft recreation could lose currency precision. Pasting at a UTF-16 boundary could split an emoji. | Compare eligible observations, preserve original and settlement scales and truncate on whole code points. Covered by RateTest and WorkspaceTest. |
| Medium | Masked management panels could show amounts. Large Russian text split labels and clipped expenses. Dialog launch errors needed a recovery path. | Gate sensitive panels, stack amounts and settings values, retain accessible navigation names, and show actionable document errors. Reviewed synthetic Samsung captures. |
| Hardening | Preview tooling exposed an activity in debug. Recent app previews could retain a prior workspace. Routine polling and repeated background enqueueing consumed resources. | Restrict PreviewActivity, suppress Android 13+ recent snapshots, observe network changes and schedule network work on revision gaps. No performance claim about battery life. |

## Financial and reliability evidence

* The independent reference suite checks 4,800 rational conversion cases with 0, 2, 3 and 4 decimal places, half-even rounding, negative balances and checked overflow including Trash. It reconciles a seeded 6,000-entry ledger against independent wallet and cash-book calculations, monthly Home and Reports totals, drill-downs, unresolved amounts and both transfer legs. Overlapping rollover plans are checked across 120 periods. Calendar checks include DST, leap years, long gaps and a skipped civil day.
* The migration suite opens populated databases from each prior Room schema 1–6. Remaining tests cover archives, saves, deletes and restoration, weekly cache failures, filtered exports, malformed or excessive backup input, duplicate receipts, rollback and restored attribution. [Money and synchronization](ledger.md) and [report definitions](reports.md) document the contracts.
* A two-store simulation uploaded 600 transactions in 200 successful commits with three lost responses and restarts. A fresh receiver got 600 receipts. A subsequent one-row change fetched just the profile and that row. A separate planner test with 50,000 postings and 700 additional accounts produced 16,677 batches. This is a local planning test. It did not issue 16,677 network requests.
* The rules suite uses a demo emulator. A live development check created one new synthetic profile, invited a second verified account, granted EXPORT, exported test data, revoked EXPORT, verified refusal and removed the fixture member. No user ledger served as a fixture. Development rules were compared to the tested source after deployment.
* Reviewed app and merged manifests, URI handling, exported components, private cache staging, logging and ignored files. The exported activities are the launcher and two Firebase authentication handlers. Service permissions and SDK receivers remain platform-managed. The app requests no broad storage grant. A pattern scan of reachable Git text and commit messages checked credential formats, private filenames, machine paths and Android log calls. No matches. Pattern matching cannot prove absence of all secrets or inspect arbitrary binary content.

## Performance

Matched, isolated JVM runs of LedgerScaleTest used the same synthetic 50,000-row Room database recipe, one warm-up and three timed iterations on each revision. Median milliseconds follow. The baseline was 0.7.0 with the same test copied into an isolated checkout.

| Operation | Before | After |
| --- | ---: | ---: |
| Load snapshot | 1,134 | 1,203 |
| Filter | 92 | 34 |
| Compute report | 28 | 38 |
| Save transaction with audit | 2,375 | 1,265 |
| Sum of JVM heap-pool high-water marks, MiB | 410 | 279 |

Save time fell about 47% in this sample. Read and report times rose slightly. The measurements include Robolectric and Room costs. Three observations are insufficient for reliable small differences. Pool peaks can occur at different times and are sensitive to earlier tests. Do not equate them to resident memory or compare them with device PSS. A complete suite run had a higher peak.

Samsung measurements used in-place development APKs. Each launch type was measured once per variant with Activity Manager reporting COLD, WARM and HOT. PSS was sampled three seconds after the cold launch. The prior version had cold/hot samples only.

| Variant | Prior cold / hot ms | Cold / warm / hot ms | Prior / current PSS KiB | APK bytes |
| --- | ---: | ---: | ---: | ---: |
| debug | 746 / 62 | 654 / 109 / 61 | 201,549 / 200,537 | 89,108,034 |
| debug2 | 795 / 64 | 689 / 107 / 55 | 197,795 / 196,478 | 88,657,110 |

The 50,000-row History exercise sampled 208 frames across five scroll actions. Median duration was 12.19 ms, p95 was 27.72 ms, 44 frames exceeded 16 ms and the reported Java heap was 53 MiB. The earlier exercise on the same milestone build before layout fixes measured 12.02 / 26.65 ms. This debug run includes input waits. Slow frames remain visible in the measurements. Financial writes still validate a full ledger. The large-data path needs release-device profiling before any latency guarantee.

## Firestore capacity and recovery

The [free allocation](https://firebase.google.com/docs/firestore/pricing) is shared by the project. The relevant daily allowances are 20,000 writes and 50,000 reads. A commit must respect the [request size limit](https://firebase.google.com/docs/firestore/quotas) and [rules access calls](https://firebase.google.com/docs/firestore/security/rules-conditions#access_call_limits). The client constrains metadata and receipt counts. The emulator accepted the largest ordinary planned combination of 64 metadata rows, two control rows and three transaction/receipt pairs. This verifies authorization and grouping. Encoded RPC bytes and backend-billed index and rule lookups were not measured.

For a fresh default profile with 18 metadata rows and 50,000 ordinary postings, an ideal first upload uses 16,667 commits. Each commit writes the header and profile. Each posting adds a row and an immutable receipt. This gives **133,352 writes** and at least seven daily write allocations if no other client uses them. There are 16,667 header lookups, 49,997 previous-entry lookups and 50,000 returned receipts before discovery, listeners, dependent reads, retries or other project traffic. These are code-based estimates.

**Large cloud migrations need a separate decision.** A fresh receiver of that example needs 50,019 rows and 50,000 receipts plus header checks. The current download validates a full snapshot before applying it. It cannot checkpoint a partial fetch across daily quota resets. A fresh cloud download at this size can repeatedly exhaust Spark. Keep these profiles local and use a [manual backup](portability.md) for independent transfer. Do not rely on cloud sync alone for a large migration. If support at that scale is required, validate resumable download staging and project capacity before use.

Foreground retries back off from 5 seconds to 5 minutes. A unique network-constrained worker starts after a 45-second delay with exponential retry. Connectivity changes replace repeated network polling. Initial upload checkpoints persist in Room. Losing the originating install before completion can leave the staging header inaccessible to other devices. Preserve the source and an independent verified backup until completion.

## Verification and reproduction

Both debug variants passed 187 host tests each, including 30 synchronization tests and six migration tests per variant. Android lint reported no errors and two update notices per variant. The local Firestore suite passed 25 tests. Use the [developer setup](development.md) and [agent test map](../AGENTS.md) to reproduce the builds. Host case durations below include fixture setup, assertions and cleanup. These figures measure the whole test case.

| Synthetic case | debug | debug2 |
| --- | ---: | ---: |
| Stream 50,000 postings to both export formats | 1.241 s | 1.619 s |
| Backup round trip with 50,000 entries and 50,000 events | 48.314 s | 42.497 s |

Upgraded WorkManager to 2.12.0, ZXing to 3.6.0 and the Play services coroutines adapter to 1.11.0. Removed the obsolete Room KTX dependency. Compose BOM 2026.12.00 failed both variants' AAR metadata checks against SDK 37.0 because its libraries required at least 37.1. Retained 2026.09.00. The 9.6.1 Gradle wrapper is the tested baseline. Lint also lists 9.9.4. A wrapper move should include the Android plugin and build tool compatibility checks. No lint warnings were suppressed.

### Independent build

A new single-branch checkout without hard links, local properties, signing files or Firebase client files built both APKs and ran eight RateTest and five WorkspaceTest cases. Both generated `CLOUD_CONFIGURED = false`, carried the expected variant IDs and version, and used the executable wrapper checked into Git. The machine supplied its existing SDK, JDK, Maven cache and Android debug signing environment. The test checks project independence on one host. It does not test an uncached installation on a different operating system.

Run `./gradlew :app:assembleDebug :app:assembleDebug2 :app:testDebugUnitTest --tests '*WorkspaceTest' --tests '*RateTest' --no-scan` from a fresh checkout before adding configuration. Comparing like-for-like offline builds, debug grew from 86,081,268 to 86,581,036 bytes and debug2 from 85,703,817 to 86,203,593 bytes. These APKs include the offline notices asset. The [licence inventory](licences.md) covers 201 distinct runtime module declarations across both builds. Recheck the release graph before distribution.

### Samsung checks

Use only test fixtures. Finish edits and close the app before starting instrumentation. Replace SERIAL and USER_ID using the [device instructions](development.md). Run one instrumentation at a time. The synthetic capture option stores test images in the app's private cache. Avoid whole-device captures, document listings, recipient lists and broad log dumps.

* Run `adb -s SERIAL shell am instrument --user USER_ID -w -e class io.github.keelmatrix.keelcent.ui.QualityScreensTest -e qualityScreens true -e capture true -e rows 50000 io.github.keelmatrix.keelcent.debug.test/androidx.test.runner.AndroidJUnitRunner`. Eleven synthetic views exercise entry, editing, Home, History, budgets, empty states, privacy and restricted settings, including Russian dark mode at 320 dp and 140% font scale.
* Run `adb -s SERIAL shell am instrument --user USER_ID -w -e class io.github.keelmatrix.keelcent.ui.FileScreenTest#systemDocuments -e systemDocuments true io.github.keelmatrix.keelcent.debug2.test/androidx.test.runner.AndroidJUnitRunner`. This opens and cancels the system create, open and send dialogs without choosing a destination or recipient. FileScreenTest's separate private URI path covers actual I/O. The report harness covers all five sections, drill-down and back, and Russian and English views.
* Run the [cross-APK procedure](development.md#9-verify-data-portability) to create a synthetic profile in debug and restore into debug2. The review verified identical bytes, balances, history, reporting, schedules and duplicate refusal on reopening. The Excel Power Query and LibreOffice checks used both delimiters and the same two-row synthetic export recipe. See [CSV settings](exports.md).
* Use `adb -s SERIAL shell am instrument --user USER_ID -w -e class io.github.keelmatrix.keelcent.portability.InterruptedRestoreTest -e interruption stage -e fixture FIXTURE io.github.keelmatrix.keelcent.debug2.test/androidx.test.runner.AndroidJUnitRunner` with a fresh FIXTURE matching `M9-[0-9a-f]{16}`. Wait for `M9_UNCOMMITTED` in that terminal, then run `adb -s SERIAL shell am force-stop --user USER_ID io.github.keelmatrix.keelcent.debug2` in another terminal within 90 seconds. A process-crash result is expected at this stage. Repeat the first command with `verify` instead of `stage`, using the same name. Require one passing test. Use fresh fixtures for `portability.InterruptedBackupTest` and `cloud.InterruptedSyncTest` in the same package prefix. Each verifier removes only its own test database.
* After process termination, backup staging left no private part file or destination and a retry could be read. Restore rolled back both receipt and profile, then succeeded once. The simulated remote committed before the client died. Two sync attempts on reopening retained one posting and one immutable receipt. This is a physical Room recovery check with a controlled simulated server.
* The two signed-in development installs retained their sessions, a named legacy 0.2.0 test profile remained intact after upgrade and a separate database checked offline amounts. The rate check retrieved a fixed public historical table, reopened the isolated cache offline and preserved a cross-rate through a simulated network failure. The tests never needed an actual financial profile.

### Acceptance and remaining uncertainty

1. Use a disposable local profile. Record a fractional-currency transfer, a negative balance and a dated expense. Compare Home, History, Reports and a filtered export. Confirm masking, large text, keyboard navigation and TalkBack focus in both languages and themes.
2. Use local storage in the real document picker. Save a synthetic backup, cancel a second save, restore the first in the other variant and compare reports and future occurrences. Select only a trusted test recipient when checking read access. Revoke EXPORT on a disposable membership, refresh and verify refusal.
3. Before any wider use, check long-duration battery cost, low-memory hardware, release frame pacing, remaining keyboard and assistive-technology paths, physical network changes and prolonged offline use. Test migration against a separately provisioned project and review SDK distribution terms. No production resources or separate Firebase project were created for this review.

The native dialog checks establish launch and cancellation. They do not establish the behavior of every document provider or a real recipient. A process killed while an external provider is already writing may leave a truncated document. Restore validates the complete archive before changing Room. Keep the previous backup until the new one has been verified. Revocation takes effect on a disconnected device when it reconnects. Shared export needs current server authorization, but previously delivered plaintext cannot be recalled.
