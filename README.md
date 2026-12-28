# KeelCent

KeelCent is a native Android app for personal and shared finances. Record expenses, income and transfers offline, schedule recurring payments, plan budgets and explore spending by category or payer. The interface supports English and Russian with light, dark and system themes.

## Choose your starting point

| Goal | Guide |
| --- | --- |
| Install the signed APK, join a profile or update safely | [Private installation](docs/private-install.md) |
| Move records from a development build | [Migration](docs/migration.md) |
| Back up, restore or analyze records | [Data portability](docs/portability.md) · [Backup format](docs/backup-format.md) · [Transaction exports](docs/exports.md) |
| Build offline or connect your own Firebase project | [Developer setup](docs/development.md) |
| Prepare a signed update and protect the signing key | [Release operations](docs/release.md) · [Verification results](docs/quality.md) |

## Getting started

KeelCent 1.0.1 runs on Android 10 (API 29) or newer. Invited users receive the signed APK and checksum directly from the operator. This repository contains source code. The release package is `io.github.keelmatrix.keelcent`.

Developers can build two independently installable development variants with `./gradlew :app:assembleDebug :app:assembleDebug2`. See the [development guide](docs/development.md) for prerequisites, installation and optional Firebase setup.

Start with a profile and an account. The reporting currency defaults to USD. Each account, payment and budget can use its own currency. For example, you can record a euro purchase on a dollar card, then add the exact dollar charge when it appears on your statement. KeelCent keeps the original amount and marks incomplete totals until you provide the conversion. Transfers move funds between accounts without adding income or spending.

## Planning ahead

- **Exchange rates** in Settings controls automatic updates and manual refresh. For an estimate, open conversions during entry and confirm the dated suggestion. Replace it with the actual charge when available. Refreshing rates leaves recorded amounts alone. The [rate guide](docs/exchange-rates.md) explains public data requests, local caching and offline use.
- **Recurring transactions** in Settings schedules income and expenses in a chosen currency. A preview has no effect on balances. KeelCent posts due dates locally and catches up when reopened. Edit a posted transaction independently in History or edit the schedule for future dates. Use Skip for a single upcoming payment.
- The **Budgets** screen compares spending against separate profile, category and subcategory limits. Choose weekly, monthly, yearly or custom intervals. Repeating limits can carry unused amounts forward. Select a period to see spending or open **Limit history** for earlier versions.

## Explore a period

Open **Reports** to compare cash flow, inspect spending by category or person, trace account balances and review previous budgets. Pick a date range, change the chart currency or combine filters. Select a chart value to open its transactions. Back returns to the report. Save frequent combinations for this profile on this device.

Reports use the same offline ledger as History. The [calculation guide](docs/reports.md) explains partial totals, estimates, period comparisons and privacy.

## Privacy and sync

You can use the app offline without signing in to Google. Each installation stores its own Room database. An in-place update with the same application ID and signing key preserves it. Keep independent copies of important records. Uninstalling or clearing app data can permanently remove local records and unsynced changes.

With Firebase configured, Google sign-in opens a private workspace. Signing out hides its profiles. To move a signed-out profile into that workspace, choose **Account and sync → Move a device profile**. This keeps it local. Cloud synchronization starts only after a separate **Link and upload** confirmation by the instance administrator or a user granted cloud profile creation.

## Data and backup

Export CSV or JSON directly from History or Reports, including the selection behind a chart. Use **Settings → Data and backup** to make a full JSON backup or restore it as a separate local profile. A fresh installation can restore from the welcome screen. Keep files private. They contain readable financial details even when screen masking is on.

See [how to move your data](docs/portability.md) for offline restoration and migration between devices, app variants or projects.

## Sharing a profile

Open **Settings → Sharing and invitations** in a cloud profile. An invitation is valid for 24 hours and can be used once by the specified Google account. Copy the code or send it as text or a QR image through Android’s share sheet. The recipient can paste the code or select the image, review the invitation and accept or decline. Accepting reveals the recipient’s email to profile members and grants read-only access.

The owner can grant individual permissions or start from a preset. A transaction’s payer identifies who paid or received money. The recorder identifies who entered it. Linking a payer grants no access. Open a transaction to see its change history.

Independent edits merge during sync. When changes compete, review the affected records and choose which edits to keep. See the [two-account walkthrough](docs/development.md#6-test-sharing-with-two-google-accounts) for permission changes, conflict recovery and leaving a profile.

KeelCent uses Kotlin, Jetpack Compose, Material 3 and Room, with optional Firebase Authentication and Cloud Firestore. See the [ledger design](docs/ledger.md) for money, migrations and synchronization, and the [Firestore rules](firestore.rules) for access control.

Cloud downloads save progress on this device. Read the [sync and capacity guide](docs/synchronization.md) before moving a large ledger. See the [quality report](docs/quality.md) for verification, scale measurements and deployment considerations.

## License

[Apache License 2.0](LICENSE) · [Third-party notices](docs/licences.md)
