# Windows development setup

Run the examples in PowerShell 7 at the repository root. Each command fits on one line. Use a fresh Firebase project and test data for your own development.

## Local tools

Install Git, JDK 17, the [Android CLI](https://developer.android.com/tools/agents/android-cli/download) and Node.js 24 LTS with npm. Set `JAVA_HOME` to the JDK and `ANDROID_HOME` to your SDK directory. Put the JDK's `bin`, the Android CLI and the SDK's `platform-tools` on `PATH`. Check `java -version` and `android --no-metrics --version`. Android Studio, an emulator and a global Gradle installation are unnecessary.

Install missing SDK packages. Review any licenses presented by the Android CLI.

```powershell
'platform-tools','platforms/android-37.0','build-tools/36.0.0','cmdline-tools/latest' | ForEach-Object { android --no-metrics --sdk="$env:ANDROID_HOME" sdk install $_ }
```

### Verify the build environment

```powershell
.\gradlew.bat help --no-scan
```

The first run downloads a checksum-pinned Gradle distribution. Subsequent checks can use `--offline`. The project limits Gradle to two workers and a 2 GiB heap. Kotlin compilation will share that process. Gradle exits after each invocation.

Milestone 1 contains only the root build. The command above checks the wrapper and settings. Once the Android application module defines the two development variants, the intended build command is `.\gradlew.bat :app:assembleDebug :app:assembleDebug2`. Those tasks and APKs do not exist yet.

## Create an independent Firebase project

1. Install the [official CLI](https://firebase.google.com/docs/cli) with `npm install --global firebase-tools`. Run `npx -y firebase-tools@latest login`, decline Gemini and usage reporting, and select your own Google account. Confirm the account with `npx -y firebase-tools@latest login:list`. Open the [Firebase terms](https://console.firebase.google.com/?forceCheckTos=true) with that account. If Google requires [two-step verification](https://cloud.google.com/docs/authentication/mfa-requirement), complete it first, then return to review the terms.
2. Choose a globally unique project ID. Set it once with `$project = 'replace-with-your-unique-id'`. Keep the project on Spark without a billing account. Leave Analytics, Crashlytics and optional data collection off.
3. Run these commands in order, stopping on errors. The alias is saved in the ignored `.firebaserc`. If the Cloud project was created but Firebase attachment failed, resolve the [account or permission issue](https://firebase.google.com/docs/projects/use-firebase-with-existing-cloud-project) and use `npx -y firebase-tools@latest projects:addfirebase $project` before setting the alias.

```powershell
npx -y firebase-tools@latest projects:create $project --display-name 'KeelCent Dev' --non-interactive
npx -y firebase-tools@latest use $project --alias default
```

If you use Codex, the optional [official Firebase plugin](https://firebase.google.com/docs/ai-assistance/mcp-server) includes the MCP server. Run `codex plugin marketplace add firebase/agent-skills` and then `codex plugin add firebase@firebase`. Restart Codex and open the repository root containing `firebase.json`. Verify the active account and project before performing cloud operations.

### Firestore

Select your new project in the [Cloud Firestore API library](https://console.cloud.google.com/apis/library/firestore.googleapis.com). If the API is disabled, choose **Enable**. Allow a few minutes for the change to take effect. If creation returns `403 SERVICE_DISABLED`, check the selected project and API status before retrying.

Create only the default Standard database in Native mode. The [location](https://firebase.google.com/docs/firestore/locations) is permanent. Confirm Frankfurt (`europe-west3`) before creation. Deploy these rules only to your fresh development database. They block every mobile and web client read and write. Privileged server access uses IAM.

```powershell
npx -y firebase-tools@latest firestore:databases:create '(default)' --location europe-west3 --edition standard --project $project
npx -y firebase-tools@latest deploy --only firestore:rules --project $project
npx -y firebase-tools@latest firestore:databases:get '(default)' --project $project
```

### Development signing and registration

Use one local [Android debug certificate](https://developer.android.com/studio/publish/app-signing#debug-mode) for both packages. Never distribute it or use it for production. If the standard key already exists, keep it. The following command creates it only when absent, using the Android debug defaults.

```powershell
if (!(Test-Path "$HOME\.android\debug.keystore")) { New-Item -ItemType Directory -Force "$HOME\.android" | Out-Null; keytool -genkeypair -keystore "$HOME\.android\debug.keystore" -storetype JKS -alias androiddebugkey -storepass android -keypass android -keyalg RSA -keysize 2048 -validity 10000 -dname 'CN=Android Debug,O=Android,C=US' }
keytool -list -v -keystore "$HOME\.android\debug.keystore" -alias androiddebugkey -storepass android
```

Register both Android apps in your [Firebase console](https://console.firebase.google.com/) under **Project settings → General → Your apps**. Add the SHA-1 and SHA-256 values from `keytool` to **each** app. The same package and SHA-1 pair cannot be registered as Android OAuth clients in two different projects.

| Variant | Android application ID | Local client configuration |
| --- | --- | --- |
| debug | `io.github.keelmatrix.keelcent.debug` | `app/src/debug/google-services.json` |
| debug2 | `io.github.keelmatrix.keelcent.debug2` | `app/src/debug2/google-services.json` |
| Production | `io.github.keelmatrix.keelcent` | Reserved. Do not register in development. |

### Google Sign-In and client files

In **Authentication → Sign-in method**, enable only **Google**. Set the public name and choose a support email you control. Sign-in users can see it. Leave email/password, anonymous, phone and other providers disabled. See the [Google Sign-In instructions](https://firebase.google.com/docs/auth/android/google-signin).

List the two Android app IDs. Replace the placeholders below with the Firebase app IDs, which differ from the Android package names. Fetch the files **after** enabling Google Sign-In and registering the fingerprints.

```powershell
npx -y firebase-tools@latest apps:list ANDROID --project $project
New-Item -ItemType Directory -Force app/src/debug,app/src/debug2 | Out-Null
npx -y firebase-tools@latest apps:sdkconfig ANDROID 'DEBUG_APP_ID' --project $project --out app/src/debug/google-services.json
npx -y firebase-tools@latest apps:sdkconfig ANDROID 'DEBUG2_APP_ID' --project $project --out app/src/debug2/google-services.json
git check-ignore .firebaserc app/src/debug/google-services.json app/src/debug2/google-services.json
```

All three paths should be ignored. In each client file, the matching package needs an Android OAuth entry with the debug SHA-1 and a web OAuth entry (`client_type` 3). Refresh both files if signing or OAuth changes. The [Google Services plugin](https://developers.google.com/android/guides/google-services-plugin) supports these variant directories. Keep local credentials, keys, client JSON and CLI logs out of commits. No service account key is required.

## Physical devices

Enable developer options and USB debugging, connect with a data cable and approve the computer on the phone. Run `adb devices -l` and check for the `device` state. Install the [manufacturer's USB driver](https://developer.android.com/studio/run/oem-usb) if needed. With multiple devices, select one by serial using `adb -s SERIAL get-state`.
