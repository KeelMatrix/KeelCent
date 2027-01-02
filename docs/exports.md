# Transaction exports, version 1

A transaction export is a selection for analysis. To restore a profile on another device, use **Create full backup** instead. The backup importer rejects a transaction export.

## Choose the records

Start in History with a date range, saved filter or combination of filters. For the records behind an amount or chart, open its drill-down in History and export that selection. For the whole ledger choose all transactions. Check the count, format and scope before saving or sharing.

The writer uses the same `HistoryFilter.entries` as [Reports and History](reports.md). Each selected posting appears once in History order. Both endpoints are inclusive and use the stored transaction day. Archived references remain visible. Deleted items and upcoming schedule dates are excluded. A transfer appears once with both account legs. Balances can also include an opening amount, which belongs to the account and has no transaction row.

Files are plain text. They can contain financial amounts, notes, payer names and creator labels including email addresses. Save only to a trusted destination. Permission revocation cannot recall copies already written or shared. A filename includes the date scope, an optional filtered marker, UTC creation time and a random suffix. It excludes names, account identifiers and search terms.

## CSV

Both dialects use UTF-8 with a byte order mark, one header record and CRLF record boundaries. Choose comma or semicolon as the delimiter. Every field is double quoted. A literal double quote is doubled. Quoted content can span lines, so use a CSV parser. Empty cells represent absent or unresolved values as indicated by the other columns.

* In [Excel](https://support.microsoft.com/en-us/excel/opening-csv-utf-8-files-correctly-in-excel) use **Data → From Text/CSV**, choose UTF-8 and match the separator. In Power Query select CSV-style quoting, allow quoted line breaks and disable automatic type detection. The legacy text import wizard can split a quoted multiline note into extra rows. Check the row count against the KeelCent preview. Use text columns for dates, identifiers, rates and exact amounts before automatic type conversion. [Excel limits numeric precision](https://support.microsoft.com/en-us/excel/keeping-leading-zeros-and-large-numbers) to 15 significant digits.
* In [LibreOffice Calc](https://help.libreoffice.org/latest/en-US/text/shared/00/00000208.html) use the text import dialog. Select UTF-8, the chosen delimiter, double quotes and quoted fields as text. Keep formula evaluation off.

The [quality checks](quality-history.md#samsung-checks) used two synthetic rows and all 52 columns with both delimiters. The Excel Power Query source uses `Csv.Document` with `Encoding=65001`, the selected delimiter and `QuoteStyle=QuoteStyle.Csv`. Remove the automatic **Changed Type** step before loading. Opening a CSV by double-clicking uses application and regional defaults that can change numbers or dates.
* A leading apostrophe guards cells beginning with formula markers, their full-width equivalents, tab or line breaks. The check includes hidden formatting and leading whitespace. This can change how a text field appears. JSON preserves the original text. Spreadsheet programs can remove escapes on another save, as [OWASP describes](https://owasp.org/www-community/attacks/CSV_Injection). Import each copy as text.

## JSON

UTF-8 without a byte order mark. Readers should check `format` and `version` before processing and compare `count` with the array length. A valid empty export looks like this.

```json
{
  "format": "keelcent.transactions",
  "version": 1,
  "createdAt": "2024-03-02T12:05:31Z",
  "count": 0,
  "transactions": []
}
```

Each item in `transactions` has the fields below. Names, enum values, decimal separators and field order conventions are independent of the interface language. Readers should use field names and accept any object key order. Optional values are JSON nulls. The CSV columns use corresponding camelCase names.

| JSON fields | Meaning and CSV form |
| --- | --- |
| `id`, `revision`, `type` | Transaction identifier, decimal revision string and `EXPENSE`, `INCOME` or `TRANSFER`. An ID identifies one posting in the source ledger. |
| `date`, `time`, `zone`, `derivedInstant` | Original ISO local date, time with available fractional seconds, stored zone ID and a computed UTC instant. The instant uses the exporting device's zone rules, shifting a daylight-saving gap forward and choosing the earlier offset in an overlap. The original wall time remains authoritative. These describe the posting. File creation time is separate. |
| `original`, `profileValue` | Money objects with a currency code, integer scale, exact decimal `amount` and integer `minor` as strings, plus `status`. The profile value uses the profile's currency when exported. CSV uses each prefix plus `Currency`, `Scale`, `Amount`, `Minor`, `Status`. |
| `account`, `toAccount` | Identity objects with a nested `value` in the native account unit. Destination exists only for a transfer. CSV adds the five money suffixes directly to the identity prefix. |
| `category`, `parentCategory`, `payer` | Direct category, its optional parent and payer or recipient identities. Transfer categories are null. Each identity has `id`, `name`, `nameRu` and Boolean `archived`. CSV uses each prefix plus `Id`, `Name`, `NameRu`, `Archived`. |
| `creator` | The original recording actor from the journal, with a file-local `key` and nullable recorded `label`. Missing creation history means null. CSV uses `creatorKey` and `creatorLabel`. Actor keys identify records by the same creator within one export only. They confer no access and contain no authentication UID. |
| `note`, `scheduleId`, `scheduledDate` | Note and optional schedule identifier and nominal occurrence date. An independently edited occurrence can have a different posting day. |
| `conversions` | Array of recorded quotes. Each includes `currency`, `scale`, `amount`, `minor`, `rate`, `method` and `effectiveDate`. For each target present in the selection, CSV adds five columns. For example, `quote_USD_2_amount`, `quote_USD_2_minor`, `quote_USD_2_rate`, `quote_USD_2_method`, `quote_USD_2_effectiveDate`. The prefix preserves both code and scale. |

Amounts are positive magnitudes. The transaction type determines the direction. Sum only values with matching currency and scale. To reconstruct a decimal, divide the integer minor units by ten raised to the scale, with decimal arithmetic. For example, 12400 minor units at scale 3 equal 12.400.

`CONFIRMED` covers the original denomination, a manual conversion or a recorded settlement. `ESTIMATED` identifies a saved dated reference. An `UNRESOLVED` value retains its intended currency and scale with null amount and minor units. Never substitute zero for a missing value. A recorded rate is a decimal string in target major units per original major unit. `SETTLEMENT` has no inferred rate. `MANUAL_RATE` retains the supplied rate. `FRANKFURTER` retains the rate and effective date. Export never fetches new rates or recalculates an earlier transaction. A [display estimate](reports.md#display-currency) can appear in Reports without a corresponding saved quote. To reconcile the file, compare original amounts by currency first, then check which rows have recorded conversions.
