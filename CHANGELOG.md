# Changelog

This file summarizes user-visible changes by [source release](https://github.com/KeelMatrix/KeelCent/releases). Dates use the GitHub release publication date in UTC. Signed APKs come from the operator of each instance.

## [1.1.0](https://github.com/KeelMatrix/KeelCent/releases/tag/1.1.0) · 2027-01-02

### Changed

- Select a currency or wallet once for income and expenses. Add a category or wallet while keeping the transaction draft.
- Save without a conversion prompt. Dated estimates fill missing rates where available. Offline entries retain their original amounts and can receive missing estimates later.
- Switch between original and combined totals on Home and in Reports. Current wallet valuations stay separate from historical cash flow.
- Room upgrades from schema 8 to 9 with a device-local rate queue. Existing transactions, manual settlements and transfer legs are preserved.

## [1.0.1](https://github.com/KeelMatrix/KeelCent/releases/tag/1.0.1) · 2026-12-28

### Fixed

- A new transaction could suggest different wallets on two devices in the same profile. KeelCent now prefers an active account in the profile currency, then uses recent activity and a stable account ID to break ties. Editing or duplicating a transaction preserves its original account and currency.

No database migration or Firebase configuration change is required. [Compare with 1.0.0](https://github.com/KeelMatrix/KeelCent/compare/1.0.0...1.0.1).

## [1.0.0](https://github.com/KeelMatrix/KeelCent/releases/tag/1.0.0) · 2026-12-28

### Added

- Offline profiles, accounts, categories, income, expenses, transfers and recoverable transaction deletion on Android 10 and later.
- Exact currency amounts, historical conversions, optional rate estimates, recurring entries and budgets with rollover.
- Optional Google sign-in, shared profiles, email-bound invitations, individual permissions, change history and resumable synchronization.
- Filtered reports, interactive charts, CSV and JSON exports, and portable full-profile backups.
- English and Russian interfaces, light and dark themes and privacy masking.

Moving from a development installation? Follow the [manual migration guide](docs/migration.md) before retiring the old copy.
