# Private release operations

KeelCent 1.0.1 uses package `io.github.keelmatrix.keelcent`, version code 12, minimum API 29, Room schema 8 and synchronization format 3. The development packages have separate application storage. Keep their projects, identities and data independent. Use the [installation guide](private-install.md) for recipients and the [migration guide](migration.md) for owners.

## Source releases and signed builds

GitHub tags point to the source for each version. Anyone can build the offline development apps. A signed APK includes the operator’s Firebase client configuration and stays outside Git and GitHub release assets. Preserve the matching version, checksum and signing certificate when distributing an update privately.

## Choose the correct procedure

- **Updating an installed app** — reuse its project, package and signing key. Increase the version code, update the version name and use the new version in output filenames. Start at [Build and verify](#build-and-verify).
- **Recovering a signing machine** — start at [Protect the update identity](#protect-the-update-identity). Preserve the existing project and certificate registrations.
- **Running an independent instance** — create your own long-lived release key outside the repository, record its alias and certificate fingerprints, then provision your own project. A different signing identity cannot update the original installation. Test it on a device without the original package.

## Provision an independent instance

1. For normal development use the [development setup](development.md) or run offline. For private release create a separate, empty Firebase project under your own verified Google account with no billing. Choose Spark, skip Analytics and leave telemetry off. Verify the account and permanent location before provisioning. Use explicit `--project PROJECT_ID` for every command. Avoid default project aliases.
2. Use `firebase projects:create PROJECT_ID --display-name KeelCent --non-interactive`. Enable the Firestore and Firebase Rules APIs for this project if needed. Create a single Standard Native default database with `firebase firestore:databases:create "(default)" --location europe-west3 --edition standard --project PROJECT_ID`. Confirm the mode and location using `firebase firestore:databases:get "(default)" --project PROJECT_ID`. The region applies to Firestore, not every Google service.
3. Run the [local emulator authorization suite](development.md) against the demo ID. Review both files, then run `firebase deploy --only "firestore:rules,firestore:indexes" --project PROJECT_ID`. Independently compare the active rules source to `firestore.rules`, the ready invitation index to `firestore.indexes.json` and all three single-field exemptions. Never open temporary unrestricted access.
4. Initialize the instance once with the trusted owner procedure. Use the individual, verified, unconditional project owner account. Confirm the active Google Cloud CLI identity, then run `gcloud auth print-access-token | node security/admin.mjs PROJECT_ID`. The tool compares the Google subject without creating an Authentication user or overwriting a different administrator. Each user signs in independently. Only an administrator or individually delegated creator can initially link a profile. Access requires ownership or explicit membership.
5. Register one Android client with the unsuffixed package and the **release** certificate's SHA-1 and SHA-256 fingerprints. Enable Google alone through [Firebase Authentication](https://firebase.google.com/docs/auth/android/google-signin). Set KeelCent and the actual operator support address. The [provider CLI](https://firebase.google.com/docs/auth/configure-providers-cli) also accepts a separate private configuration with only Google enabled. Never commit it. Use basic identity scopes only. Review [audience requirements](private-install.md) before onboarding anyone.
6. Download the new client file after registering fingerprints. Put it at `app/src/release/google-services.json`. Keep only the correct file in each variant directory. The client contains public configuration, never an admin secret. The signed application necessarily carries client identifiers. Check the project, Android client, certificate SHA-1 and web OAuth ID against the intended Firebase project. Never copy an existing development configuration.

## Build and verify

Set `KEELCENT_PRODUCTION_PROJECT_ID` in the local environment independently of the client file. Alternatively use the Gradle property `keelcentProductionProjectId`. The release task refuses absent configuration, wrong package, development identifiers, missing web client or an unexpected project. Release signing is isolated from Gradle. A missing debug client disables cloud features only for that development variant.

1. Run `./gradlew :app:assembleRelease :app:testReleaseUnitTest :app:lintRelease --continue --no-scan` and the two development suites from [AGENTS.md](../AGENTS.md). Inspect XML results and repeat the emulator suite. Confirm the [runtime dependency inventory](licences.md) and the notices **inside** the APK.
2. Verify `app/build/outputs/apk/release/app-release-unsigned.apk` using `aapt2 dump badging` and local inspection of merged resources. Check the release package, launcher, SDKs, versions, cloud project, permissions, backup restrictions, absence of diagnostics and debuggability. Never publish build logs or client values. The release omits debug previews, instrumentation, Compose tooling and the diagnostics receiver. Retain standard Android optimization defaults for this first release. No R8 minification, obfuscation or resource shrinking was enabled. Those changes need separate compatibility verification for stored data, reflection, localized resources and cloud serialization.
3. Sign a distinct output using the [Android signing tools](https://developer.android.com/tools/apksigner). For example, run `apksigner sign --ks PRIVATE_PATH --ks-key-alias keelcent --out keelcent-1.0.1.apk app/build/outputs/apk/release/app-release-unsigned.apk` from a trusted interactive console. Enter the password only at the private prompt. Never pass its value in an argument or place it in Gradle files.
4. Use `apksigner verify --verbose --print-certs keelcent-1.0.1.apk` and `zipalign -c -P 16 4 keelcent-1.0.1.apk`. Require one signer matching the pinned **public** release certificate SHA-256 and different from every debug certificate. Compute SHA-256 on the final bytes and verify again after copying. Test a clean installation, update and synthetic migration before handing the APK to the owner. Do not publish or upload the APK.

## Protect the update identity

Use a dedicated long-lived signing key in an encrypted keystore outside the checkout. Keep the keystore and unlock mechanism private. An OS-protected secret may work only on the original machine. Store independently encrypted portable copies on offline media and their passphrase separately. Test recovery using the restored key to sign a disposable local artifact and compare its public certificate against the pinned fingerprint. Keep a record of alias, certificate expiry and store format. Do not distribute signing material.

### What to keep

| Item | Purpose |
| --- | --- |
| Encrypted recovery keystore, for example `keelcent-recovery.p12` | Contains the original private key and certificate needed for future updates. Keep two verified copies on separate offline media. |
| Recovery passphrase | Choose it when creating the recovery copy. Generate a unique, long password and store it separately in a password manager that you can recover independently. |
| Public certificate SHA-256, alias, format and expiry | Identify the correct key after a machine change. A fingerprint cannot sign an APK. |

A verified portable keystore and its passphrase are sufficient to recover the signing identity. You can leave the working signing folder in place without copying its machine-bound unlock file. A financial [profile backup](portability.md) serves a separate purpose. Neither backup can replace the other.

### Create and verify a portable copy

For a PKCS12 working keystore with alias `keelcent`, the following example assumes interactive access to the original password. Substitute private paths outside the checkout and choose a destination that does not exist. If the original password is managed by the operating system, use the trusted local recovery helper while signed in as the original user. Keep machine-specific scripts and secrets outside Git.

1. Run `keytool -importkeystore -srckeystore WORKING.p12 -srcstoretype PKCS12 -srcalias keelcent -destkeystore RECOVERY.p12 -deststoretype PKCS12`. Enter the new destination passphrase and the original source password only at their respective prompts.
2. Run `keytool -list -v -storetype PKCS12 -keystore RECOVERY.p12 -alias keelcent`. Require a private-key entry and match the certificate SHA-256 to a previously verified release.
3. Sign a disposable unsigned APK with the recovery file using the [signing procedure](#build-and-verify). Confirm that the new passphrase alone unlocks the key and the signer matches. A listing alone cannot prove that the private key works. Keep this test APK private.

### Recover and update

On recovery, load the portable keystore in a trusted environment, verify the key and certificate before use and restore restricted permissions. Never replace a lost key with a new key for an installed package. Losing the original identity can prevent in-place updates. For each update keep the package, project and signer unchanged, increment version code, retest migrations and retain the last verified APK and data backups. Avoid downgrades.

## Monitor operation

Check Firestore Usage and Storage in the Firebase console, project billing status and the [Spark capacity guide](synchronization.md). Investigate increases in reads, writes, storage or denied requests before inviting more users. Use the local emulator for load tests. Keep independent manual backups. Daily quota delays allow continued local edits. Storage growth requires planning. Never delete history or enable billing to work around a quota. For access requests verify identity privately, use the narrowest relevant membership controls and remember prior exports cannot be recalled.
