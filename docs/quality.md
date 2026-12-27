# Release verification · 1.0.0

**The signed 1.0.0 build passed the owner-device checks for a controlled private rollout.** Preserve the original installations and backups. Complete the signing-key backup before handing out the APK.

### What passed

- Both development variants and the non-debuggable release compiled at version 1.0.0 (11). Each ran 223 host tests in 32 suites, including seven populated Room migrations. These are the same test cases across three builds. Lint reported zero errors. The development reports mention Gradle and the Compose BOM and the release report mentions the BOM. No dependency changes were needed.
- All 28 authorization cases passed in the local Firestore emulator. A separate billing-free project has an independent Android client, Google-only authentication, matching web and Android OAuth clients, both release certificate fingerprints and the owner-verified administrator marker. The Frankfurt Standard Native default database matched the exact repository rules, all field exemptions and the ready invitations index. An anonymous administrator read was denied. No real quota stress or public distribution was performed.
- A clean checkout rejected a missing project pin, missing release file and development project mismatch. With a synthetic debug client, the second development build used offline resources. Removing that client without cleaning produced an offline debug APK without stale cloud resources.
- The 66,017,789-byte release APK passed signature, alignment, manifest and [notice checks](licences.md#before-private-distribution). It has a single v3 signer distinct from the development key. A separate signing run reproduced the file exactly. A password-protected test copy signed a challenge verified against the original certificate. An independent, offline owner backup still needs confirmation.
- The installed APK matched the local SHA-256. The release process started and Firebase initialization succeeded with the screen locked. The existing development APK created and reread a synthetic backup in an isolated test database. A separate host check ran the release code against those exact bytes in a new Room database. It verified the independent binding, regenerated IDs, creator separation, duplicate detection, no repeated scheduled postings, USD 228.50 and EUR 13.25, KWD precision, historical conversions, budgets, archives, five active transactions and ten historical events. It reopened the database before comparing results. The host check used a temporary fixture outside the repository.

### Signed release on the Samsung Galaxy S24 Ultra

The signed production APK was exercised on a Galaxy S24 Ultra beside the original development installations. Google sign-in matched the independently verified project owner. The app displayed **Instance administrator** and retained the session across a cold start. Two Android activity launches after a process stop took 187 ms on the empty workspace and 181 ms offline with the fixture (ADB TotalTime, single observations, excluding synchronization time).

- Restored a complete synthetic development backup through Android DocumentsUI. Production had zero cloud ledgers both before and after local restore. Verified Home in Russian dark and English light, then restored system preferences. Opened bundled notices, refreshed Frankfurter rates, checked budget utilization and the completed monthly schedule.
- Saved an all-time report CSV and a new full backup through the same document provider. All five unique CSV rows matched the restored originals in minor units, scales, currencies, accounts and payers, including KWD 1.250. Both backup digests, eleven sections, remapped relationships, archived account, one recoverable deletion, ten events, three budget versions, recurring schedule and skip matched. Independent balances agreed with Home. Reports showed income USD 50.25, estimated expenses USD 11.75 and estimated net USD 38.50.
- Explicit linking created one cloud ledger of 35 rows and six initial entry receipts, with no participants. Imported private history stays local as [documented](migration.md). A reserved test address lacked profile-creation access. The app generated an invitation and QR code, then revoked it. An independent read confirmed revocation. No code was sent and no access granted.
- With Wi-Fi and mobile data off and no active Android network, a USD 1.00 expense reduced the USD balance to 227.50. Both applicable budgets showed the new dollar spent. This survived a process stop and cold restart while the cloud counts were unchanged. After reconnection the app synchronized automatically. Independent inspection confirmed one additional expense in USD under the owner, one new receipt, no duplication and no conflicts.
- Reinstalling the byte-identical signed APK over itself succeeded. The session, administrator status, balances and synchronized state persisted. Cold launch took 203 ms. This tests same-version replacement. A future higher-version APK has yet to be tested. A hot return took 48 ms and Android recorded no release crash or ANR exits. The synthetic profile was moved to recoverable Deleted profiles. Its deletion marker and revoked invitation were confirmed remotely. Three QA documents were removed from the phone after hash verification.

### Private distribution checks

The owner confirmed **External** and **In production** in Google Auth Platform. This concerns Google sign-in. Financial access remains subject to Firestore rules. The APK has not been published or sent to anyone. Before distribution, secure an independent offline copy of the signing key and keep the recovery passphrase separately.

The live checks covered owner access, denial of creation rights for the test address, invitation creation and revocation. Acceptance and restricted-member operations with a second Google account on this exact release remain unverified outside the rules emulator. Confirm them with the first trusted invitee on an isolated profile before sharing financial records. The 0.8.1 results below describe a previous build. See [private scope](private-install.md), [migration](migration.md) and [release operations](release.md).

## Engineering review · 0.8.1 (historical)

**Decision:** the initial download can now span capacity resets. Controlled testing can continue on Spark. Production remains on hold. This review supersedes the large-download assessment in the historical 0.8.0 section below.

## Targeted follow-up on 0.8.1

The follow-up started at `3521eb8`. The code change affects the interval between server approval and the first shared export byte. A participant whose provider delayed opening could still have a locally valid grant after a server revocation. A delay of at least one second now requires another server check of the original grant and generation. Denial, loss of connectivity or a changed grant stops the transfer. Normal opens keep two server verifications. Local files need none. See [export timing and partial files](portability.md).

### Local evidence

- The two development builds passed 80 and 59 focused tests respectively. These overlap. All 28 demo Firestore checks passed. Both APKs and both instrumentation packages built. Lint found zero errors and the same two dependency update notices in each variant. Provider tests cover 999 ms and 1,000 ms, replacement grants, stale generation, cancellation, a simulated account change, write failure, mid-copy revocation and temporary file cleanup.
- A separate offline checkout used the same corrected file code, a test application ID, release build type, no Firebase configuration and a disposable signing key. It retained version 0.8.1 (code 10). All 16 scale, backup and restore host tests passed with a 384 MiB JVM heap cap. At 50,000 transactions the three save times were 24, 23 and 45 ms. The simulated five-period download accepted 50,008 financial rows and 50,050 events over 402 pages, then two rows and one event on the next update. The clock-driven recurring test in the development suite caught up 131 missed occurrences exactly once across database reopens. These are host measurements and simulated delays. They do not measure physical low-memory hardware or multiple days of disconnection.
- The [release dependency check](licences.md#before-private-distribution) matched 195 components against the bundled inventory and checked the actual notice asset. Recheck the final artifact and operator policy prerequisites before distribution.
- A separate offline Compose check used a synthetic model, including a workspace with only a deleted profile. It opened the cloud sheet from masked onboarding, selected the conflict, checked the semantics for the reveal prompt and absence of the synthetic amounts and note, explicitly revealed the difference and remasked it. Advancing individual main-loop tasks avoided a host animation stall. The checked-in narrow-screen tests also covered masked History and Reports. This checks accessibility semantics. Spoken output needs a separate pass.

### Samsung Galaxy S24 Ultra

- Two separate Google sessions survived in-place updates. A participant opened an unpublished MediaStore Downloads file using the real export path. The test held the descriptor open before writing, leaving Room's old grant in place. With unchanged access the JSON record count matched. In separate runs the owner revoked EXPORT or replaced the grant while retaining EXPORT. Both changes caused a fresh server refusal and **zero bytes**. The ordinary stale grant also blocked both backup and JSON export. Each probe removed its own test file. Device account switching was deliberately simulated on the host to preserve both real sessions.
- Two rounds of competing account and income category archives exercised both decisions. The participant queued edits with the Firestore client disconnected while the owner committed separately. Case-insensitive account, category and payer collisions required renames. Each variant reopened with eight transactions, eight committed events and USD 90.75. The test matched the account, payer, category, amount, actor and entry ID to each receipt. The owner resumed after a real commit before local acknowledgment without advancing the head again. The participant resumed after two received rows without replacing the working ledger early.
- The participant then queued USD 0.50 offline. Removal denied a server read, hid the workspace, rejected a stale edit and kept the unsent change private across restart. The test used only the dedicated membership and intentionally retained the owner fixture.
- Four additional instrumented process stops on isolated databases checked recovery after a simulated upload commit, a durable download page, interrupted backup preparation and an uncommitted restore. These cover real OS process death at controlled points. The live Firestore faults above were injected at transport boundaries.
- A real local DocumentsUI round trip passed twice. The second run used a fresh empty Documents folder from start to finish. The first APK wrote and reread the backup. The other restored it into an independent Room database, reopened it and rejected a duplicate. It matched USD 228.50 and EUR 13.25, five active postings, ten history events, Cyrillic text, historical rates, archived references, budgets and recurring exceptions. Both synthetic files were removed after verification. Early automation attempts ended the activity before using its temporary grant and missed a clickable ancestor in the system picker. Correcting the test fixed both problems. Creation and readback in Downloads also worked, but a cross-app restore from the Downloads root was not established.
- The system save, open and sharing interfaces returned cancellation without a recipient. The test selected no recipient and sent no file externally. Local documents and an unpublished MediaStore destination establish actual provider behavior for these cases. Results can vary by provider.
- The test activity rendered eleven screens and exercised keypad input, masked History, restricted Settings and budget navigation in English light and Russian dark modes, including a 320 dp layout at 140% font size. Synthetic window captures confirmed masking of amounts and transaction notes. With no capture, the automation sometimes missed updated controls or still saw the previous add action. Refreshing the automation cache on retries and before negative assertions allowed two consecutive passes without capture. This changes only the tests. Both real sessions were still signed in at the end.

### Release-mode startup

The Samsung ran a separately named non-debuggable APK (65,985,009 bytes). The installation was absent beforehand, verified by checksum, then removed. The signing key was disposable. Android's `am start -W` reported 171 ms on the first launch, then COLD TotalTime of 123, 134 and 142 ms after force-stop. Warm returns after Back took 69, 63 and 75 ms, and in-process activity recreation took 62, 60 and 71 ms. A return after the HIDDEN trim signal took 44 ms (HOT). This measures initial display of an empty offline workspace. It does not measure time to a synchronized ledger, a production Firebase configuration or low-memory eviction.

### Decision

No unresolved financial or membership defect was reproduced in the targeted scenarios. For small personal use the tested build is a candidate for private production preparation. Deployment stays on hold. Confirm production OAuth disclosures, release configuration and the signed migration path before distribution. Use fresh filenames and verify backups before relying on them. A disconnected client retains its cached state until revocation arrives and a provider can retain any bytes already delivered.

No cooperative reboot, multi-day physical outage, real account switch, severe memory pressure, spoken TalkBack session or external recipient was tested. Keyboard and assistive navigation outside the exercised paths remain unverified. No live quota exhaustion or production signing was attempted.

## Independent pre-production QA

This review starts from the 0.8.1 revision `cefcddc`. It keeps the development version and application IDs unchanged. Production, private release signing and distribution remain on hold.

### Findings and decisions

| Risk | Reproduction and cause | Correction |
| --- | --- | --- |
| High · independent edits in an archive conflict | Two offline installations archived opposite wallets and opposite income categories. Both snapshots were valid separately. Together they left no active record of each required kind. The fallback offered unrelated expenses for replacement, and the local choice could fail validation. | Resolve the competing archives as a group. Both decisions retain the independent posting, its single receipt and the expected balance after restart. |
| High · different records with matching names | Two devices created `Cash` and `CASH` under different IDs, followed by an independent expense and an expense in the new wallet. Choosing a whole version could discard valid local edits. | Preserve both IDs and all queued work. The localized dialog identifies the two records. Require an explicit rename and retry in place of either unsafe choice. The validator also covers payer names and bilingual category names within their sibling group. No automatic rename. |
| High · shared file release after a grant change | A provider delayed opening the destination while the local copy of an export grant changed. A successful earlier check did not protect that interval. | Compare the current Room authorization and generation against the verified grant immediately after open. Check again between blocks after each elapsed second. The controlled provider received zero bytes after either revocation or grant replacement. The targeted follow-up above adds a fresh server check after a slow open. |
| Medium · stale historical rate suggestion | A complete request range could hide an observation published later in an overlapping cache. | Compare eligible observation days and retrieval times. Use one whole daily table per cross. No new network requests or changes to financial history. |
| Medium · masked empty workspace | The last active profile can move to Trash while a conflict remains reviewable. Onboarding was outside the privacy provider and inherited its unmasked default. | Apply the same mask and reporting day to the entire app, including the first-profile screen and cloud controls. Identified by code review. The exact deleted-profile conflict path has no device-level reproduction. |
| Defense in depth · recurring previews | The domain preview accepted a snapshot without VIEW even though the normal workspace filters revoked profiles. | Enforce VIEW in the schedule query. Read-only members retain preview access. No unauthorized live access was observed. |
| Low · restore suggestions and recovery copies | Unicode case matching in restore suggestions differed from final confirmation. Truncation of an owner recovery name could split a surrogate pair. | Use the same case-insensitive comparison for suggestions and confirmation, and truncate recovery labels at a complete character boundary. |
| Low · custom budget editor | The suggested end date could extend into year 10000 outside the picker range. Amount edits also recomputed the same budget results on each keystroke. | Cap only the suggested end at 9999-12-31 and reuse results for unchanged profile and start date. Existing plan dates stay intact. |
| Performance · idle recurring checks | Each foreground minute tick on a scheduled ledger loaded and validated unrelated manual history even when no posting was due. | Read eligible references, scheduled entries including Trash and skips first. If due, fully validate the ledger inside the same writer transaction. |

### Evidence and boundaries

Seven focused regressions failed against the unmodified sources in a separate local checkout. They cover both archive decisions, wallet name collisions, two cache cases, a missing preview grant and delayed provider opening. The wallet replay checked the conflict keys without requiring the new dialog flag. The file replay exercised the existing save API with a delayed provider. The subsequent checks also cover name suggestions, calendar boundaries and Compose screens.

The extended `LedgerScaleTest` used 50,000 manual transactions, four audited saves and one future monthly schedule. After one warm-up, idle checks took 888, 917 and 900 ms before the optimization and 23, 24 and 24 ms afterward. The median fell from **900 ms to 24 ms** on this host. No profile revision, balance or receipt changed during the checks. The check still visits scheduled postings. SQLite also has to locate the matching rows. These timings describe the host JVM only. They do not measure battery use or handset latency.

The first revision of the file check exposed a portability error when a host disallowed removing a file while its streams were open. A single private channel now requests [deletion on close](https://developer.android.com/reference/java/nio/file/StandardOpenOption#DELETE_ON_CLOSE) and attempts early unlink and final cleanup. An external provider can leave an empty or partial file. Local grant checks cannot recall bytes already released or know about a remote change before it arrives.

The review kept Room schema 8, sync format 3, backup version 1 with financial layout 7, existing dependencies, signing configuration, indexes and rules. All data used was synthetic. No handset connection, live Firebase operations or production changes were needed. Local UI checks exercise Compose layout and accessibility semantics. They cannot establish visual fidelity, keyboard behavior, actual document providers or physical-device performance. Prior device results below belong to earlier revisions.

### Coverage

All 220 host cases passed per variant with no skips. Android lint reported zero errors per variant. Its two update notices concern the Gradle wrapper and Compose BOM. Both remain pinned to avoid changing build tools or UI dependencies during the corrective review. The resource check found matching English and Russian keys across 731 strings. No remaining critical defect was reproduced in this pass. Keep the production hold until the outstanding operational checks are reviewed.

Both development APKs built with version 0.8.1 (code 10) and matched the expected development certificate. Local package checks verified both application IDs, the launcher, minimum API 29, target API 37 and the absence of broad storage permissions. No installation or connection to a phone was performed.

* The 32 host suites include 68 domain tests, 25 storage tests, 10 rate tests, 55 cloud tests, 29 file tests and 33 UI tests per build. The same cases run in each development variant. Coverage includes populated migrations from Room schemas 1 through 7, exact arithmetic and filters, recurring catch-up, recovery of 50,000 transactions across simulated quota resets, export and restoration.
* The local Firestore emulator exercised 28 authorization tests, including membership, invitations, revocation, read isolation, rejected writes and immutable receipts.
* `HostScreenTest` mounts a real Compose tree on a plain Robolectric activity with synthetic data. It runs Home, populated, empty and masked History, transaction entry, budgets, Reports, masked Reports and restricted Settings at 320 dp. It checks English at standard font size and Russian at 140% in both light and dark themes. It activates all five report tabs via accessibility actions and verifies the selected state. History and Reports use their synchronous fixture paths. It checks semantics and does not compare screenshots.
* To reproduce the archive issue manually, use two synthetic wallets on two installations. Take both offline, archive opposite wallets, then add a separate expense on one installation. Reconnect and review the conflict. Either decision must leave an active wallet and the expense. For a name collision, independently create matching wallet names. Rename one when prompted and synchronize again. Check that each posting retains its original wallet.

## Milestone 9.1

Room schema 8 adds a durable checkpoint per user and profile, isolated financial and history pages, and a table for small upload acknowledgements. Existing ledgers and pending changes survive the upgrade. [Synchronization and recovery](synchronization.md) describes activation, quota controls, status, the emulator checks and the capacity model.

### Defects and verification

| Finding | Change | Evidence |
| --- | --- | --- |
| High · Initial downloads lost their progress after a failed request or restart. | Save bounded rows and event pages with separate cursors, catch up newer generations and validate before one atomic activation. | Four isolated scale exercises, forced cursor interruptions, row movement, duplicate detection and receipt rollback. |
| High · Permission or identity changes could invalidate work before activation. | Require the exact staged checkpoint and current grant. Discard unbound staged rows on confirmed revocation. Preserve the last good ledger on other failures. | Revocation before first profile creation, missing membership, workspace isolation and server denial tests. |
| High · The first staged conflict implementation checked new receipt references before installing new independent postings. | Preserve server-before-rebase ordering, check references against the installed result and consume the stage in the same transaction. | Reproduced on both variants. Regressions cover both conflict decisions alongside another new expense. |
| Medium · Capacity errors triggered ordinary retries and a first-time receiver could poll an unfinished upload. | Store a Pacific-calendar retry deadline, park new financial requests, allow explicit retry and wait for a completed header on the other installation. | Wrapped Firestore errors, DST boundaries, work scheduling and listener recovery. |
| Medium · An outstanding download could leave local export status looking current. | Mark a linked snapshot incomplete while staging exists. Continue to require fresh shared export authorization. | PortableStoreTest checks denial during staging and restoration of eligibility after cleanup. |
| Performance · A single save loaded, sorted and validated the entire ledger. | Load the actual posting and references, use indexed counts and retain exact full-ledger checks when the overflow bound is inconclusive. | Matched host benchmark plus permissions, observer, Trash, conversion and overflow tests. |

### Local performance

The same isolated LedgerScaleTest ran against 0.8.0 and 0.8.1 on this host. It used a fresh synthetic 50,000-transaction USD Room file, one warm-up and three timed iterations. The earlier 0.8.0 measurement of 1,265 ms used a different run. The following medians are from the new matched comparison.

| Measurement | Baseline | Updated |
| --- | ---: | ---: |
| Load snapshot, ms | 832 | 860 |
| Filter, ms | 27 | 22 |
| Report, ms | 16 | 22 |
| Audited save, ms | 843 | 28 |
| Sum of JVM heap-pool high-water marks, MiB | 340 | 257 |

Save samples were 829, 855 and 843 ms before, and 28, 29 and 26 ms after. This is a 96.7% reduction in median **repository write time**. It excludes rendering, refreshing reports and synchronizing the change. No comparable improvement is claimed for small differences in the other operations. Full validation remains necessary for uncertain overflow cases, including some large high-precision ledgers.

### Recovery exercise

The deterministic transport allowed half as many successful document results per window as the profile's posting count. It refused requests when the remaining test capacity could not cover another page. Both financial and history streams experienced two capacity stops each. Every stop closed Room. The next interval reopened the file and had to present the exact saved cursor. No partial ledger, receipts or duplicate accepted document appeared. Fixtures included two payers, two recorders, USD/JPY transfers, an opening overdraft, generated recurring postings and historical edits. A subsequent update used two financial documents and one receipt. A second unchanged sync fetched no new pages.

| Transactions | Rows | Receipts | Successful page requests | Simulated windows |
| ---: | ---: | ---: | ---: | ---: |
| 1,000 | 1,008 | 1,001 | 10 | 5 |
| 10,000 | 10,008 | 10,010 | 82 | 5 |
| 25,000 | 25,008 | 25,025 | 202 | 5 |
| 50,000 | 50,008 | 50,050 | 402 | 5 |

These are test counts from the local client. The project allowance was never intentionally exhausted. The number of windows follows from the injected capacity. It does not predict elapsed days on a live project.

Initial profiling exposed a second bottleneck. Although a single remote edit fetched three documents, it rebuilt fingerprints for 50,000 postings. The initial local test took 6,248 ms for that update. Reusing accepted fingerprints for unchanged postings reduced the same case to 1,406–2,129 ms across four subsequent runs. The final two variant runs took 2,129 and 1,664 ms. Their initial 50,000-posting recoveries took 18.746 and 14.509 seconds of host wall time with simulated resets and no real network delay. These JVM observations include local reads and validation. The initial import still requires temporary storage, memory for the validated snapshot and a final transaction. Resource use on low-memory phones remains a concern.

### Regression checks

Both 0.8.1 development variants passed 210 host tests each with no skips. These are the same cases run against each build. Seven migration tests per build exercise populated upgrades from schemas 1 through 7 to schema 8. The demo Firestore emulator passed all 28 rules cases. These include batched initial posting and receipt authorization, a same-generation cursor boundary, revoked access and a member's final header and grant check. High-volume cases used a deterministic transport with real Room files. No production or development quota was used for load generation.

Android lint reported zero errors per variant and two dependency notices (Gradle wrapper and Compose BOM). Both APKs matched the development signing certificate and their installed SHA-256 hashes on the Samsung Galaxy S24 Ultra. Both Google sessions and the isolated 0.2.0 upgrade fixture survived. The device offline transaction test passed.

In debug2, a controlled force-stop after the first 250 committed financial rows interrupted a simulated download. The next process had to supply the exact cursor before receiving any more rows. It activated 1,001 distinct transactions and 1,001 matching history events, with a final balance of USD 248.75. A second synchronization was idempotent. A separate process stop after a simulated remote commit recovered a pending upload exactly once.

On the same Samsung, the two variants used distinct signed-in users and one newly created synthetic development profile. The owner uploaded the fixture and issued a one-use invitation. The recipient accepted, downloaded via real Firestore pages capped at six documents and verified read-only access. Shared export succeeded after a grant and failed after revocation even with a stale cached grant. The test then removed the membership. The synthetic owner profile and its history remain in development. These checks used the existing deployed rules and indexes.

### Capacity and release assessment

The fresh-upload planner produced 10,001 commits and 120,020 document writes for 50,000 ordinary postings with default metadata. The previous path used 16,667 commits and 133,352 writes. Code-based direct uploader reads fall from about 116,664 to 20,002. These are separate from listener, rules and index costs. Complete history still needs 100,019 returned documents on a new device in this example. [Detailed assumptions and personal-use estimates](synchronization.md#planning-capacity) explain the shared daily allocations, storage and transfer ceilings.

A successful multi-window recovery removes the previous all-or-nothing download blocker. It cannot guarantee unlimited growth on Spark. Project-wide demand, a continuously changing source, insufficient device storage, loss of the original device during the first upload and already exported plaintext remain operational risks. A real multi-day quota outage, an actual handset reboot during transfer and a long battery or low-memory soak were not induced. Keep an independent verified backup and monitor Firestore storage. The earlier release, accessibility and deployment checks still apply.

---

# Historical engineering review · 0.8.0

The findings and commands below describe the 0.8.0 baseline. Use [the current recovery guide](synchronization.md) for 0.8.1. The 0.8.0 download restriction has been addressed.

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

**Historical 0.8.0 restriction.** A fresh receiver of that example needs 50,019 rows and 50,000 receipts plus header checks. The 0.8.0 download validated a full snapshot before applying it. It could not checkpoint a partial fetch across daily quota resets. A fresh cloud download at this size can repeatedly exhaust Spark. Keep these profiles local and use a [manual backup](portability.md) for independent transfer. Do not rely on cloud sync alone for a large migration. If support at that scale is required, validate resumable download staging and project capacity before use.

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
* Use `adb -s SERIAL shell am instrument --user USER_ID -w -e class io.github.keelmatrix.keelcent.portability.InterruptedRestoreTest -e interruption stage -e fixture FIXTURE io.github.keelmatrix.keelcent.debug2.test/androidx.test.runner.AndroidJUnitRunner` with a fresh FIXTURE matching `M9-[0-9a-f]{16}`. Wait for `M9_UNCOMMITTED` in that terminal, then run `adb -s SERIAL shell am force-stop --user USER_ID io.github.keelmatrix.keelcent.debug2` in another terminal within 90 seconds. A process-crash result is expected at this stage. Repeat the first command with `verify` instead of `stage`, using the same name. Require one passing test. Use fresh fixtures for `portability.InterruptedBackupTest`, `cloud.InterruptedSyncTest` and `cloud.InterruptedDownloadTest` in the same package prefix. In the download case the shared marker fires during the second page request, after the first page is durable. Each verifier removes only its own test database.
* After process termination, backup staging left no private part file or destination and a retry could be read. Restore rolled back both receipt and profile, then succeeded once. The simulated remote committed before the client died. Two sync attempts on reopening retained one posting and one immutable receipt. This is a physical Room recovery check with a controlled simulated server.
* The two signed-in development installs retained their sessions, a named legacy 0.2.0 test profile remained intact after upgrade and a separate database checked offline amounts. The rate check retrieved a fixed public historical table, reopened the isolated cache offline and preserved a cross-rate through a simulated network failure. The tests never needed an actual financial profile.

### Acceptance and remaining uncertainty

1. Use a disposable local profile. Record a fractional-currency transfer, a negative balance and a dated expense. Compare Home, History, Reports and a filtered export. Confirm masking, large text, keyboard navigation and TalkBack focus in both languages and themes.
2. Use local storage in the real document picker. Save a synthetic backup, cancel a second save, restore the first in the other variant and compare reports and future occurrences. Select only a trusted test recipient when checking read access. Revoke EXPORT on a disposable membership, refresh and verify refusal.
3. Before any wider use, check long-duration battery cost, low-memory hardware, release frame pacing, remaining keyboard and assistive-technology paths, physical network changes and prolonged offline use. Test migration against a separately provisioned project and review SDK distribution terms. No production resources or separate Firebase project were created for this review.

The native dialog checks establish launch and cancellation. They do not establish the behavior of every document provider or a real recipient. A process killed while an external provider is already writing may leave a truncated document. Restore validates the complete archive before changing Room. Keep the previous backup until the new one has been verified. Revocation takes effect on a disconnected device when it reconnects. Shared export needs current server authorization, but previously delivered plaintext cannot be recalled.
