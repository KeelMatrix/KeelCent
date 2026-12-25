# KeelCent

KeelCent is a native Android app for personal and shared finances. Explore a household budget, add a payment, search by payer and drill into spending reports. The interface supports English and Russian, light and dark themes, and USD and KZT.

## Try the prototype

Version 0.1.0 runs on Android 10 (API 29) and newer. Build the two independently installable development variants with `./gradlew :app:assembleDebug :app:assembleDebug2`. See the [development guide](docs/development.md) for prerequisites, testing and device installation.

**Use sample data only.** Profiles, accounts, budgets and transactions live in memory. A fresh process restores the examples. Interface preferences stay on the device. Currency conversions use a fixed demonstration rate.

Kotlin, Jetpack Compose and Material 3 power the interface. The prototype uses no backend or Firebase credentials. Real authentication, invitations, durable financial storage and synchronization are planned for later milestones. The initial [Firestore rules](firestore.rules) block all client access.

## License

[Apache License 2.0](LICENSE)
