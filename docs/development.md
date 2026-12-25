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

Use the checked-in Gradle wrapper from the repository root. Examples use `./gradlew`. Use `gradlew.bat` in shells that need the batch launcher. The first build downloads the checksum-pinned distribution and dependencies. Later builds can use `--offline` once those artifacts are cached. The wrapper limits the heap to 2 GiB and uses two workers.

```sh
./gradlew :app:assembleDebug :app:assembleDebug2
./gradlew :app:testDebugUnitTest :app:testDebug2UnitTest
./gradlew :app:lintDebug :app:lintDebug2
```

Local builds require no Firebase configuration, Node.js, service account, Android Studio or emulator. Both use the local Android debug certificate. The application namespace is `io.github.keelmatrix.keelcent`. The unsuffixed production ID is reserved.

Room generates Kotlin code with KSP. Keep the exported schema JSON under `app/schemas` in Git. For domain tests run `./gradlew :app:testDebugUnitTest --tests 'io.github.keelmatrix.keelcent.data.*'`. For persistence and migration tests run `./gradlew :app:testDebugUnitTest --tests 'io.github.keelmatrix.keelcent.storage.*'`. These file-backed tests use Robolectric with Android API 34 libraries downloaded on the first run. No physical device is required for the host tests.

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

The apps have independent storage. Keep the original debug signing key when updating. If installation reports a signature mismatch, stop and locate the correct key. Uninstalling or clearing data can permanently erase records.

Use a dedicated test profile to verify each upgrade. Set an opening balance of 1,000, a grocery limit of 200 and a grocery expense of 12.34. Expect 987.66 in the profile and 187.66 left in the budget. Duplicate the expense and move the copy to Trash. After a process restart and an in-place update, check the same amounts and restore the copy. Expect expenses of 24.68. Transfer 30 to a second wallet that started at zero. The profile should still show 975.32 and the two wallets should show 945.32 and 30.

Test changing a profile, all three transaction types, History search and report drill-downs. Check English and Russian, both themes, language changes inside dialogs and relaunch. The first update from version 0.1.0 keeps interface preferences. The earlier sample records were transient and are never imported. See the [ledger design](ledger.md) for migration rules.

## Optional Firebase infrastructure

Only follow these steps to prepare a separate backend for future development. The offline application does not read these files or connect to Firebase.

1. Install Node.js 24 LTS with npm. Run `npx -y firebase-tools@latest login` with your own account, decline optional data collection and Gemini, then check `npx -y firebase-tools@latest login:list`. Complete [two-step verification](https://cloud.google.com/docs/authentication/mfa-requirement) if prompted and review the [Firebase terms](https://console.firebase.google.com/?forceCheckTos=true).
2. Replace `PROJECT_ID` below with a unique ID. Use Spark without billing, Analytics or Crashlytics. If project creation succeeds but Firebase activation fails, resolve the [account issue](https://firebase.google.com/docs/projects/use-firebase-with-existing-cloud-project) and run `npx -y firebase-tools@latest projects:addfirebase PROJECT_ID` for that project.
3. Select your project in the [Cloud Firestore API library](https://console.cloud.google.com/apis/library/firestore.googleapis.com) after creation and enable the API if needed. Allow a few minutes for activation. Confirm the permanent [Frankfurt location](https://firebase.google.com/docs/firestore/locations) before creating the default Standard database in Native mode. Deploy the deny-all rules **only to the new project**.

```sh
npx -y firebase-tools@latest projects:create PROJECT_ID --display-name "KeelCent Dev" --non-interactive
npx -y firebase-tools@latest use PROJECT_ID --alias default
npx -y firebase-tools@latest firestore:databases:create "(default)" --location europe-west3 --edition standard --project PROJECT_ID
npx -y firebase-tools@latest deploy --only firestore:rules --project PROJECT_ID
npx -y firebase-tools@latest firestore:databases:get "(default)" --project PROJECT_ID
```

4. Build both debug variants and run `./gradlew :app:signingReport`. Register their application IDs in your [Firebase console](https://console.firebase.google.com/). Add the corresponding SHA-1 and SHA-256 fingerprints to each app. Use your own debug key. Google requires unique Android package and SHA-1 pairs across OAuth projects.
5. Enable only [Google Sign-In](https://firebase.google.com/docs/auth/android/google-signin) under Authentication. Choose a public name and support email. Create `app/src/debug` and `app/src/debug2` if absent. Replace the app ID placeholders with the **Firebase** IDs returned by the first command.

```sh
npx -y firebase-tools@latest apps:list ANDROID --project PROJECT_ID
npx -y firebase-tools@latest apps:sdkconfig ANDROID DEBUG_APP_ID --project PROJECT_ID --out app/src/debug/google-services.json
npx -y firebase-tools@latest apps:sdkconfig ANDROID DEBUG2_APP_ID --project PROJECT_ID --out app/src/debug2/google-services.json
git check-ignore .firebaserc app/src/debug/google-services.json app/src/debug2/google-services.json
```

All three paths should be ignored. Check the matching package, Android OAuth fingerprint and web OAuth client in each file. Refresh the files after OAuth or signing changes. Never commit client files, credentials, local settings, debug logs or keys.

For optional Codex integration, the [official Firebase plugin](https://firebase.google.com/docs/ai-assistance/mcp-server) includes MCP. Run `codex plugin marketplace add firebase/agent-skills` and `codex plugin add firebase@firebase`, then restart Codex in the directory containing `firebase.json`. Verify account and active project before cloud operations.
