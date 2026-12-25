# KeelCent contributor guide for agents

## Scope and safety

Milestone 3 covers the offline financial engine and durable local records. The owner approved Room, the data model, all ten product recommendations and version 0.2.0. Preserve the Indigo interface, both languages, themes and side-by-side variants. Never change cloud infrastructure, deploy rules or add authentication, synchronization, production resources, monitoring, billing or CI/CD in this milestone.

**Standing rule for every milestone.** Once the user approves a milestone's scope, complete implementation, debugging, tests, documentation, validated commits, pushes and delivery autonomously. Make reasonable decisions independently and explain them transparently. Avoid intermediate approval checkpoints. Ask only for genuine blockers, necessary human actions or authorization beyond the agreed scope. Stop after delivering the verified milestone and await approval for the next one.

* Fresh installs start without financial records. Keep sample ledgers in tests and development previews only. Preserve user interface preferences through upgrades. Never turn prototype examples into user records.
* Preserve amounts in their original currency with exact fractional precision. Remove the fixed conversion and universal storage currency. No invented exchange rates. Keep transfers atomic, within one profile, and out of income and spending.
* Preserve history through archival and recoverable transaction deletion. Treat changes to referenced records carefully. Never use destructive migration, clear application data or uninstall to make a test pass. Document schema versions, migrations and verified test commands as implementation progresses.
* Keep authentication and reconciliation for Milestone 4, sharing and permissions for 5, currency exchange and advanced budgeting for 6, enhanced analytics for 7, exports and backups for 8, hardening for 9 and production distribution for 10. Distinguish scheduled features from defects and actual limitations. Wait for explicit approval before Milestone 4.

* Start with the relevant files below. Avoid broad scans, sibling repositories, repeated equivalent commands and unrelated edits. Limit routine repository state checks to four commands. Use RTK where helpful, especially for noisy output, and bound fallback logs to relevant errors.
* Use the installed Caveman skills when relevant for concise communication, review, commits and summaries. Never compress instructions, source or project configuration. Keep public docs platform-neutral. Present user-facing commands as one-liners.
* Work autonomously on reversible, requested changes. Explain consequential decisions first and ask before destructive actions, new paid services or scope changes. Never add compatibility behavior unless explicitly requested.
* Keep Firebase client files, project aliases, credentials, signing keys, local SDK paths and device captures out of Git. No private identifiers in examples. Never read or print secrets to debug a build.
* Commit validated increments and push to `origin/main` as KeelMatrix, using the repository's configured GitHub identity for both author and committer. Verify attribution. No co-authors, tags, releases, workflows or CI triggers. Never discard existing work. Await milestone approval before starting the next one.

## Build boundaries

Read `docs/development.md` for the portable toolchain, side-by-side APKs, devices and optional independent Firebase setup. Use JDK 17, the installed Android SDK and the pinned wrapper. No Android Studio or emulators. Keep builds lightweight and avoid concurrent Gradle invocations on constrained hosts.

* `settings.gradle.kts`, `build.gradle.kts` and `app/build.gradle.kts` configure repositories, built-in Kotlin, Compose, SDK levels and build types. Keep both development application IDs and distinct launcher names. Never wire production credentials into either.
* `gradle.properties` caps workers and JVM heap. The first build needs access to Google's Maven repository and Maven Central. Use `--offline` only once dependencies are cached.
* `firebase.json` and `firestore.rules` are separate infrastructure. Do not loosen rules to make a demo work.

## Ledger decisions

Read `docs/ledger.md` before changing the schema, a currency or a financial invariant. Version 0.2.0 uses schema 2. Migration 1 to 2 adds the chronological index. The first database upgrade was exercised on a populated development build. The migration test opens records from the actual committed version 1 schema.

Preserve one currency per profile through Milestone 5. Treat profile default currency and display language independently. Nonzero opening balances, budgets or entries including Trash lock the profile currency. Negative balances are valid. Confirm opening corrections. Require one active account and a local owner. A payer label grants no permissions. Include archived account balances and let restoration retain historical references. Retain Trash until a later approved retention policy.

## Source map

Start under `app/src/main/java/io/github/keelmatrix/keelcent/`. Unit tests mirror that package in `app/src/test/java/`.

* `data/Ledger.kt` defines profile snapshots, checked totals, UUID keys, transaction times, accounts and currency scales. `data/Finance.kt` supplies editable bilingual starter categories and validates references, amounts, transaction edits and restorations. `data/LedgerRepository.kt` defines the repository contract and typed mutations. Keep this package Android-independent.
* `storage/Entities.kt` defines identities, the device actor, profiles, members, accounts, categories, entries, budgets and favorites. `storage/KeelDatabase.kt` declares Room and its DAO. `storage/LedgerStore.kt` maps SQL rows to domain snapshots and writes only changed children in one transaction. Resolve the actual profile and check its revision inside every write. Advance the parent revision for every child mutation. Collectors observe the parent and reuse unchanged snapshots.
* Keep exported schemas under `app/schemas`. Increment the Room version on schema changes, retain older exports, register a migration and test existing populated ledgers. Never silence a missing migration by dropping data.
* `data/HistoryFilter.kt` provides shared date, type, category, member and text search. Apply the same filters for chart drill-downs and History.
* `MainActivity.kt` owns edge-to-edge bars and the selected locale. `KeelViewModel.kt` currently owns session updates, profile snapshots and interface preferences. Keep financial calculations independent of Compose and separate financial records from device preferences. Handle loading, empty, ready and failure states explicitly.
* `ui/Design.kt` contains Indigo colors, typography, category icons, avatars and locale-aware formatters. `ui/KeelApp.kt` owns tab state, modal routes, back behavior and filtered History navigation. Keep destination data scoped to the active profile. `ui/Home.kt` shows account totals, monthly flows, budgets, recent activity and members.
* Set the locale in `MainActivity.attachBaseContext` so separate dialog and popup windows inherit it. Recreate the activity on a language change while retaining the ViewModel. Check a profile picker and the date dialog in the chosen language when the device language differs.
* `ui/History.kt` groups and filters. Allow filters to wrap so drill-down categories stay visible. `ui/Transactions.kt` renders shared rows and transaction details. `ui/AddTransaction.kt` contains the keypad, type controls, favorite and recent shortcuts, account chooser, date and note editors. New drafts use an empty ID and revision zero. Assign a new UUID on save. For edits, preserve the ID and require the original revision.
* `ui/Reports.kt` computes period summaries and renders the ring, member/category breakdowns and comparison bars. The ring selects a segment. Its center and the matching rows drill into History. `ui/Budgets.kt` owns monthly limits and decimal parsing. Zero disables a category limit. Spending with no limit still counts toward overall spend.
* `ui/Settings.kt` routes management sheets. `ui/Onboarding.kt` handles setup and currency. `ui/ManagementRecords.kt` manages profiles, accounts and local payers. `ui/ManagementCategories.kt` edits category trees, icons, colours and favorites. A preference change must never reinterpret historical amounts. No financial notes or names belong in preferences.
* Under `app/src/main/res`, keep the matching English `values` and Russian `values-ru` XML files synchronized. Separate files cover history, reports, budgets and entry. The debug2 launcher label override lives in `app/src/debug2/res/values`. Never stage an entire variant directory, which may contain a personal Firebase configuration.

## Checks

Run from the repository root with the host's Gradle wrapper launcher. For a build-only change, start with `./gradlew :app:checkDebugAarMetadata :app:checkDebug2AarMetadata`.

For balances, validation and exact amounts use `./gradlew :app:testDebugUnitTest --tests io.github.keelmatrix.keelcent.data.FinanceTest`. For filtering use `./gradlew :app:testDebugUnitTest --tests io.github.keelmatrix.keelcent.data.HistoryFilterTest`. Both run in `./gradlew :app:testDebugUnitTest --tests 'io.github.keelmatrix.keelcent.data.*'`.

For entry parsing, keyboard boundaries and money formatting use `./gradlew :app:testDebugUnitTest --tests io.github.keelmatrix.keelcent.ui.AmountTest`. Use `./gradlew :app:processDebugResources :app:processDebug2Resources` for resource changes. Reports are under `app/build/reports/`.

For file-backed SQLite tests use `./gradlew :app:testDebugUnitTest --tests io.github.keelmatrix.keelcent.storage.LedgerStoreTest`. Robolectric uses a private temporary database and Android API 34 libraries. The first run downloads those artifacts. Keep each test isolated from user data.

### Full verification

* Run `./gradlew :app:assembleDebug :app:assembleDebug2 :app:testDebugUnitTest :app:testDebug2UnitTest :app:lintDebug :app:lintDebug2 --continue --no-scan`. Inspect `app/build/test-results/testDebugUnitTest` and `testDebug2UnitTest` for failures. Check `app/build/reports/lint-results-debug.txt` and `lint-results-debug2.txt`. The second build type explicitly enables host tests in `androidComponents`.
* Inspect `apksigner verify --print-certs app/build/outputs/apk/debug/app-debug.apk` and `aapt2 dump badging app/build/outputs/apk/debug/app-debug.apk` locally. Substitute `debug2/app-debug2.apk` for the second build. Verify the intended application IDs, version, SDK levels and distinct launcher labels. Do not publish personal certificate values.
* Debug-only Compose previews live in `app/src/debug/java/io/github/keelmatrix/keelcent/ui/Previews.kt`. With the Android CLI, render a narrow Russian entry screen using `android --no-metrics preview render :app --fqn=io.github.keelmatrix.keelcent.ui.PreviewsKt.AddLight`. Repeat the flag for `AddDark`, `HomeLight`, `HomeDark`, `HistoryDark`, `ReportsLight`, `BudgetsLight` and `SettingsDark`. Use an output directory outside the checkout. These previews freeze the sample date and skip system bars.
* Follow the physical installation guide in `docs/development.md`. Select only the authorized serial. Confirm KeelCent is foreground before capturing the screen and filter logcat to its process. Verify add, account-to-account transfer, report drill-down, filtering, language and theme persistence after restart. Never treat a host preview as proof of phone behavior.

For the schema path run `./gradlew :app:testDebugUnitTest --tests io.github.keelmatrix.keelcent.storage.MigrationTest`. For the full storage package use `./gradlew :app:testDebugUnitTest --tests 'io.github.keelmatrix.keelcent.storage.*'`. Verify expense parent drill-downs with a child category. Extra previews `AddSingle` and `EditExpense` cover a single-account profile and a transaction edit.

### Device checks

Use the `SERIAL` and active `USER_ID` from the development guide. Launch the second app with `adb -s SERIAL shell am start --user USER_ID -W -n io.github.keelmatrix.keelcent.debug2/io.github.keelmatrix.keelcent.MainActivity`. Substitute `.debug` for the first app. Get the running process with `adb -s SERIAL shell pidof -s io.github.keelmatrix.keelcent.debug2`, then use that number in `adb -s SERIAL logcat -d --pid=PID`. Refresh the process ID after a restart. Avoid unrelated logs and never clear device logs.

Use an isolated test profile and synthetic records on the authorized device. Verify empty setup, expenses, income, transfers between two accounts, editing, duplication, deletion, restoration, archival and budget totals. Check matching filters and sums across Home, History, Reports and budgets. Confirm profile isolation and that language switching includes modal sheets. Verify committed records after process termination, relaunch and an in-place update signed with the same key. Use a populated database before the update. A first install over the prototype alone cannot prove database retention. Record what was actually tested.

Keep this file current with the source map, interaction contracts and verified commands as the project evolves.
