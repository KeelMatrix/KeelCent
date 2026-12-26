# KeelCent full-profile JSON backup

A backup is a manual, offline snapshot of one authorized Room profile. This file restores a new independent ledger. A filtered [transaction export](exports.md) is a different document and cannot restore a profile. Neither file is encrypted. A backup can contain balances, private notes, payer names, creator labels and historical email addresses. Save it to a destination you trust. Anyone with this file can read its contents.

## Format 1

`portability/BackupJson.kt` writes one compact UTF-8 JSON object without a byte-order mark or trailing newline. The versioned document uses fixed keys, array order and field order. Preserve the original bytes, including whitespace. Reformatting with an editor invalidates the integrity check.

| Key in order | Meaning |
| --- | --- |
| `format` | Exact discriminator `keelcent.profile` |
| `version` | Integer backup format version, initially 1 |
| `schema` | Source Room schema version 7. The local restore receipt table itself is excluded. |
| `createdAt` | UTC ISO 8601 instant |
| `counts` | Exact array lengths for every records section, including tombstones and all retained events |
| `records` | The ordered tables listed below, with one object per financial record |
| `fingerprint` | Lowercase hexadecimal SHA-256 of the records portion, independent of the backup creation time |
| `sha256` | Lowercase hexadecimal SHA-256 of the preceding document prefix including metadata and fingerprint |

The fingerprint covers the UTF-8 bytes starting at the comma immediately before `"records"` and ending at that object's closing brace. The outer digest starts at the opening brace of the document and ends at the closing quote of the fingerprint value. Readers reconstruct the canonical document and compare the entire content against the input. Changes to counts, order, fields, labels, timestamps or amounts invalidate the file. The checksums detect corruption. They do not prove the origin of an untrusted file or authenticate its author.

### Financial tables in order

The financial row shapes follow `cloud/RowCodec.kt` at format 3 with the exclusions and identity mapping below. The backup format version is independent of synchronization. Future wire changes must preserve this version's interpretation or supply an explicit decoder for it.

| Array | Preserved details |
| --- | --- |
| `profiles` | Exactly one live profile, name, default currency, scale and local owner reference |
| `members` | Payer names in both languages, optional inert identity references and archive state |
| `accounts` | Wallet names, opening balances, denominations and archive state |
| `categories` | Income or expense type, localized names, icon, tint, parent references and archives |
| `budgets`, `favorites` | Original category limits, currencies, favorite positions and tombstones |
| `plans` | Series and version IDs, inclusive interval, optional scope, denomination, limit, repeat and rollover flags |
| `schedules`, `skips` | Income and expense templates, dates, wall time, zone, cadence, effective day, end conditions, pause or cancellation, skipped nominal dates |
| `entries` | Posted and recoverably deleted transactions, payer, source and destination wallets, category, date and time, amount, historical conversions, note and optional scheduled slot |
| `events` | Ordered journal records with `entryId`, historical `actor` alias, `label`, epoch-millisecond `at`, nullable `before` and required `after` entry snapshots |

Integer monetary values represent minor units, paired with an ISO currency and its saved `scale`. Readers must preserve signed 64-bit integers without a floating-point intermediate. The ledger guide describes the [quote encoding and monetary invariants](ledger.md#money-and-balances). Calendar days are signed epoch-day integers. Wall times are nanoseconds since local midnight. Zones are stored by ID. Financial audit timestamps are UTC epoch milliseconds. Records preserve their own revision and their creation, modification and optional deletion metadata.

Financial record IDs remain intact in the document to preserve reference integrity. Actor, owner and member-identity references are mapped consistently to profile-local aliases. The journal omits superseded local versions and replaces cloud operation IDs with new local event references. It retains actual historical labels independently from payer identities. Device identities, credentials, account bindings, membership grants, invitations, upload queues, server checkpoints, saved filters and restore receipts are excluded. There is no automatic upload, invitation or access grant on import.

## Validation and portability

Before showing a preview, KeelCent checks the type and version, UTF-8 encoding, complete section counts, integrity digests, identifiers, local references, monetary precision, audit events and full financial invariants. Missing currencies, duplicate keys, foreign references, unsupported versions and damaged files fail before any ledger write. The decoder consumes entries and journal records one at a time. To bound memory and parsing work, format 1 accepts up to 500,000 combined rows across all sections, 512 MiB of encoded data and 128 KiB per encoded string including its closing quote. The writer applies the same bounds. Both operations may need additional memory for the validated ledger.

After review and explicit confirmation, restoration generates independent identifiers, rewrites references including deterministic occurrences, and saves the new ledger and its duplicate-detection receipt in one transaction. The original ledger and its synchronization state are unaffected. Keep the source and its backup until you verify the restored balances, reports, archived records, schedule status and transaction history. For a different device, Firebase project or a future production app, use the backup through the native document picker. No access to the original Firebase instance is necessary.
