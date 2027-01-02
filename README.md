# KeelCent

[![CI](https://github.com/KeelMatrix/KeelCent/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/KeelMatrix/KeelCent/actions/workflows/ci.yml)

**Personal and shared finances for Android, with offline entry and optional sync.**

[Android 10+](docs/development.md) · [English and Russian](#everyday-use) · [Apache 2.0](LICENSE) · [Source releases](https://github.com/KeelMatrix/KeelCent/releases)

Keep separate wallets for different currencies, plan spending and see who paid for what. Start with a local profile. If you share a household budget, you can later invite people to that profile and choose what each person can do.

<p align="center">
  <a href="https://raw.githubusercontent.com/KeelMatrix/KeelCent/main/docs/screenshots/home.png"><img src="docs/screenshots/home.png" width="24%" alt="Home with the household balance and monthly budget progress"></a>
  <a href="https://raw.githubusercontent.com/KeelMatrix/KeelCent/main/docs/screenshots/entry.png"><img src="docs/screenshots/entry.png" width="24%" alt="Expense entry with favorite categories, payer and keypad"></a>
  <a href="https://raw.githubusercontent.com/KeelMatrix/KeelCent/main/docs/screenshots/reports.png"><img src="docs/screenshots/reports.png" width="24%" alt="Reports comparing cash flow, income and expenses across two months"></a>
  <a href="https://raw.githubusercontent.com/KeelMatrix/KeelCent/main/docs/screenshots/history.png"><img src="docs/screenshots/history.png" width="24%" alt="Searchable transaction history grouped by day with payers and transfers"></a>
</p>

*Screenshots use a fictional household. Select an image to see it at full size.*

## Quick start

**Have an invitation?** Get the signed APK from the person running your instance and follow the [installation and invitation guide](docs/private-install.md). GitHub releases contain source code. A build from this repository has no connection to the maintainer’s Firebase project.

**Building your own copy?** With Git, JDK 17 and the [Android SDK](docs/development.md#build-from-a-clean-checkout) installed, run these commands in a terminal.

```sh
git clone https://github.com/KeelMatrix/KeelCent.git
cd KeelCent
./gradlew :app:assembleDebug
```

On Windows, use `.\gradlew.bat :app:assembleDebug` for the last command. The first build downloads dependencies. No Firebase account or configuration is required.

Install `app/build/outputs/apk/debug/app-debug.apk` on Android 10 or later. With one [USB debugging device](docs/development.md#physical-devices) connected, run `adb install -r app/build/outputs/apk/debug/app-debug.apk`. Keep your debug signing key if you plan to update this installation.

Open **KeelCent**, name your profile, choose a currency and create your first account. Tap **+** to record a payment. You can start offline without signing in.

## Everyday use

| To… | Open… |
| --- | --- |
| Record an expense, income or transfer | **+**. Choose the currency or the account once. Use **+** next to the category grid to create a category without leaving the draft. |
| Find a payment or correct a mistake | **History**. Combine search and filters, save a selection or review a transaction’s change history. |
| Plan upcoming payments | **Settings → Recurring transactions**. Preview scheduled entries, pause a schedule or skip a date. |
| Track a spending limit | **Budgets**. Set a profile or category limit, enable rollover and inspect the transactions behind a period. |
| Compare periods or explain a total | **Reports**. Select a chart value to open the matching transactions. See [calculation definitions](docs/reports.md). |
| Change language or theme | **Settings**. English, Russian, light, dark and system preferences are personal. |

Choose **By currency** on Home or in Reports to see original amounts, or select a currency for a combined view. KeelCent uses dated [exchange rates](docs/exchange-rates.md) for income and spending. You can always save offline. An **≈** marks an estimate.

To record a euro purchase on a dollar card, select the card, then use **Change currency without switching accounts** in the account picker. Enter the actual dollar charge in the conversion panel if you know it. Transfers affect balances without counting as income or spending.

## Data, privacy and backups

See [Privacy](PRIVACY.md) for what stays on your phone, what leaves it and who can access a shared profile.

KeelCent stores records in a local Room database. Clearing app data, uninstalling or losing a device can erase local records and unsynced edits.

- **To restore later**, choose **Settings → Data and backup → Create full backup**. Restore creates an independent local profile. Keep the original until you have verified the copy. See [backup and restore](docs/portability.md) and [moving between builds](docs/migration.md).
- **To analyze a selection**, export CSV or JSON from History or Reports. Transaction exports cannot restore a profile. See [export formats](docs/exports.md) and the [full backup format](docs/backup-format.md).
- **Keep files private.** They contain readable financial details even when screen masking is enabled. For local use without rate requests, select **Manual only** under **Settings → Exchange rates**.

## Optional sharing and sync

To host your own instance, follow the [Firebase setup guide](docs/development.md#optional-independent-development-backend). Use separate projects for development and distribution. Each installation needs a build configured for the same instance to share data.

1. Sign in with Google. To bring an existing signed-out profile into your private workspace, use **Account and sync → Move a device profile**. It stays local.
2. An authorized profile creator can choose **Link this profile → Link and upload**. Wait for synchronization to finish.
3. Open **Sharing and invitations**. Invite a verified Google email and send the code or QR image privately. Invitations expire after 24 hours and work once. New members start with read access.

The payer and the person who entered a transaction can differ. Linking a payer grants no access. Independent edits merge during sync. Review competing edits before resolving them. See [recovery and free-tier capacity](docs/synchronization.md).

## Development

The app uses Kotlin, Jetpack Compose, Material 3 and Room. Cloud builds add Google sign-in through Firebase Authentication and synchronization through Cloud Firestore.

- [Developer setup, tests and device checks](docs/development.md) · [Financial model and Room migrations](docs/ledger.md)
- [Architecture and data flow](docs/architecture.md) · [Changelog](CHANGELOG.md)
- [Firestore security rules](firestore.rules) · [Local authorization tests](docs/development.md#local-firestore-rule-tests)
- [Release verification](docs/quality.md) · [Signing and updates for operators](docs/release.md)

## Help and contributions

Start with [Support](SUPPORT.md) for installation and sync questions. [Report a bug or suggest a feature](https://github.com/KeelMatrix/KeelCent/issues/new/choose) using fictional examples. For suspected vulnerabilities, [report privately](SECURITY.md).

To contribute code, translations or documentation, read the [contributing guide](CONTRIBUTING.md) and [code of conduct](CODE_OF_CONDUCT.md).

## License

[Apache License 2.0](LICENSE) · [Third-party notices](docs/licences.md)
