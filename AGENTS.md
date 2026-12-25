# KeelCent contributor guide for agents

## Scope and safety

This repository contains a Kotlin Android app and a separate deny-all Firestore configuration. Milestone 2 is an offline UI prototype. Keep financial data in memory. Do not introduce authentication, cloud access, production resources, monitoring, billing, CI/CD or persistent financial records. Never deploy or change cloud resources as part of an app build. Treat user instructions for the current milestone as authoritative.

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

## Source map

Start under `app/src/main/java/io/github/keelmatrix/keelcent/`. Unit tests mirror that package in `app/src/test/java/`.

* `data/Ledger.kt` defines positive minor-unit entries, reference checks, ordering, account balances and the fixed demo conversion. Transfers require distinct accounts and affect neither income nor spending. Aggregate displayed entries so the rows reconcile with totals.
* `data/SampleRepository.kt` seeds three profiles relative to the supplied local date, including three completed months. Each update validates the profile and replaces an immutable snapshot.
* `data/HistoryFilter.kt` provides shared date, type, category, member and text search. Apply the same filters for chart drill-downs and History.
* `MainActivity.kt` owns edge-to-edge bars and the selected locale. `KeelViewModel.kt` owns session updates, reactive profile snapshots and device-only interface preferences. At the sample rate, one US cent equals 500 tiyn. Store the UI session in tiyn and convert individual amounts before summing them for display. Never write a rounded display profile back to the repository.
* `ui/Design.kt` contains Indigo colors, typography, category icons, avatars and locale-aware formatters. `ui/KeelApp.kt` owns tab state, modal routes, back behavior and filtered History navigation. Keep destination data scoped to the active profile. `ui/Home.kt` shows account totals, monthly flows, budgets, recent activity and members.
* Set the locale in `MainActivity.attachBaseContext` so separate dialog and popup windows inherit it. Recreate the activity on a language change while retaining the ViewModel. Check a profile picker and the date dialog in the chosen language when the device language differs.
* `ui/History.kt` groups and filters. Allow filters to wrap so drill-down categories stay visible. `ui/Transactions.kt` renders shared rows and transaction details. `ui/AddTransaction.kt` contains the keypad, type controls, favorite and recent shortcuts, account chooser, date and note editors. A draft has ID zero until the ViewModel assigns a unique ID.
* `ui/Reports.kt` computes period summaries and renders the ring, member/category breakdowns and comparison bars. The ring selects a segment. Its center and the matching rows drill into History. `ui/Budgets.kt` owns monthly limits and decimal parsing. Zero disables a category limit. Spending with no limit still counts toward overall spend.
* `ui/Settings.kt` manages profiles, accounts, favorite categories, display currency, language and appearance. Profiles, accounts, limits and entries reset with the process. No sample notes or names belong in preferences.
* Under `app/src/main/res`, keep the matching English `values` and Russian `values-ru` XML files synchronized. Separate files cover history, reports, budgets and entry. The debug2 launcher label override lives in `app/src/debug2/res/values`. Never stage an entire variant directory, which may contain a personal Firebase configuration.

## Checks

Run from the repository root with the host's Gradle wrapper launcher. For a build-only change, start with `./gradlew :app:checkDebugAarMetadata :app:checkDebug2AarMetadata`.

For balances and sample integrity use `./gradlew :app:testDebugUnitTest --tests io.github.keelmatrix.keelcent.data.SampleRepositoryTest`. For filtering use `./gradlew :app:testDebugUnitTest --tests io.github.keelmatrix.keelcent.data.HistoryFilterTest`. Both run in `./gradlew :app:testDebugUnitTest --tests 'io.github.keelmatrix.keelcent.data.*'`.

For entry parsing, keyboard boundaries and money formatting use `./gradlew :app:testDebugUnitTest --tests io.github.keelmatrix.keelcent.ui.AmountTest`. Use `./gradlew :app:processDebugResources :app:processDebug2Resources` for resource changes. Reports are under `app/build/reports/`.

### Full verification

* Run `./gradlew :app:assembleDebug :app:assembleDebug2 :app:testDebugUnitTest :app:testDebug2UnitTest :app:lintDebug :app:lintDebug2 --continue --no-scan`. Inspect `app/build/test-results/testDebugUnitTest` and `testDebug2UnitTest` for failures. Check `app/build/reports/lint-results-debug.txt` and `lint-results-debug2.txt`. The second build type explicitly enables host tests in `androidComponents`.
* Inspect `apksigner verify --print-certs app/build/outputs/apk/debug/app-debug.apk` and `aapt2 dump badging app/build/outputs/apk/debug/app-debug.apk` locally. Substitute `debug2/app-debug2.apk` for the second build. Verify the intended application IDs, version, SDK levels and distinct launcher labels. Do not publish personal certificate values.
* Debug-only Compose previews live in `app/src/debug/java/io/github/keelmatrix/keelcent/ui/Previews.kt`. With the Android CLI, render a narrow Russian entry screen using `android --no-metrics preview render :app --fqn=io.github.keelmatrix.keelcent.ui.PreviewsKt.AddLight`. Repeat the flag for `AddDark`, `HomeLight`, `HomeDark`, `HistoryDark`, `ReportsLight`, `BudgetsLight` and `SettingsDark`. Use an output directory outside the checkout. These previews freeze the sample date and skip system bars.
* Follow the physical installation guide in `docs/development.md`. Select only the authorized serial. Confirm KeelCent is foreground before capturing the screen and filter logcat to its process. Verify add, account-to-account transfer, report drill-down, filtering, language and theme persistence after restart. Never treat a host preview as proof of phone behavior.

### Device checks

Use the `SERIAL` and active `USER_ID` from the development guide. Launch the second app with `adb -s SERIAL shell am start --user USER_ID -W -n io.github.keelmatrix.keelcent.debug2/io.github.keelmatrix.keelcent.MainActivity`. Substitute `.debug` for the first app. Get the running process with `adb -s SERIAL shell pidof -s io.github.keelmatrix.keelcent.debug2`, then use that number in `adb -s SERIAL logcat -d --pid=PID`. Refresh the process ID after a restart. Avoid unrelated logs and never clear device logs.

On a fresh household, add a small grocery expense. Check that the balance and remaining budget drop by that amount and that History, Reports and the category agree. Drill into Groceries and verify the selected category is visible with the month and type. Switch to the Almaty profile, then confirm a transfer leaves aggregate balance and spending unchanged. Check language switching in both directions, including modal sheets. Record gaps honestly.

Keep this file current with the source map, interaction contracts and verified commands as the project evolves.
