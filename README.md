# KeelCent

KeelCent is a native Android app for managing finances offline. Set up a profile and wallet, record payments, income and transfers, set monthly category limits, and explore spending by category or payer. The interface supports English and Russian and follows your system theme unless you choose light or dark mode.

## Getting started

Version 0.2.0 supports Android 10 (API 29) and newer. Build the two independently installable development variants with `./gradlew :app:assembleDebug :app:assembleDebug2`. See the [development guide](docs/development.md) for prerequisites, tests and installation.

Choose a currency when creating a profile. Each profile uses one currency, with USD selected initially. Accounts can carry positive or negative balances. The app preserves the original currency of every record. Additional payer names are local labels. No login or network connection is required.

**Keep a separate copy of important records.** These development builds store records in their own local databases. Installing an update with the same application ID and signing key preserves the database. Uninstalling or clearing app data can permanently remove it. Cloud sync and manual backups are planned for later milestones.

The app uses Kotlin, Jetpack Compose, Material 3 and Room. See the [ledger design](docs/ledger.md) for storage and calculation rules. Firebase setup is independent of local builds. The initial [Firestore rules](firestore.rules) block client access.

## License

[Apache License 2.0](LICENSE)
