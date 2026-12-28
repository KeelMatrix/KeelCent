# Developing KeelCent

## Build from a clean checkout

Install Git, a JDK 17 distribution and the [Android SDK command-line tools](https://developer.android.com/tools/agents/android-cli/download). Point `JAVA_HOME` at the JDK and `ANDROID_HOME` at the SDK. Make the JDK binaries, Android CLI and SDK platform tools available on your shell's search path. A local `sdk.dir` in the ignored `local.properties` also works for Gradle.

Install the following packages using the SDK package manager. Review the SDK licenses when prompted.

```sh
android --no-metrics sdk install platform-tools
android --no-metrics sdk install platforms/android-37.0
android --no-metrics sdk install build-tools/36.0.0
android --no-metrics sdk install cmdline-tools/latest
```

Use the checked-in Gradle wrapper from the repository root. Examples use `./gradlew`. Use `gradlew.bat` in shells that need the batch launcher. The first build downloads the checksum-pinned distribution and dependencies. Later builds can use `--offline` once those artifacts are cached. The project limits the heap to 2 GiB and uses two workers.

```sh
./gradlew :app:assembleDebug :app:assembleDebug2
./gradlew :app:testDebugUnitTest :app:testDebug2UnitTest
./gradlew :app:lintDebug :app:lintDebug2
```

A clean checkout builds both variants for local use without Firebase configuration, Node.js, Android Studio or an Android emulator. Each variant independently enables Google authentication and synchronization when its own valid client file is present. Adding or removing a file affects only that variant. A malformed file fails the corresponding build. Both builds use the local Android debug certificate. The application namespace is `io.github.keelmatrix.keelcent`. The [release build](release.md) uses the unsuffixed application ID and requires a different project and signing identity.

Room uses KSP. Commit the schema JSON in `app/schemas` with every database change. For a focused check, choose the relevant suite.

| Scope | Host command |
| --- | --- |
| Exact amounts, conversions, balances, budgets and history | `./gradlew :app:testDebugUnitTest --tests 'io.github.keelmatrix.keelcent.data.*'` |
| Persistence, integrity and populated schema upgrades | `./gradlew :app:testDebugUnitTest --tests 'io.github.keelmatrix.keelcent.storage.*'` |
| Account isolation, offline retry, lost acknowledgements and conflict recovery | `./gradlew :app:testDebugUnitTest --tests 'io.github.keelmatrix.keelcent.cloud.SyncTest'` |
| Invitation codes, Google email matching, expiration and single use | `./gradlew :app:testDebugUnitTest --tests 'io.github.keelmatrix.keelcent.cloud.SharingTest'` |
| QR round trips and unrelated payload rejection | `./gradlew :app:testDebugUnitTest --tests 'io.github.keelmatrix.keelcent.ui.InvitationCodeTest'` |

The file-backed Room tests use Robolectric and download Android API 34 libraries on the first run. Synchronization tests use a fake remote and independent databases. Host tests need no physical device, Firebase login or remote project. See the [ledger design](ledger.md) for schema changes and invariants.

## Development variants

| Build | Application ID | APK relative to the repository |
| --- | --- | --- |
| debug | `io.github.keelmatrix.keelcent.debug` | `app/build/outputs/apk/debug/app-debug.apk` |
| debug2 | `io.github.keelmatrix.keelcent.debug2` | `app/build/outputs/apk/debug2/app-debug2.apk` |

## Physical devices

Enable developer options and USB debugging on a test phone. Connect a data cable and approve the computer on the unlocked device. Use `adb devices -l` to confirm the state is `device`. Replace `SERIAL` below with the selected device's serial.

```sh
adb -s SERIAL shell am get-current-user
```

Use the returned number for `USER_ID` to install in the active device profile.

```sh
adb -s SERIAL install --user USER_ID -r app/build/outputs/apk/debug/app-debug.apk
adb -s SERIAL install --user USER_ID -r app/build/outputs/apk/debug2/app-debug2.apk
```

The apps have independent storage. The primary debug and release launchers both say **KeelCent**. The second development launcher says **KeelCent 2**. Use the application ID to distinguish installations. Keep the original debug signing key when updating. If installation reports a signature mismatch, stop and locate the correct key. Uninstalling or clearing data can permanently erase records.

Use a dedicated test profile for every exercise. Never select a personal profile for upload, conflict testing or screen capture.

1. For an upgrade, use the older app to create a USD wallet with 1,000, a grocery limit of 200 and a grocery expense of 12.34. Duplicate the expense and move the copy to Trash. Upgrade in place. Check the balance of 987.66, remaining budget of 187.66, payer, note and deleted copy. Restore the copy and expect expenses of 24.68.
2. In a fresh USD profile with a USD balance of 100, add a KZT wallet with 0. Transfer 10 USD to it, recording 5,000 KZT as the destination amount. Expect 90 USD and 5,000 KZT with zero spending. Record a 2 EUR expense against the USD wallet without a conversion. Check the incomplete balance and report. Edit it to enter 1.25 USD per EUR. Expect 87.50 USD, 5,000 KZT and 2.50 USD in spending. Switch the reporting preference to EUR. Check the original 2 EUR and unchanged wallet balances.
3. Try History search, report drill-downs and budget details in English and Russian. Check both themes, language selection in dialogs and persistence after restarting the app.

After device work, finish any file transfers and close active debugging sessions. If Windows reports that the Android ADB interface is busy, run `adb kill-server` and retry ejecting the device. This stops the local ADB server for all connected devices.

## Local Firestore rule tests

Install Node.js 24 LTS with npm and the [Firebase CLI](https://firebase.google.com/docs/cli) 16.0.1. Use JDK 25 in the Firestore emulator shell and keep JDK 17 for Android builds. Run from the repository root.

```sh
npm install --global firebase-tools@16.0.1
npm --prefix security ci
firebase emulators:exec --only firestore --project demo-keelcent "npm --prefix security test"
```

This starts only the local Firestore service at `127.0.0.1:8088`. The [test suite](../security/rules.test.mjs) uses a disposable demo project, rejects non-loopback connections and seeds its own administrator. It covers verified Google identities, delegation, invitation replay, revoked access, permission escalation, payer and recorder attribution, immutable history and atomic commits. No deployed backend or Android emulator is needed.

## Optional independent development backend

Use your own development project and debug signing certificate. Keep billing disabled on Spark. Leave Analytics, Crashlytics, telemetry and optional CLI data collection off. Keep both development packages separate from production.

### 1. Create the development project

Sign in with `firebase login` and check `firebase login:list`. Complete [two-step verification](https://cloud.google.com/docs/authentication/mfa-requirement) or accept the [Firebase terms](https://console.firebase.google.com/?forceCheckTos=true) when required. Replace `PROJECT_ID` with a unique development ID in every command. Confirm the permanent [database location](https://firebase.google.com/docs/firestore/locations) before creating the default Standard database in Native mode.

```sh
firebase projects:create PROJECT_ID --display-name "KeelCent Dev" --non-interactive
firebase firestore:databases:create "(default)" --location europe-west3 --edition standard --project PROJECT_ID
firebase firestore:databases:get "(default)" --project PROJECT_ID
```

If the Google Cloud project exists but Firebase activation failed, resolve the [account issue](https://firebase.google.com/docs/projects/use-firebase-with-existing-cloud-project) and run `firebase projects:addfirebase PROJECT_ID`. Enable the [Cloud Firestore API](https://console.cloud.google.com/apis/library/firestore.googleapis.com) for that project if required. Confirm the project, region, edition and mode before continuing.

### 2. Deploy rules and indexes

Run the local rule tests above. Review [firestore.rules](../firestore.rules) and [firestore.indexes.json](../firestore.indexes.json). Incremental sync uses the `generation` index. Sent invitations use the composite index on `owner` and `profile`. Row payloads and history snapshots are exempt from indexing. Deploy only to your verified development project and let indexes finish building before testing.

```sh
firebase deploy --only "firestore:rules,firestore:indexes" --project PROJECT_ID
```

### 3. Register both Android variants

Build both apps and run `./gradlew :app:signingReport`. In the [Firebase console](https://console.firebase.google.com/), register both application IDs in the table above and add each signing certificate's SHA-1 and SHA-256 fingerprints. Google requires a unique Android package and SHA-1 pair across OAuth projects.

Enable only the [Google authentication provider](https://firebase.google.com/docs/auth/android/google-signin). Choose a public name and a support email. Create `app/src/debug` and `app/src/debug2` if absent. Replace `DEBUG_APP_ID` and `DEBUG2_APP_ID` with the corresponding Firebase app IDs from the first command.

```sh
firebase apps:list ANDROID --project PROJECT_ID
firebase apps:sdkconfig ANDROID DEBUG_APP_ID --project PROJECT_ID --out app/src/debug/google-services.json
firebase apps:sdkconfig ANDROID DEBUG2_APP_ID --project PROJECT_ID --out app/src/debug2/google-services.json
git check-ignore .firebaserc app/src/debug/google-services.json app/src/debug2/google-services.json
```

All three paths should be ignored. Verify the package, signing fingerprint and web OAuth client in each file. Credential Manager uses the generated `default_web_client_id`. Refresh the files after OAuth or signing changes. For a local-only installation or an update within the same Firebase project, rebuild both APKs and install them with the in-place commands above. Never repoint an installed cloud workspace to a different project. UIDs are project-specific. For a new project use an independent installation and [manual transfer](portability.md). Never commit client files, tokens, local settings, keys, debug logs or device captures.

### 4. Initialize the instance administrator

The bootstrap verifies a direct, unconditional `roles/owner` binding for the individual Google user. Group, inherited and conditional grants do not qualify. Use the [Google Cloud CLI](https://cloud.google.com/sdk/docs/install) with the Google account that owns the development project. Run `gcloud auth login` and verify the active account with `gcloud auth list`. Confirm the project and owner before running the bootstrap. Pipe the short-lived token directly to the helper without saving it, printing it or pasting it into a command.

```sh
gcloud auth print-access-token | node security/admin.mjs PROJECT_ID
```

The trusted bootstrap sets `instance/administrator.googleSubject`. The Android client cannot write this marker. The administrator can open **Sharing and invitations → Cloud profile creation**, check a verified Google email and grant or revoke creation rights. This grants no administrative powers or access to anyone else’s ledger. Revoking creation rights leaves existing ownership intact.

### 5. Test one account across two installations

Use a phone with Google Play services. Sign in with the same administrator account in both variants. Relaunch each to check session persistence.

1. In one variant, move a synthetic device profile into the signed-in workspace and verify it stays local. Separately confirm Link and upload. Confirm it arrives once in the other app with balances, quotes, budgets, archives and Trash intact. Edit a note on the second app and check the first app.
2. Disconnect the device from the network. Record another expense. Stop the edited app with `adb -s SERIAL shell am force-stop --user USER_ID io.github.keelmatrix.keelcent.debug`, substituting the correct variant ID. Reopen offline and check the pending change. Reconnect and confirm the other app receives exactly one copy.
3. Pause automatic sync in one variant. Edit different transactions on the two sides and resume. Both changes should survive. Repeat with competing edits to the same transaction. Let the online variant finish syncing, then resume the paused one. Resolve the conflict, verify convergence and check the owner’s private local recovery copy.
4. Sign out and switch accounts. Bound profiles should disappear, including recovery copies. Unbound device profiles reappear only when signed out. Sign back in with the original user and check the linked profile.

### 6. Test sharing with two Google accounts

Keep the synthetic cloud profile open in **debug** as its owner. Switch **debug2** to a different verified Google account on the same backend. Sharing controls require a connection. Open **Sharing and invitations** from Settings or the signed-in setup screen if there are no profiles yet.

1. In **debug**, choose **Invite a member** and enter the second account’s email. The app creates a single-use code valid for 24 hours. It sends no email. Try **Copy code**, **Share code** and **Share QR image** with a trusted destination. Android grants temporary read access to a single randomly named PNG in the private cache. Keep codes and QR images out of logs, issues and Git.
2. In **debug2**, select **Join with a code or QR**. Paste the code or pick an image of the QR code. ZXing decodes the selected image on the device. Review and accept the invitation. Confirm that only the invited profile appears, the owner sees the member’s email, and the member can view records but cannot edit them. Try reusing the code. Use separate invitations to test declining and revoking.
3. In **debug**, select the member, choose a preset or adjust individual permissions, then confirm **Save permissions**. Test the boundaries below. A delegated permission manager can change another member’s permissions only within their own grants. The owner retains permanent access.

| Preset | Access |
| --- | --- |
| Viewer | Read the profile |
| Contributor | Viewer plus creating transactions and editing, deleting or restoring their own |
| Editor | Contributor plus editing, deleting or restoring transactions created by others |
| Manager | All listed permissions, including member management, recurrence and transaction export and backup |

4. Give the member Contributor access and link an active payer. Record an expense in **debug2**, choose a different payer and check **Recorded by** and **Change history** on both sides. The authenticated recorder determines own-transaction rights. A payer is a financial label. Delete and restore the expense, then compare history. Older transactions may have unknown attribution. Competing local changes superseded during member conflict resolution stay marked in history while access remains.
5. Sync pending edits first. Test **Remove member** and verify the member loses access after reconnecting. Invite them again with a fresh code, disable viewing and check **Profiles you joined → Leave**. Historical transactions remain with the owner. Sign out of each app and verify that neither account’s private profiles are visible.

### 7. Verify planning and exchange rates

Use [the rate guide](exchange-rates.md) to verify live rates separately from deterministic currency tests. Version 1.0.0 retains format 3 and uses Room schema 8. Apply the tested development rules when upgrading the two clients. The existing generation indexes and payload exemptions also cover plans, schedules and skips.

1. Record an expense in another currency. Accept a dated estimate, refresh rates, reopen the entry and confirm the saved value has stayed fixed. Replace it with the actual settlement and inspect the journal. Try a missing conversion offline.
2. Add a recurring payment starting in the future. Confirm the preview leaves balances alone. Skip one date, pause, resume and change the amount. Check historical entries before and after editing an individual occurrence. Historical start dates can create real postings. Use only an isolated test profile.
3. Create overlapping profile, parent and child limits. Check that one expense appears once in the overall total. Open a weekly, monthly, yearly or custom period, review the drill-down and inspect **Limit history** after a change. Test rollover and a missing currency conversion.
4. For reproducible two-device scheduling, use [the shared recurring test](../AGENTS.md#shared-recurring-test). It exercises a leap-year month-end using a controlled instant without altering Android time. Verify that the member can manage the schedule only with the appropriate grant.

### 8. Verify reports

Run `./gradlew :app:testDebugUnitTest --tests '*AnalyticsTest' --tests '*PeriodsTest' --tests '*CombinedFilterTest' --tests '*FilterStoreTest' --tests '*HistoryFilterTest' --tests '*ReportQueryTest' --tests '*BudgetPlanTest'`. Use the [definitions](reports.md) when checking rounding and elapsed-period comparisons.

Use only isolated data. Build the primary app and instrumentation packages with `./gradlew :app:assembleDebug :app:assembleDebugAndroidTest`. Follow the device installation steps above. Install the test runner using `adb -s SERIAL install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk`. With the phone unlocked and no form in progress, run `adb -s SERIAL shell am instrument -w -e class io.github.keelmatrix.keelcent.ui.ReportScreenTest -e reportScreens true io.github.keelmatrix.keelcent.debug.test/androidx.test.runner.AndroidJUnitRunner`. Add `-e capture true` before the runner to write synthetic window captures to the private app cache. The test temporarily renders an in-memory February 2024 ledger. It never writes that fixture to a real profile, changes the system clock or alters language and theme preferences.

1. Check **Reports** with a quiet day, an empty profile and a multi-year selection. Compare a leap month against an explicit custom range. Inspect the first and last buckets.
2. Select accounts, categories, payers, creators, types, original currencies, amounts, conversion state and entry method. Save combinations with and without pinned dates. Reopen the app and check them again. Switch profiles and verify isolation.
3. Select a ring segment, an earlier point and a cash flow bar. Open each value in History. Confirm the entries match the measure. Back should restore the chart. Check a transfer in both native account timelines.
4. Check report masking and unmasking, English and Russian, both themes and large font sizes. Inspect missing conversion indicators and the affected transaction list. Verify archived categories, a stopped limit and a repeated period with rollover.

### 9. Verify data portability

Read [the procedure and safety notes](portability.md) before testing. Use only isolated synthetic data. The host suite covers both CSV delimiters, JSON, saved queries, report drill-downs, permission revocation, corrupted files, exact money, 50,000 transactions with 50,000 history events, rollback and a populated database upgrade. Run `./gradlew :app:testDebugUnitTest --tests '*portability.*' --tests '*MigrationTest'`.

Build both app variants. Build instrumentation separately using `./gradlew :app:assembleDebugAndroidTest` and `./gradlew -PdeviceVariant=debug2 :app:assembleDebug2AndroidTest`. Install each app with the procedure above, then each matching instrumentation APK with `adb -s SERIAL install -r -t app/build/outputs/apk/androidTest/VARIANT/app-VARIANT-androidTest.apk`. Replace VARIANT with debug or debug2. Unlock the test device and leave both apps in the background.

For the bilingual screen test run `adb -s SERIAL shell am instrument -w -e class io.github.keelmatrix.keelcent.ui.FileScreenTest -e fileScreens true io.github.keelmatrix.keelcent.debug.test/androidx.test.runner.AndroidJUnitRunner`. Add `-e capture true` before the runner for optional synthetic window captures and two sample CSV files in the private debug cache. This test substitutes an empty activity and a private content URI. The separate `systemDocuments` check in [the device procedures](quality-history.md#samsung-checks) opens and cancels the native dialogs. Manually verify destination-specific writes and read grants with a synthetic fixture before distribution.

For the cross-APK test replace FIXTURE everywhere with **one new** value consisting of M8- and 16 random lowercase hexadecimal digits. Use the same value for both phases. Test databases are separate from the app ledgers. The private cache files contain synthetic records only.

1. Write using `adb -s SERIAL shell am instrument -w -e class io.github.keelmatrix.keelcent.portability.DevicePortabilityTest -e phase write -e fixture FIXTURE io.github.keelmatrix.keelcent.debug.test/androidx.test.runner.AndroidJUnitRunner`. Require one passing test.
2. Prepare the destination using `adb -s SERIAL shell run-as io.github.keelmatrix.keelcent.debug2 mkdir -p cache/invitation-qr`. Verify `adb -s SERIAL shell run-as io.github.keelmatrix.keelcent.debug2 test ! -e cache/invitation-qr/FIXTURE.json` exits successfully. Never replace an existing file.
3. Use a byte-preserving shell pipeline with `adb -s SERIAL exec-out run-as io.github.keelmatrix.keelcent.debug cat cache/invitation-qr/FIXTURE.json | adb -s SERIAL shell -T "run-as io.github.keelmatrix.keelcent.debug2 sh -c 'set -C && cat > cache/invitation-qr/FIXTURE.json'"`. Do not print the document or copy any other file. Compare `adb -s SERIAL shell run-as io.github.keelmatrix.keelcent.VARIANT sha256sum cache/invitation-qr/FIXTURE.json` for both variants.
4. Read using `adb -s SERIAL shell am instrument -w -e class io.github.keelmatrix.keelcent.portability.DevicePortabilityTest -e phase read -e fixture FIXTURE io.github.keelmatrix.keelcent.debug2.test/androidx.test.runner.AndroidJUnitRunner`. Require one passing test. This verifies reporting, balances, remapped references, local access isolation, consumed occurrences and persistent duplicate detection after reopening Room.

## Optional Codex integration

The [official Firebase plugin](https://firebase.google.com/docs/ai-assistance/mcp-server) includes MCP. Run `codex plugin marketplace add firebase/agent-skills` and `codex plugin add firebase@firebase`, then restart Codex in the directory containing `firebase.json`. Verify account and project before cloud operations.

## Check resumable synchronization

Follow the [capacity and recovery guide](synchronization.md). Use `./gradlew :app:testDebugUnitTest --tests '*DownloadTest' --tests '*DownloadScaleTest' --tests '*SyncCapacityTest' --tests '*FreshCommitTest'` for cursor, permission, acknowledged-write and simulated quota checks. Keep high-volume operations on local fixtures. Use the local rules emulator to check first upload, continuation, cursor ties and permission changes. The opt-in two-account device fixture caps each page at six documents so a small profile can exercise real cursor queries. Always use a new isolated fixture and the designated development environment.

### Resume a download after process termination

Use only the second development app on an authorized test device. Install its [matching instrumentation APK](../AGENTS.md#opt-in-physical-device-verification) first. Finish any edits before starting. The [test](../app/src/androidTest/java/io/github/keelmatrix/keelcent/cloud/InterruptedDownloadTest.kt) uses a separate Room database and simulated remote. Substitute the active device and user from [Physical devices](#physical-devices). Replace FIXTURE with a fresh `M9-` followed by 16 random lowercase hex digits. Reuse that value for both phases.

1. Start staging with `adb -s SERIAL shell am instrument --user USER_ID -w -e class io.github.keelmatrix.keelcent.cloud.InterruptedDownloadTest -e interruption stage -e fixture FIXTURE io.github.keelmatrix.keelcent.debug2.test/androidx.test.runner.AndroidJUnitRunner`.
2. Wait for `M9_UNCOMMITTED`. The first page has committed. In a second terminal, run `adb -s SERIAL shell am force-stop --user USER_ID io.github.keelmatrix.keelcent.debug2` within 90 seconds. The first instrumentation process should stop.
3. Run `adb -s SERIAL shell am instrument --user USER_ID -w -e class io.github.keelmatrix.keelcent.cloud.InterruptedDownloadTest -e interruption verify -e fixture FIXTURE io.github.keelmatrix.keelcent.debug2.test/androidx.test.runner.AndroidJUnitRunner`. Require a passing test. It checks that the first resumed query uses the saved cursor, then verifies the complete ledger and history.

## Quality review

Use the [test map](../AGENTS.md#checks) and [engineering evidence](quality-history.md) for the physical UI harness, fault injection, scale measurements and resource budgets. Rebuild and check [third-party notices](licences.md) after dependency changes. For a local-only clone without Firebase, verify both APKs before adding the two ignored client files.
