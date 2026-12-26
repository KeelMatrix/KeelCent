# KeelCent

KeelCent is a native Android app for managing finances offline. Set up a profile and wallet, record payments, income and transfers, set monthly category limits, and explore spending by category or payer. The interface supports English and Russian and follows your system theme unless you choose light or dark mode.

## Getting started

Version 0.3.0 supports Android 10 (API 29) and newer. Build two independently installable development variants with `./gradlew :app:assembleDebug :app:assembleDebug2`. See the [development guide](docs/development.md) for prerequisites, installation and optional Firebase setup.

Start with a profile and an account. The reporting currency defaults to USD. Each account, payment and budget can use its own currency. For example, you can record a euro purchase on a dollar card, then add the exact dollar charge when it appears on your statement. KeelCent keeps the original amount and marks incomplete totals until you provide the conversion. Transfers move funds between accounts without adding income or spending.

## Privacy and sync

You can use the app offline without an account. Each installation stores its own Room database. An in-place update with the same application ID and signing key preserves it. Keep independent copies of important records. Uninstalling or clearing app data can permanently remove local records and unsynced changes.

With a configured development build, Google sign-in opens a private workspace. Device profiles stay in the signed-out workspace. To move one, open **Account and sync** and select **Move a device profile**. This keeps the profile on the device. The instance administrator can separately choose **Link and upload** to sync a profile across installations. Signing out hides account data. A conflict requires choosing one version and keeps the other as a private recovery copy.

KeelCent uses Kotlin, Jetpack Compose, Material 3 and Room, with optional Firebase Authentication and Cloud Firestore. See the [ledger design](docs/ledger.md) for money, migrations and synchronization, and the [Firestore rules](firestore.rules) for access control.

## License

[Apache License 2.0](LICENSE)
