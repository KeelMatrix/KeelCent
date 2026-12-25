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

No Firebase configuration, Node.js, service account, Android Studio or emulator is required to build or run this prototype. Both builds use the local Android debug certificate. The application namespace is `io.github.keelmatrix.keelcent`. The unsuffixed production ID is reserved.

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

The apps have independent storage. Test changing a profile, adding all three transaction types, searching History and opening a report breakdown. Compare balances before and after transfers. Verify both languages and appearance modes, including after relaunch. In-memory finances reset with the process. Currency selection uses a fixed sample rate of 500 KZT per USD.

## Optional Firebase infrastructure

Only follow these steps to prepare a separate backend for future development. The prototype does not read the files or connect to Firebase.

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
