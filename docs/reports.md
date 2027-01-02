# Reports and filters

Reports read the active Room snapshot. They work offline, require viewing permission and never download transactions or member details directly. Optional valuation uses [public reference tables](exchange-rates.md). Analytics causes no additional Firestore reads. The app keeps the reporting currency separate from an account's currency, the profile default and each recorded currency.

## Display currency

Home and the Reports overview share a choice stored per identity and profile on the device. **By currency** groups original income and spending by code and precision. Select a code to combine cash flows using each transaction’s dated conversion. If no quote is recorded the app can use a dated display estimate. Saved settlements always win. Original records and exports stay unchanged. Totals show unpriced rows separately in their original units. Select a row to see its transactions.

Home also shows a current estimate of the combined wallet balance when all required rates and postings are available. It converts signed wallet totals once per currency and keeps separate balances visible. Other charts use the unit in the date header. Wallet history and budgets retain their own units.

## Exploring a ledger

Select the date above the chart for a preset or choose both inclusive endpoints and tap **Apply**. The arrows move one period. The comparison menu selects a preceding period, a custom interval or no comparison. The grouping menu changes the time axis independently. Tap the currency code to view a different unit. This cannot edit settlements.

* **Overview** compares income, expenses, net cash flow and savings. Tap an amount or bar to see its source rows.
* **Breakdown** ranks expenses. Tap a ring segment to inspect a group, then the centre to open History. A row is a direct alternative to touching a small segment. The currency view lists income and spending separately.
* **Trends** shows spending per time bucket. Tap a position or step through points with the arrows. Open the exact value for its dates. The five largest expenses link to individual transactions.
* **Balances** uses each selected account's native unit. Select a point to inspect postings through that day. The opening amount is shown separately.
* **Budgets** finds each independent budget series overlapping the selected or comparison dates. Move between series and through their historical periods. Open a budget to inspect its contributing expenses, with separate links for unresolved amounts. **From this report** isolates the portion matching the selected filters and dates in the budget currency. Use the budget manager for limit changes.

Filter controls are shared between History and Reports. Selections in one group are alternatives. Different groups intersect. A drill adds restrictions to the existing selection. Back returns to the originating chart. The main tabs share a query, while a drill has its own editable copy. Remove a chip to drop that restriction or reset the selection. History can clear the dates, and Reports retains its selected period when clearing facets. The Home link for all entries opens unfiltered History.

## Definitions

| Question | Rule |
| --- | --- |
| Which transactions count? | Use the local day stored with each posted entry, independent of the viewer's current time zone. Exclude Trash and unposted schedule slots. Include entries on archived accounts and categories. |
| What is a period? | Both endpoints are inclusive. Weeks start Monday. Calendar quarters start in January, April, July and October. Current periods end today. Rolling windows include today. All time spans the earliest through latest live posting, or today for an empty ledger. |
| What is the comparison? | A completed calendar period compares with the complete preceding one. For an incomplete period, move its endpoint back by the calendar interval and clamp invalid dates to month end. Rolling, custom and all-time intervals use the same number of days immediately before the first day. A custom comparison uses its own dates, even when lengths differ. |
| What does a chart point include? | Daily, weekly, monthly and yearly buckets are clipped to the selected range. Quiet buckets count. Grouping offers up to 400 buckets before switching to coarser intervals, with years always available. |
| How is money calculated? | Use checked minor-unit arithmetic and stored historical quotes. Direct amounts and manual rates remain unchanged. A dated estimate is marked ≈. Unknown conversions leave a partial total with a missing count. They do not become zero-valued entries. Totals in original units stay separate, including different historical scales. |
| What is net cash flow? | Income minus expenses matching the query. Transfers never contribute. Savings rate is 100 × net divided by positive income. Missing conversions or zero income suppress the rate. Negative savings are valid. |
| How are changes measured? | Difference equals current minus comparison. Percentage change equals 100 × difference divided by the absolute comparison value. A zero baseline has no percentage change. Missing amounts suppress comparisons. Use the same filters and unit for both sides. |
| How are averages calculated? | Divide spending by the count of touched calendar days, weeks or months, including partial and empty buckets. Round half to even to the currency's minor unit. Incomplete conversion suppresses the average. |
| How are groups counted? | A parent group includes direct and child expenses exactly once. Subcategory groups use the directly assigned category. Payer comes from the transaction, creator from the original creation receipt. Never infer unknown creators from a payer or editor. Posted schedule rows keep their origin after a single edit. |
| How are percentages calculated? | Divide each compatible group total by the complete positive expense total or by income for the income currency view. Original-currency shares use recorded conversions in the reporting unit. Missing conversions suppress shares. Percentages round independently to two decimals, so displayed shares can differ slightly from 100%. |
| What is a balance? | Opening amount plus all native-unit credits minus debits through the endpoint, including earlier postings and the correct side of each transfer. Account selection and dates apply. Spending filters do not change a wallet's actual balance. Unresolved legs mark that balance incomplete. |
| What is budget performance? | A budget uses its own full period, currency, scope, version and carry. Report dates select overlapping periods. Transaction filters do not redefine the budget. Never sum overlapping parent, child and profile limits. See [the ledger](ledger.md) for rollover and missing conversions. |

## Filtering and local storage

Amount bounds compare the original major-unit decimal of each entry, without converting between units. Select one original currency for economically comparable thresholds. Category selections include descendants. Both sides of a transfer qualify for account filters. Conversion status is relative to the profile currency shown in the filter sheet. Confirmed includes amounts already denominated in that unit. The dashboard currency can change independently.

Free text uses all supplied words, including bilingual category and transaction labels, account and payer names, notes, codes and decimal amounts. A saved filter may include a search term. Saved combinations use an atomic app-private file under the no-backup directory, scoped to the active viewer and profile. Only save exact dates when a fixed interval is intended. Otherwise the saved combination adopts the active dates. Personal filter sets are never synchronized.

For code reuse start at `HistoryFilter.entries`, `Profile.analytics`, `Measure.filter` and `Profile.budgetWindows`. The query and results are independent of Compose. Run the [verification steps](development.md) before modifying a calculation.

## Export a selection

Use the download action in Reports for the active period and filters. For a specific group, comparison, bucket, balance leg or budget, open the underlying History list and download from there. The export preview inherits that exact `HistoryFilter`. Changing the selection there affects only the file. The same engine counts the preview and selects the postings from a revision-checked Room snapshot. A changed profile requires a new preview.

[CSV and transaction JSON](exports.md) preserve postings and recorded rates. A transfer stays a single transaction. Opening balances, unposted occurrences, Trash and calculated values such as averages do not generate synthetic postings. For recovery use a [full backup](portability.md).
