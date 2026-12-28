# KeelCent contributor guide for agents

## Scope and safety

KeelCent 1.0.1 (12) is prepared for controlled private installation. Preserve Indigo, English and Russian, separate development variants and the unsuffixed release. The initial production release is complete. Previous authorization does not extend to further production changes. Routine development belongs in a separate development project or the demo emulator. Never target production without explicit scope. Use isolated synthetic records and never inspect, export, overwrite or upload personal data for tests. No billing, telemetry, external distribution or CI/CD.

**Standing rule for every milestone.** Once the user approves a milestone's scope, complete implementation, debugging, tests, documentation, validated commits, pushes and delivery autonomously. Make reasonable decisions independently and explain them transparently. Avoid intermediate approval checkpoints. Ask only for genuine blockers, necessary human actions or authorization beyond the agreed scope. Stop after delivering the verified milestone and await approval for the next one.

* Fresh installs start without financial records. Keep sample ledgers in tests and development previews only. Preserve user interface preferences through upgrades. Never turn prototype examples into user records.
* Preserve amounts in their original currency with exact fractional precision. No invented exchange rates. Keep transfers atomic, within one profile, and out of income and spending.
* Preserve history through archival and recoverable transaction deletion. Treat changes to referenced records carefully. Never use destructive migration, clear application data or uninstall to make a test pass. Document schema versions, migrations and verified test commands as implementation progresses.
* Keep APKs and signing material local. Only the owner distributes private builds. No public posting, store submission, tags or releases. See [the release guide](docs/release.md), [private installation](docs/private-install.md) and [manual migration](docs/migration.md).

* Start with the relevant files below. Avoid broad scans, sibling repositories, repeated equivalent commands and unrelated edits. Limit routine repository state checks to four commands. Use RTK where helpful, especially for noisy output, and bound fallback logs to relevant errors.
* Use the installed Caveman skills when relevant for concise communication, review, commits and summaries. Never compress instructions, source or project configuration. Keep public docs platform-neutral. Present user-facing commands as one-liners.
* Work autonomously on reversible, requested changes. Explain consequential decisions first and ask before destructive actions, new paid services or scope changes. Never add compatibility behavior unless explicitly requested.
* Keep Firebase client files, project aliases, credentials, signing keys, local SDK paths and device captures out of Git. No private identifiers in examples. Never read or print secrets to debug a build.
* Commit validated increments and push to `origin/main` as KeelMatrix, using the repository's configured GitHub identity for both author and committer. Verify attribution. No co-authors, tags, releases, workflows or CI triggers. Never discard existing work. Await milestone approval before starting the next one.

## Build boundaries

Read `docs/development.md` for the portable toolchain, side-by-side APKs, devices and optional independent Firebase setup. Use JDK 17, the installed Android SDK and the pinned wrapper. No Android Studio or Android emulators. Firestore security tests use a local service emulator on a distinct JDK 25 runtime. Keep builds lightweight and avoid concurrent Gradle invocations on constrained hosts.

* `settings.gradle.kts`, `build.gradle.kts` and `app/build.gradle.kts` configure repositories, built-in Kotlin, Compose, SDK levels and build types. Keep both development application IDs. The primary debug and release apps both display KeelCent. Identify installations by package name. Never wire production credentials into either.
* `gradle.properties` caps workers and JVM heap. The first build needs access to Google's Maven repository and Maven Central. Use `--offline` only once dependencies are cached.
* `firebase.json`, `firestore.rules` and `firestore.indexes.json` describe the shared schema. Always name the intended project explicitly. Keep production separate. Use `security/admin.mjs` from a trusted owner session for initial provisioning. Never let clients initialize or replace the administrator.

## Ledger decisions

Read `docs/ledger.md` before changing the schema, a currency or a financial invariant. Version 1.0.1 reads Room schema 8 and uses sync format 3. Upgrade 7 → 8 adds three download tables and a per-binding delta table. Upgrade 6 → 7 adds local restore receipts. Upgrade 5 → 6 adds nullable occurrence references, schedules, skips and budget plans. Upgrade 4 → 5 adds shared grants, pending writes and transaction history. Migration 1 → 2 adds the chronology index, 2 → 3 backfills historic fractional precision and adds manual conversions, and 3 → 4 adds account bindings. The migration tests open populated databases created from all seven committed prior schemas.

Keep original currency and precision per record. Preferences do not relabel earlier amounts. Keep budgets and account balances separated by currency and distinguish partial totals when a manual conversion is missing. Negative balances are valid. Confirm opening corrections. Require one active account and a local owner. A payer label grants no permissions. Include archived account balances and let restoration retain historical references. Retain Trash until a later approved retention policy.

## Source map

Start under `app/src/main/java/io/github/keelmatrix/keelcent/`. Unit tests mirror that package in `app/src/test/java/`.

* `data/Ledger.kt` defines profile snapshots, checked totals, UUID keys, transaction times and accounts. `data/MoneyUnit.kt` contains the SIX monetary registry and scale-aware parsing. `ui/CurrencyPicker.kt` and `ui/CurrencyConversion.kt` handle search, rate entry and converted amounts. A transfer can have two independently specified legs. Keep missing conversions explicit. `data/Finance.kt` supplies editable bilingual starter categories and validates references, amounts, transaction edits and restorations. `data/LedgerRepository.kt` defines the repository contract and typed mutations. Keep this package Android-independent.
* `rates/RateSnapshot.kt`, `RateRepository.kt` and `RateWorker.kt` parse dated reference tables, manage an independent private cache and schedule refresh. `ui/ExchangeRates.kt` exposes per-identity controls. Read [the rate guide](docs/exchange-rates.md). Keep exact conversion scale and source through Room, Firestore, receipts and history. Never make a provider request containing ledger data or replace an existing quote on refresh.
* `data/Recurrence.kt` defines calendar slots and stable occurrence IDs. `ui/Recurring.kt` reuses the entry editor for templates. `storage/RecurringWorker.kt` and the ViewModel reconcile through `LedgerStore.postDue(Instant)`. The posted entry, even in Trash, or a skip consumes each slot. Never change device clocks in tests. Preserve separate RECURRING, CREATE and transaction edit permissions.
* `data/BudgetPlan.kt` evaluates versioned overall and category limits using period boundaries, rollover and exact currency totals. `ui/Budgets.kt` manages plans, periods and version history. Pass period bounds into `HistoryFilter`. Do not sum overlapping scopes. `storage/Planning.kt` defines all three new tables and the migration. Keep deterministic IDs aligned with recovery copies in `SyncEngine`.
* `storage/Entities.kt` defines identities, the device actor, profiles, members, accounts, categories, entries, budgets and favorites. `storage/KeelDatabase.kt` declares Room and its DAO. `storage/LedgerStore.kt` maps SQL rows to domain snapshots and writes only changed children in one transaction. Resolve the actual profile and check its revision inside every write. Advance the parent revision for every child mutation. Collectors observe the parent and reuse unchanged snapshots.
* `storage/SyncDao.kt` defines private UID bindings and durable synchronization checkpoints. Signed-out device profiles stay separate. A confirmed move binds a profile locally. Upload requires another explicit confirmation by an authorized user. Never infer access from a payer, an email address or a profile name.
* `storage/DownloadDao.kt` owns the 7 → 8 migration, both staged streams and their parent. Write page and cursor together. `cloud/DownloadEngine.kt` validates, catches up later generations and checks access. `cloud/SyncEngine.kt` activates financial rows and receipts and removes staging in one transaction. Never serve staging via profiles, exports or backups.
* `cloud/SyncCapacity.kt` persists a project-wide retry deadline per installation. `cloud/CloudSession.kt` and `cloud/SyncGroup.kt` coordinate worker retries, listeners, revocations and pause. Read [the synchronization guide](docs/synchronization.md) before changing request sizes or retry behavior.
* `storage/Journal.kt` defines the 4 → 5 migration, event DAO, queued edits and local permission checks. A signed-in member uses an independent per-UID Room cache. Check the binding and the active UID before displaying or changing shared rows. Block revoked caches and retain rejected edits privately. Never copy them into an unlinked profile.
* `cloud/Sharing.kt` defines rights and invitation types. `cloud/Collaboration.kt` issues and redeems invitations, manages participants and delegates creation. Enforce these actions again in `firestore.rules`. Instance administration alone grants no profile read access. Never infer recorder identity from a payer. Restrict all live tests to fresh fixtures.
* `cloud/SyncGroup.kt` combines owned and joined profiles. `cloud/RecordMerge.kt` reconciles by record UUID and content against the acknowledged baseline. Include queued edits when competing changes cancel out locally. Only retire equivalent writes on confirmed convergence. Each Firestore commit carries up to three transaction events, or two when posting recurring transactions. Client writes use format 3. Keep older data readable. Keep server receipts immutable and record previous and new values.
* `cloud/CloudAuth.kt` handles Android Credential Manager and the Firebase session. `cloud/CloudSession.kt` owns server listeners, connectivity, retry, manual sync and the WorkManager worker. `cloud/SyncEngine.kt` reconciles generations, records pending attempts, applies validated snapshots atomically and preserves both sides of conflicts. `cloud/FirestoreRemote.kt` uses server reads and atomic writes. `cloud/UploadPlan.kt` orders dependency batches and limits rule lookups. Keep the incomplete initial count sentinel owner-only. `storage/SyncDao.kt` pages full fingerprints separately from metadata-only status rows. Never persist a projection in place of a complete binding. Preserve attempted tokens across stale listener callbacks. `cloud/RowCodec.kt` defines the wire format. Keep it aligned with rules, migrations and emulator fixtures.
* `ui/Collaboration.kt` manages the member roster, invitations, payer links and permission editor. `ui/InvitationCode.kt` handles QR exchange. Restrict the FileProvider to the invitation cache in `res/xml/invitation_paths.xml`. `ui/EntryHistory.kt` presents transaction changes in both languages. Keep private data out of logs, clipboard diagnostics and screenshots.
* `ui/CloudPanel.kt` exposes sign-in, local profile moves, cloud association, status, retry, pause, conflict review, switching and sign-out. Account changes reset navigation and editor state. Use per-user scoping in every repository access. Keep stale-edit checks on open forms.
* Keep exported schemas under `app/schemas`. Increment the Room version on schema changes, retain older exports, register a migration and test existing populated ledgers. Never silence a missing migration by dropping data.
* Read [report definitions](docs/reports.md) before changing a calculation. `data/HistoryFilter.kt` owns the common entry query and monthly Home summary. `data/Periods.kt` resolves inclusive calendar spans and chart buckets. `data/Analytics.kt` computes flows, ranked groups, averages, savings and native balance series. Keep each drill query on its measure. `data/BudgetWindow.kt` finds the historical periods to inspect without enumerating empty days.
* `storage/Journal.kt` projects creation receipts for `LedgerStore.observed`. Preserve the true author independently from payer and editor. Never invent missing authors for legacy records. Require VIEW, respect blocked memberships, and avoid any per-transaction database or Firebase fetch.
* Read [data portability](docs/portability.md), [transaction files](docs/exports.md) and [profile JSON](docs/backup-format.md) before changing serializers. `portability/TransactionExport.kt` uses HistoryFilter. `BackupJson.kt` and `BackupValidation.kt` check the canonical format and ledger before preview. Preserve v1 compatibility if cloud row codecs change.
* `portability/RestoreStore.kt` remaps IDs, deterministic schedules and budget versions. `storage/RestoreDao.kt` owns local receipts. Keep duplicate checks, rows, history and receipt in one Room transaction. Never auto-link, merge, grant membership or copy synchronization state on restore.
* `ui/FileCenter.kt` and `portability/DataFiles.kt` drive manual file operations. `DocumentIO.kt` stages privately and streams content URIs. `PortableStore.kt` enforces workspace, revision and rights including a fresh participant check in `cloud/Collaboration.kt`. No broad storage permissions, automatic backups or financial logs. Use only synthetic files in tests.
* `ui/FilterControls.kt`, `FilterSheet.kt` and `FilterStore.kt` provide shared search, facets, active chips and local saved combinations. Store by viewer and profile under the no-backup directory. Do not log search terms or saved data. `ui/ReportQuery.kt` owns query transitions and asynchronous summaries. `ui/DateRanges.kt` supplies period, comparison, grouping and reporting currency controls.
* `MainActivity.kt` owns edge-to-edge bars and the selected locale. `KeelViewModel.kt` currently owns session updates, profile snapshots and interface preferences. Keep financial calculations independent of Compose and separate financial records from device preferences. Handle loading, empty, ready and failure states explicitly.
* `ui/Design.kt` contains Indigo colors, typography, category icons, avatars and locale-aware formatters. `ui/KeelApp.kt` owns tab state, modal routes, back behavior and filtered History navigation. Keep destination data scoped to the active profile. `ui/Home.kt` shows account totals, monthly flows, budgets, recent activity and members.
* Set the locale in `MainActivity.attachBaseContext` so separate dialog and popup windows inherit it. Recreate the activity on a language change while retaining the ViewModel. Check a profile picker and the date dialog in the chosen language when the device language differs.
* `ui/History.kt` groups and filters. Allow filters to wrap so drill-down categories stay visible. `ui/Transactions.kt` renders shared rows and transaction details. `ui/AddTransaction.kt` contains the keypad, type controls, favorite and recent shortcuts, account chooser, date and note editors. New drafts use an empty ID and revision zero. Assign a new UUID on save. For edits, preserve the ID and require the original revision.
* `ui/Reports.kt` renders the overview and section selector. `ReportBreakdown.kt` provides ranked groups and the ring, `ReportTrend.kt` provides spending and balance charts, and `BudgetPerformance.kt` pages versioned periods. Preserve masking, locale-specific amounts, accessible alternatives to touch gestures, and History back navigation. `ui/Budgets.kt` is the management surface. Zero disables a limit. Spending without a limit still counts.
* `ui/Settings.kt` routes management sheets. `ui/Onboarding.kt` handles setup and currency. `ui/ManagementRecords.kt` manages profiles, accounts and local payers. `ui/ManagementCategories.kt` edits category trees, icons, colours and favorites. A preference change must never reinterpret historical amounts. No financial notes or names belong in preferences.
* Under `app/src/main/res`, keep the matching English `values` and Russian `values-ru` XML files synchronized. Separate files cover history, reports, budgets and entry. The debug2 launcher label override lives in `app/src/debug2/res/values`. Never stage an entire variant directory, which may contain a personal Firebase configuration.

* `data/Text.kt` truncates pasted input without splitting a UTF-16 surrogate pair. Apply this at text limits, including saved filters. `ui/Settings.kt` displays the offline asset generated by `tools/notices.py`. Read [licence checks](docs/licences.md) after dependency updates.

## Checks

For transaction defaults, run `./gradlew :app:testDebugUnitTest --tests '*EntryAccountTest' --tests '*HostScreenTest' --tests '*AmountTest'`. Keep account selection independent of local row order. Cover different wallet orders for owners and participants, nonmatching recent payments, archived accounts, edits and duplicates.

Read [release verification](docs/quality.md) and [historical benchmarks](docs/quality-history.md) for results, scale, quota constraints and acceptance gaps. Keep 50,000-row tests local. Never direct them at a live project. Use `./gradlew :app:testDebugUnitTest --tests '*FinancialReferenceTest' --tests '*WorkspaceTest' --tests '*RateTest'` for exact reference arithmetic, calendar boundaries, stale or revoked UI state and historical estimates. Measure Room and reporting separately with `./gradlew :app:testDebugUnitTest --tests '*LedgerScaleTest'`. Run the full suite again after a filtered invocation before counting XML results.

Run from the repository root with the host's Gradle wrapper launcher. For a build-only change, start with `./gradlew :app:checkDebugAarMetadata :app:checkDebug2AarMetadata`.

For balances, validation and exact amounts use `./gradlew :app:testDebugUnitTest --tests io.github.keelmatrix.keelcent.data.FinanceTest`. For filtering use `./gradlew :app:testDebugUnitTest --tests io.github.keelmatrix.keelcent.data.HistoryFilterTest`. Both run in `./gradlew :app:testDebugUnitTest --tests 'io.github.keelmatrix.keelcent.data.*'`.

For entry parsing, keyboard boundaries and money formatting use `./gradlew :app:testDebugUnitTest --tests io.github.keelmatrix.keelcent.ui.AmountTest`. Use `./gradlew :app:processDebugResources :app:processDebug2Resources` for resource changes. Reports are under `app/build/reports/`.

For file-backed SQLite tests use `./gradlew :app:testDebugUnitTest --tests io.github.keelmatrix.keelcent.storage.LedgerStoreTest`. Robolectric uses a private temporary database and Android API 34 libraries. The first run downloads those artifacts. Keep each test isolated from user data.

For two-installation simulation use `./gradlew :app:testDebugUnitTest --tests io.github.keelmatrix.keelcent.cloud.SyncTest`. Coverage includes private moves, denied access, incremental pulls, independent offline entries, conflict resolution, multi-batch recovery, lost acknowledgements, damaged downloads and revocation. For collaboration checks run `./gradlew :app:testDebugUnitTest --tests '*SharingTest' --tests '*InvitationCodeTest' --tests '*EntryHistoryTest'`. Use both configured clients under the respective variant directories to test sign-in. A checkout without them must still build for offline use.

For rules use `npm --prefix security ci --ignore-scripts --no-audit --no-fund`, then `firebase emulators:exec --only firestore --project demo-keelcent "npm --prefix security test"`. The fixture requires a loopback Firestore emulator. Never point the test runner at live data. Verify deployed rules and field exemptions against the intended project separately.

For scheduling, pricing and budgets use `./gradlew :app:testDebugUnitTest --tests '*RateTest' --tests '*RecurrenceTest' --tests '*RecurringStoreTest' --tests '*BudgetPlanTest' --tests '*SyncTest' --tests '*MigrationTest'`. Run the complete suite for both variants before delivery.

For reports run `./gradlew :app:testDebugUnitTest --tests '*AnalyticsTest' --tests '*PeriodsTest' --tests '*HistoryFilterTest' --tests '*CombinedFilterTest' --tests '*FilterStoreTest' --tests '*ReportQueryTest' --tests '*BudgetPlanTest'`. Include `--tests '*LedgerStoreTest' --tests '*SyncTest'` when changing creator attribution or authorization. The large synthetic case and record-by-record reconciliation live in `data/AnalyticsTest.kt`. See [device verification](docs/development.md#8-verify-reports) for `ui/ReportScreenTest.kt`.

For exports, backup validation, Room restore, permission checks and migrations use `./gradlew :app:testDebugUnitTest --tests '*portability.*' --tests '*MigrationTest'`. Test fixtures live under `portability/` in the unit tests. See [cross-APK testing](docs/development.md#9-verify-data-portability) for the opt-in `portability/DevicePortabilityTest.kt` and `ui/FileScreenTest.kt` in androidTest.

### Resumable synchronization

* Run `./gradlew :app:testDebugUnitTest --tests '*DownloadTest' --tests '*DownloadScaleTest' --tests '*SyncCapacityTest' --tests '*FreshCommitTest'`. Inspect the DOWNLOAD lines in the DownloadScaleTest XML. Use `--tests '*DownloadScaleTest.oneThousand'` for the smallest dataset. Test real Firebase rules only with the demo emulator for capacity exercises. Never intentionally exhaust a live quota.
* On an authorized test device follow the [interruption protocol](docs/development.md#resume-a-download-after-process-termination) with `cloud.InterruptedDownloadTest` on debug2. Verify the saved row cursor before the first resumed request. The fixture does not access existing financial data.
* Observe the server-confirmed header and current member grant before publishing. Preserve receipt order through conflict resolution. Check UI status for incomplete downloads, capacity delay and cancellation. Add regressions for changed permission and quota paths.

### Private release verification

* `app/build.gradle.kts` validates exactly one local client file per configured build type. A missing development file makes only that variant offline. For release, require `app/src/release/google-services.json` and the independent expected `KEELCENT_PRODUCTION_PROJECT_ID`. Gradle emits only an unsigned release. Never use a debug key for production. Before signing, match the registered Android SHA-1, OAuth web client, package, project and expected certificate independently.
* Use `./gradlew :app:assembleRelease :app:testReleaseUnitTest :app:lintRelease --continue --no-scan`. Verify the actual runtime dependency graph, `app/src/release/AndroidManifest.xml`, localized policy in `ui/CloudPanel.kt` and `values*/privacy.xml`, signed manifest, checksum and update identity. Use only the two development variants for instrumented tests. Keep real release checks separate from instrumented results.

### Full verification

* Run `./gradlew :app:assembleDebug :app:assembleDebug2 :app:testDebugUnitTest :app:testDebug2UnitTest :app:lintDebug :app:lintDebug2 --continue --no-scan`. Inspect `app/build/test-results/testDebugUnitTest` and `testDebug2UnitTest` for failures. Check `app/build/reports/lint-results-debug.txt` and `lint-results-debug2.txt`. The second build type explicitly enables host tests in `androidComponents`.
* Inspect `apksigner verify --print-certs app/build/outputs/apk/debug/app-debug.apk` and `aapt2 dump badging app/build/outputs/apk/debug/app-debug.apk` locally. Substitute `debug2/app-debug2.apk` for the second build. Verify the intended application IDs, version, SDK levels and distinct launcher labels. Do not publish personal certificate values.
* Debug-only Compose previews live in `app/src/debug/java/io/github/keelmatrix/keelcent/ui/Previews.kt`. With the Android CLI, render a narrow Russian entry screen using `android --no-metrics preview render :app --fqn=io.github.keelmatrix.keelcent.ui.PreviewsKt.AddLight`. Repeat the flag for `AddDark`, `HomeLight`, `HomeDark`, `HistoryDark`, `ReportsLight`, `BudgetsLight` and `SettingsDark`. Use an output directory outside the checkout. These previews freeze the sample date and skip system bars.
* Follow the physical installation guide in `docs/development.md`. Select only the authorized serial. Confirm KeelCent is foreground before capturing the screen and filter logcat to its process. Verify add, account-to-account transfer, report drill-down, filtering, language and theme persistence after restart. Never treat a host preview as proof of phone behavior.

For the schema path run `./gradlew :app:testDebugUnitTest --tests io.github.keelmatrix.keelcent.storage.MigrationTest`. For the full storage package use `./gradlew :app:testDebugUnitTest --tests 'io.github.keelmatrix.keelcent.storage.*'`. Verify expense parent drill-downs with a child category. Extra previews `AddSingle` and `EditExpense` cover a single-account profile and a transaction edit.

### Device checks

Use the `SERIAL` and active `USER_ID` from the development guide. Launch the second app with `adb -s SERIAL shell am start --user USER_ID -W -n io.github.keelmatrix.keelcent.debug2/io.github.keelmatrix.keelcent.MainActivity`. Substitute `.debug` for the first app. Get the running process with `adb -s SERIAL shell pidof -s io.github.keelmatrix.keelcent.debug2`, then use that number in `adb -s SERIAL logcat -d --pid=PID`. Refresh the process ID after a restart. Avoid unrelated logs and never clear device logs.

Use an isolated test profile and synthetic records on the authorized device. Verify empty setup, expenses, income, transfers between two accounts, editing, duplication, deletion, restoration, archival and budget totals. Check matching filters and sums across Home, History, Reports and budgets. Confirm profile isolation and that language switching includes modal sheets. Verify committed records after process termination, relaunch and an in-place update signed with the same key. Use a populated database before the update. A first install over the prototype alone cannot prove database retention. Record what was actually tested.

### Opt-in physical device verification

The instrumentation classes under `app/src/androidTest/java/io/github/keelmatrix/keelcent/cloud/` skip live operations without arguments. Do not run `connectedAndroidTest` on a populated device. Use explicit installs to retain app data and to select the intended device. Do not continue if the device owner has an open, unsaved edit. Each instrumentation invocation restarts the target process.

* Build separately with `./gradlew :app:assembleDebugAndroidTest` and `./gradlew -PdeviceVariant=debug2 :app:assembleDebug2AndroidTest`. Install each test APK alongside its matching signed development build using `adb -s SERIAL install --user USER_ID -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk`. Replace both instances of debug for debug2.
* `DeviceUpgradeTest#legacyLedger` uses `-e legacyFixture FIXTURE_NAME` only on debug2 with the known synthetic 0.2.0 acceptance ledger. It checks SQL predicates for the original balances, movements and budget, schema 7 and absence of a binding. Never substitute a personal profile. `DeviceUpgradeTest#persistedGoogleSession` with `-e checkSession true` verifies the persisted Google session without printing user details.
* The independent device test uses a disposable synthetic database and an in-process transport. Run `adb -s SERIAL shell am instrument --user USER_ID -w -e class io.github.keelmatrix.keelcent.cloud.DeviceOfflineTest io.github.keelmatrix.keelcent.debug.test/androidx.test.runner.AndroidJUnitRunner`. Verify conversion gaps and the pending revision after reopening the database. Repeat with debug2. For visual changes, render `MultiHome`, `ForeignExpense` and `MultiReport` with the Android CLI to inspect the partial totals, third-currency entry and report drill-downs.

### Same-user regression protocol

* For the same-user sync exercise, ask the owner to sign in on both variants. Each test case requires the exact configured development project, a fresh name matching `M4-validation-[0-9a-f]{16}` and an isolated Room file. A successful run creates one real synthetic cloud profile. No live data is cleared. The signout phase signs out debug2 only.
* Use `adb -s SERIAL shell am instrument --user USER_ID -w -e class io.github.keelmatrix.keelcent.cloud.DeviceSyncTest -e phase seed -e profile FIXTURE -e project PROJECT_ID io.github.keelmatrix.keelcent.debug.test/androidx.test.runner.AndroidJUnitRunner`. Capture the synthetic M4_ID. On subsequent invocations insert `-e id M4_ID` before the runner, replace the phase and select the package below. Stop at the first failed assertion.

| Phase in order | Variant | Assertion |
| --- | --- | --- |
| seed | debug | Explicit upload, four currencies, idempotent retry |
| offline, resume | debug2 | Download and edit with the Firestore network disabled, reopen and sync |
| first | debug | Verify propagation, publish concurrent edit |
| local | debug2 | Resolve in favor of device version and retain cloud copy |
| second | debug | Check convergence and publish next edit |
| server | debug2 | Keep server version and retain device copy |
| verify | debug | Check server listener and final balances |
| listen + publish | debug2 + debug | Start listen first. At M4_LISTENING start publish from another terminal. Verify both automatic uploads and both listener updates before either test exits. |
| signout, signedout | debug2 | Verify session removal and hidden records after restart |

The automatic test uses two simultaneous instrumentation processes. Enable automatic sync in both variants beforehand. Both sessions observe the same isolated development profile. They send the test expense from EUR 8.25 to EUR 9.25 and back to EUR 8.25 with no call to manual sync. A scoped transport filters the server headers and rejects foreign profile IDs. The test records retry scheduling without waking a worker in the user's normal database.

### Two-account collaboration protocol

Use a new synthetic profile for each run. Sign in to **debug** as the instance owner and **debug2** as a different verified Google user. The owner and the recipient must use the same authorized development project. Verify the relationship with the test harness without printing either identity. Each phase runs against a named, isolated test database. Keep both normal app databases intact.

Start with `adb -s SERIAL shell am instrument --user USER_ID -w -e class io.github.keelmatrix.keelcent.cloud.DeviceSharingTest -e phase seed -e profile FIXTURE -e project PROJECT_ID io.github.keelmatrix.keelcent.debug.test/androidx.test.runner.AndroidJUnitRunner`. Replace FIXTURE with a unique name matching `M5-validation-[0-9a-f]{16}`. Capture M5_ID locally. For subsequent invocations add `-e id M5_ID` before the runner, change the phase and use the corresponding variant's test package. Stop on any failure.

| Phase | Variant | Expected result |
| --- | --- | --- |
| seed | debug | Upload a fresh isolated profile with one expense |
| recipient | debug2 | Verify the second identity and relay the address privately to debug |
| invite | debug | Issue the code for that address and relay it privately to debug2 |
| accept | debug2 | Redeem once, confirm read-only access and reject a forbidden expense |
| grant | debug | Grant transaction rights and link the test payer |
| offline | debug2 | Create and edit a queued expense offline |
| parallel | debug | Record a different expense independently |
| resume | debug2 | Reopen, merge, confirm USD 92.75 and stage a conflicting edit |
| clash | debug | Edit the same record |
| resolve | debug2 | Choose the server edit, delete, restore and stage a pending change |
| downgrade | debug | Check five receipts and revoke write access |
| pending | debug2 | Verify the queued edit survives denial |
| remove | debug | Confirm USD 92.50 and remove the participant |
| denied | debug2 | Confirm server denial and blocked cache with pending work retained |

After recipient and invite, pipe the originating app’s private `files/FIXTURE.out` to the other app’s `files/FIXTURE.in`. For a single authorized device, use `adb -s SERIAL exec-out run-as SOURCE_PACKAGE cat files/FIXTURE.out | adb -s SERIAL shell -T "run-as TARGET_PACKAGE sh -c 'cat > files/FIXTURE.in'"`. Use the application packages without the test suffix and swap direction for the second transfer. Check both exit codes. Do not display or save the contents. The harness consumes and removes the relay files. Confirm that regular app controls respond to rights changes and that the member’s screen loses the profile after removal. Leave the isolated cloud fixture with its owner.

#### Cross-device QR verification

Use **debug** on the owner phone and **debug2** on the recipient phone. Select each phone's own authorized serial and active Android user. Check both installed APKs against the signed local build. If a device disallows USB installation, use its regular file manager and user-confirmed local installation for both the app and its matching Android test APK, where supported. Leave device policy and OEM accounts unchanged.

1. Run seed and recipient as above. Relay the recipient's private address file between the respective serials, then run invite. For this path leave the owner's raw code on the owner phone.
2. Run `qr` on the owner. This renders the issued code with the app's QR encoder and checks the compressed PNG. Pipe the PNG directly with `adb -s OWNER_SERIAL exec-out run-as io.github.keelmatrix.keelcent.debug base64 files/FIXTURE.png | adb -s MEMBER_SERIAL shell -T "run-as io.github.keelmatrix.keelcent.debug2 sh -c 'base64 -d > files/FIXTURE.png'"`. Encoding in transit avoids truncation of binary data by a text-mode shell. Check both exit statuses and compare file sizes and SHA-256 digests privately on both devices before accepting. Never use a public folder for the image.
3. Replace accept with `acceptQr` on the member phone. The harness decodes the PNG with the app's decoder, verifies the invited profile and redeems the invitation. It removes the recipient image and relay address. Continue from grant, which removes the owner's temporary code and image. Check the member's normal UI after acceptQr, grant, downgrade and remove. The private relay tests the QR payload without messaging a third party. Verify the Android chooser independently without sending anything.

#### Shared recurring test

Start fresh using the two-account protocol with `M6-validation-[0-9a-f]{16}`, through grant. Use the same test class, project, ID and isolated fixture. The stream key for the ID remains M5_ID. Use the code or QR path. Run plan on debug, then loadPlan on debug2. The harness publishes a USD monthly expense with a manual EUR amount, an annual EUR rollover budget and a February 29 skip. The dates are in 2096, safely outside normal posting.

Run dueOwner on debug and dueMember on debug2 concurrently. Each disconnects its test transport, advances only an injected instant through March and posts exactly two transactions. Run convergeOwner and convergeMember to reconcile. Both must agree on USD 94 with one positive receipt per occurrence. Run finishMember to pause, then finishOwner to verify and remove access. The isolated cloud profile stays with its owner. Check the real rate endpoint separately with the opt-in DeviceRateTest in the rate guide.

#### Quality verification

For the independent QA pass, see the [findings and evidence](docs/quality-history.md#independent-pre-production-qa). Leave physical devices disconnected unless a specific check needs one. Use `./gradlew :app:testDebugUnitTest --tests '*HostScreenTest' --tests '*BudgetSectionTest' --tests '*WorkspaceTest'` for local Compose semantics, calendar and visibility checks. The plain Robolectric activity uses isolated synthetic records. Never connect its fixtures to an authenticated workspace.

Use `./gradlew :app:testDebugUnitTest --tests '*SyncTest.opposingArchives*' --tests '*SyncTest.collidingWalletNames*' --tests '*PortableStoreTest' --tests '*RateTest' --tests '*RecurrenceTest' --tests '*RecurringStoreTest'` for conflicting metadata, provider delays, overlapping rate tables and scheduled postings. `LedgerScaleTest` now prints IDLE_50K alongside the existing repository timings. Distinguish financial backup layout 7 from the installed Room schema. Changes to sync-only storage do not require a new backup format.

Use only isolated fixtures. `ui/QualityScreensTest.kt` renders the synthetic screens and reports frame timings. `ui/FileScreenTest.kt` separates private test URIs from native dialog launch and cancellation. `portability/InterruptedRestoreTest.kt`, `portability/InterruptedBackupTest.kt` and `cloud/InterruptedSyncTest.kt` provide explicit stage and verify modes at an uncommitted receipt, before destination creation and after a simulated remote commit. See the [protocol](docs/quality-history.md#samsung-checks). Never use the application database for fault injection.

For a live export revocation check, use the two-account protocol with a unique `M9-validation-[0-9a-f]{16}` profile through acceptance. Keep the new member a viewer. Run `allowExport` on debug, `export` on debug2, `revokeExport` on debug, `refuseExport` on debug2 and `endExport` on debug. The final step removes the test membership. Preserve the owner profile. Keep file contents, identities, codes and private transfer files out of logs.

For the longer two-account checks, follow the same protocol through `accept` on a new synthetic M9 profile. Use debug for the owner and debug2 for the participant. Start each phase in a new instrumentation process using the same fixture and ID.

1. Run owner `allowExport`, participant `export` and `delayAllow`. Start participant `delayRevoke` asynchronously. When the private participant marker `files/<fixture>-delayRevoke.ready` exists, run owner `revokeExport`, create `files/<fixture>-delayRevoke.continue` in that sandbox and wait for the test to finish. The deadline is 90 seconds. Run participant `refuseExport` and owner `allowExport`. Repeat the two-process sequence with `delayReplace` and owner `replaceExport`. Run owner `revokeExport`. The test requires zero destination bytes after either change and removes its own unpublished file.
2. Owner `archiveSetup`, participant `archiveOffline`, owner `archiveOwner`, participant `archiveLocal`, owner `archiveReset`. Repeat the offline and owner phases and use participant `archiveRemote`.
3. Participant `namesOffline`, owner `namesOwner` and `resumeOwner`, participant `interruptMember` and `namesReconcile`, owner `confirmOwner`, participant `confirmMember`. Check all eight receipts and both reopened workspaces before revoking.
4. Participant `pendingOffline`, owner `endExport`, participant `verifyDenied` and `revokedRestart`. Only the test membership ends. Leave the owner fixture and the private pending change intact.

For a real local picker round trip, choose a new `M8-<16 lowercase hex digits>` for `<fixture>`. Use an unlocked dedicated test user and add `-s <serial>` when necessary. Always verify the name and local destination. Do not select another file.

1. `adb shell mkdir /sdcard/Documents/<fixture>` must succeed on an unused directory.
2. `adb shell am instrument -w -e class io.github.keelmatrix.keelcent.portability.DevicePortabilityTest -e nativePicker true -e phase write -e fixture <fixture> io.github.keelmatrix.keelcent.debug.test/androidx.test.runner.AndroidJUnitRunner`
3. Repeat the instrument command with `-e phase read` and the `debug2.test` runner. The test uses the picker grant only while the activity is alive. It validates a fresh local restore across reopen and removes only its validated test document.
4. `adb shell rmdir /sdcard/Documents/<fixture>` removes the empty test directory. If it fails, investigate without recursive cleanup. The chooser cancellation test is `ui.FileScreenTest#systemDocuments` with `-e systemDocuments true`. The synthetic accessibility check is `ui.QualityScreensTest` with `-e qualityScreens true -e rows 1000`.

Keep this file current with the source map, interaction contracts and verified commands as the project evolves.
