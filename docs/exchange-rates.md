# Exchange rates

KeelCent uses [Frankfurter v2](https://frankfurter.dev/) for optional reference estimates. Its [currency directory](https://frankfurter.dev/currencies/) includes KZT, USD, EUR and RUB. Coverage varies by date. The public service supports daily historical data and blended reference rates, requires no API key and permits local caching. It applies abuse controls and has no uptime guarantee. The [source code](https://github.com/lineofflight/frankfurter) is public. The [ECB feed](https://www.ecb.europa.eu/stats/policy_and_exchange_rates/euro_reference_exchange_rates/html/index.en.html) alone would miss current RUB estimates because the ECB suspended EUR/RUB publication in 2022.

The [ExchangeRate-API open endpoint](https://www.exchangerate-api.com/docs/free) also works without registration. Its documented open route provides the latest daily table, requires attribution and restricts redistribution. KeelCent needs dated tables for editing past entries. Frankfurter supplies those through the same public API as its latest rates and lets each installation make requests independently. No dedicated backend, paid account or shared client key is needed. Rates are references and may differ from an actual bank settlement.

## Using estimates

* **Settings → Exchange rates** offers a manual refresh, automatic intervals of 6, 12 or 24 hours, or manual updates only. The default is 12 hours. The preference follows the active identity on this device. Android schedules network work opportunistically. Manual mode still allows cached suggestions.
* Enter an amount, choose the transaction currency and open the conversion row. A suggestion marked **≈** is a reference estimate. Check its effective date and tap **Use estimate** to accept. Alternatively enter the actual amount or a manual rate. Each side of a transfer can use a different currency and amount.
* A refresh changes suggestions only. Existing amounts, saved quotes and fields being edited stay unchanged. To complete a missing conversion, edit the original entry, open conversions, choose a dated estimate or enter the settlement, then save. A change of transaction date removes dated estimates from the draft while retaining manual conversions.
* Without a usable rate, save the original amount and leave the conversion blank. The normal partial-total indicators apply. A future or much older rate is never substituted. A duplicate starts without historical conversions.

## Data and privacy

`rates/RateRepository.kt` makes HTTPS requests for a full USD-based calendar week and its preceding seven days, capped at the current day. [Example public table](https://api.frankfurter.dev/v2/rates.csv?base=USD&from=2025-02-17&to=2025-03-02). This reveals the public calendar window to the service. Requests omit transaction amounts, specific currency choices, entry IDs, profiles, payers, notes and account identifiers. Network operators and the provider can see normal connection metadata such as the IP address. This lookup works independently of Firebase.

The cache contains up to 64 weekly CSV files under the app’s private no-backup directory. The app validates each table and atomically replaces the file. A failed request leaves a readable previous copy available. Repeated automatic failures for the same week have a five-minute cooldown. `rates/RateWorker.kt` schedules one periodic, network-constrained job per installation. The entry editor can fetch an older window independently. Manual refresh bypasses the freshness interval.

A completed request can predate publication of a rate for its final day. The lookup also checks overlapping cached weeks, choosing the most recently fetched whole table for each eligible observation day. Both currencies must appear together on one day. A late publication may improve a new suggestion. It never rewrites a saved quote.

`rates/RateSnapshot.kt` searches backwards from the transaction date up to seven days. For each pair both currencies must have a published observation on the same date. The cache compares eligible observations across both weekly files. A partial current week must not hide a later valid pair in the lookback window. Weekends and holidays can have their own observations. USD is the pivot for arithmetic only. For a source amount in major units, multiply by target units per USD and divide by source units per USD. The exact decimal product is divided at the target currency’s fractional precision with ties to even. Persist a decimal rate of up to 24 fractional places that reproduces the same posting. Reject unusable rates, zero-rounded postings and out-of-range values. No floating-point money passes through the provider parser.

The [ledger](ledger.md) retains direct settlements and manual quotes in `code:scale:minor:rate` form. Accepted reference estimates append `:F:yyyy-MM-dd` for Frankfurter and the effective date. Entry, provenance and settled values travel together through Room, synchronization and the transaction journal. A refreshed table cannot change a saved conversion.

## Verification

Run `./gradlew :app:testDebugUnitTest --tests io.github.keelmatrix.keelcent.rates.RateTest` for deterministic calculations, malformed feeds, currency scale and rounding, historical selection, offline cache reuse, retries and stored provenance. These tests use invented tables and isolated files.

For the [opt-in Android test setup](../AGENTS.md), install the matching development app and test APK, close any unsaved edit and run `adb -s SERIAL shell am instrument --user USER_ID -w -e class io.github.keelmatrix.keelcent.cloud.DeviceRateTest -e checkRates true io.github.keelmatrix.keelcent.debug.test/androidx.test.runner.AndroidJUnitRunner`. Substitute the second test package for debug2. The test uses one public historical request for a fixed week, checks four currencies and a cross, reopens a temporary cache offline, and simulates a failed refresh. It uses no financial profiles or sign-in.
