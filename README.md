# KeelCent

KeelCent is a native Android project for personal and shared finances. The planned app will support shared profiles, invitations, transactions, budgets and expense analysis, with offline access and cloud synchronization.

The project is in the infrastructure stage. There is no application module or installable APK yet.

## Planned stack

Kotlin, Jetpack Compose, Material 3, Firebase Authentication with Google Sign-In and Cloud Firestore.

## Development

Follow the [Windows setup guide](docs/development.md) to verify the Gradle wrapper, configure a personal Firebase project and prepare physical devices. Use your own debug key and Firebase clients. The initial [Firestore rules](firestore.rules) deny all client access, including signed-in users.

## License

[Apache License 2.0](LICENSE)
