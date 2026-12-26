# KeelCent

KeelCent is a native Android app for personal and shared finances. Record expenses, income and transfers offline, set monthly category limits and explore spending by category or payer. The interface supports English and Russian with light, dark and system themes.

## Getting started

Version 0.4.0 supports Android 10 (API 29) and newer. Build two independently installable development variants with `./gradlew :app:assembleDebug :app:assembleDebug2`. See the [development guide](docs/development.md) for prerequisites, installation and optional Firebase setup.

Start with a profile and an account. The reporting currency defaults to USD. Each account, payment and budget can use its own currency. For example, you can record a euro purchase on a dollar card, then add the exact dollar charge when it appears on your statement. KeelCent keeps the original amount and marks incomplete totals until you provide the conversion. Transfers move funds between accounts without adding income or spending.

## Privacy and sync

You can use the app offline without an account. Each installation stores its own Room database. An in-place update with the same application ID and signing key preserves it. Keep independent copies of important records. Uninstalling or clearing app data can permanently remove local records and unsynced changes.

With Firebase configured, Google sign-in opens a private workspace. Signing out hides its profiles. To move a signed-out profile into that workspace, choose **Account and sync → Move a device profile**. This keeps it local. Cloud synchronization starts only after a separate **Link and upload** confirmation by the instance administrator or a user granted cloud profile creation.

## Sharing a profile

Open **Settings → Sharing and invitations** in a cloud profile. An invitation is valid for 24 hours and can be used once by the specified Google account. Copy the code or send it as text or a QR image through Android’s share sheet. The recipient can paste the code or select the image, review the invitation and accept or decline. Accepting reveals the recipient’s email to profile members and grants read-only access.

The owner can grant individual permissions or start from a preset. A transaction’s payer identifies who paid or received money. The recorder identifies who entered it. Linking a payer grants no access. Open a transaction to see its change history.

Independent edits merge during sync. When changes compete, review the affected records and choose which edits to keep. See the [two-account walkthrough](docs/development.md#6-test-sharing-with-two-google-accounts) for permission changes, conflict recovery and leaving a profile.

KeelCent uses Kotlin, Jetpack Compose, Material 3 and Room, with optional Firebase Authentication and Cloud Firestore. See the [ledger design](docs/ledger.md) for money, migrations and synchronization, and the [Firestore rules](firestore.rules) for access control.

## License

[Apache License 2.0](LICENSE)
