package io.github.keelmatrix.keelcent.portability

import android.util.JsonWriter
import io.github.keelmatrix.keelcent.cloud.Right
import io.github.keelmatrix.keelcent.data.*
import java.io.OutputStream
import java.io.Writer
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

internal enum class ExportFormat { CSV_COMMA, CSV_SEMICOLON, JSON }

/** One live entry per record in History order. No serialization of a Profile, binding or credential. */
internal object TransactionExport {
    private val stamp = DateTimeFormatter.ofPattern("uuuuMMdd'T'HHmmss'Z'", Locale.ROOT).withZone(ZoneOffset.UTC)

    fun filename(format: ExportFormat, filter: HistoryFilter, at: Instant = Instant.now()): String {
        val scope = when {
            filter.month != null -> filter.month.toString()
            filter.from != null || filter.through != null ->
                "${filter.from ?: "start"}_to_${filter.through ?: "end"}"
            else -> "all-dates"
        }
        val suffix = if (filter.isFiltered()) "_filtered" else ""
        val ext = if (format == ExportFormat.JSON) "json" else "csv"
        return "KeelCent_transactions_$scope$suffix" +
            "_${stamp.format(at)}_${UUID.randomUUID().toString().take(8)}.$ext"
    }

    /** Caller owns the stream. Publish only after successful completion and a final authorization check. */
    fun write(
        output: OutputStream, profile: Profile, filter: HistoryFilter, format: ExportFormat,
        createdAt: Instant = Instant.now(), checkActive: () -> Unit = {}
    ) {
        if (profile.deleted || Right.VIEW !in profile.rights || Right.EXPORT !in profile.rights)
            throw SecurityException("Export not permitted")
        checkActive()
        val entries = filter.entries(profile)
        val writer = output.bufferedWriter(Charsets.UTF_8)
        val records = Records(profile, entries, checkActive)
        when (format) {
            ExportFormat.JSON -> records.json(JsonWriter(writer), createdAt)
            ExportFormat.CSV_COMMA -> records.csv(writer, ',')
            ExportFormat.CSV_SEMICOLON -> records.csv(writer, ';')
        }
        checkActive()
        writer.flush()
    }

    private class Records(
        val profile: Profile, val entries: List<Entry>, val checkActive: () -> Unit
    ) {
        private val accounts = profile.accounts.associateBy { it.id }
        private val payers = profile.members.associateBy { it.id }
        private val actors = mutableMapOf<String, String>()

        private fun each(block: (Entry) -> Unit) {
            entries.forEachIndexed { index, entry ->
                if (index % 128 == 0) checkActive()
                block(entry)
            }
        }

        // Scope aliases to the selected records. Never reveal a Firebase UID or infer authors from payers.
        private inner class Row(val entry: Entry) {
            val account = accounts.getValue(entry.accountId)
            val destination = entry.toAccountId?.let(accounts::getValue)
            val category = entry.category.takeUnless { entry.kind == Kind.TRANSFER }
            val parent = category?.takeIf { it.parentId != null }?.let(profile::root)
            val payer = payers.getValue(entry.memberId)
            private val actor = profile.creators[entry.id]
            val creator = actor?.let { actors.getOrPut(it) { "creator-${actors.size + 1}" } }
            val label = actor?.let { profile.creatorLabels[it] }?.takeIf { it.isNotBlank() }
            val time = entry.time.format(DateTimeFormatter.ISO_LOCAL_TIME)
            val instant = entry.date.atTime(entry.time).atZone(ZoneId.of(entry.zone)).toInstant().toString()
        }

        fun json(out: JsonWriter, createdAt: Instant) = with(out) {
            beginObject()
            name("format").value("keelcent.transactions")
            name("version").value(1L)
            name("createdAt").value(createdAt.toString())
            name("count").value(entries.size.toLong())
            name("transactions").beginArray()
            each { e ->
                val row = Row(e)
                beginObject()
                name("id").value(e.id)
                name("revision").value(e.revision.toString())
                name("type").value(e.kind.name)
                name("date").value(e.date.toString())
                name("time").value(row.time)
                name("zone").value(e.zone)
                name("derivedInstant").value(row.instant)
                money("original", e, e.unit)
                money("profileValue", e, profile.unit)
                account("account", e, row.account)
                account("toAccount", e, row.destination)
                category("category", row.category)
                category("parentCategory", row.parent)
                name("payer").beginObject()
                identity(row.payer.id, row.payer.name, row.payer.archived)
                endObject()
                name("creator")
                if (row.creator == null) nullValue() else {
                    beginObject()
                    name("key").value(row.creator)
                    name("label").value(row.label)
                    endObject()
                }
                name("note").value(e.note.en)
                name("scheduleId").value(e.scheduleId)
                name("scheduledDate").value(e.scheduledDate?.toString())
                name("conversions").beginArray()
                e.quotes.forEach { (target, quote) ->
                    beginObject()
                    denomination(target, quote.amount)
                    name("rate").value(quote.rate)
                    name("method").value(quote.method())
                    name("effectiveDate").value(quote.effectiveDate?.toString())
                    endObject()
                }
                endArray()
                endObject()
            }
            endArray()
            endObject()
            Unit
        }

        fun csv(out: Writer, delimiter: Char) {
            val targets = sortedSetOf(compareBy<MoneyUnit> { it.name }.thenBy { it.scale })
            each { targets.addAll(it.quotes.keys) }
            val header = buildList {
                addAll(listOf("id", "revision", "type", "date", "time", "zone", "derivedInstant"))
                addAll(moneyColumns("original"))
                addAll(moneyColumns("profileValue"))
                for (key in listOf("account", "toAccount")) {
                    addAll(identityColumns(key))
                    addAll(moneyColumns(key))
                }
                for (key in listOf("category", "parentCategory", "payer")) addAll(identityColumns(key))
                addAll(listOf("creatorKey", "creatorLabel", "note", "scheduleId", "scheduledDate"))
                for (unit in targets) {
                    val key = "quote_${unit.name}_${unit.scale}_"
                    addAll(listOf("amount", "minor", "rate", "method", "effectiveDate").map { key + it })
                }
            }
            out.write("\uFEFF")
            out.csvLine(header, delimiter)
            each { e ->
                val row = Row(e)
                val cells = buildList<String?>(header.size) {
                    add(e.id)
                    add(e.revision.toString())
                    add(e.kind.name)
                    add(e.date.toString())
                    add(row.time)
                    add(e.zone)
                    add(row.instant)
                    money(e, e.unit)
                    money(e, profile.unit)
                    for (account in listOf(row.account, row.destination)) {
                        identity(account?.id, account?.name, account?.archived)
                        money(e, account?.unit)
                    }
                    for (category in listOf(row.category, row.parent)) {
                        identity(category?.id, category?.name, category?.archived)
                    }
                    identity(row.payer.id, row.payer.name, row.payer.archived)
                    add(row.creator)
                    add(row.label)
                    add(e.note.en)
                    add(e.scheduleId)
                    add(e.scheduledDate?.toString())
                    for (unit in targets) {
                        val quote = e.quotes[unit]
                        add(quote?.amount?.let(unit::decimal))
                        add(quote?.amount?.toString())
                        add(quote?.rate)
                        add(quote?.method())
                        add(quote?.effectiveDate?.toString())
                    }
                }
                check(cells.size == header.size)
                out.csvLine(cells, delimiter)
            }
        }
    }
}

private fun Quote.method() = when {
    estimated -> "FRANKFURTER"
    rate != null -> "MANUAL_RATE"
    else -> "SETTLEMENT"
}

private fun JsonWriter.identity(id: String, label: LocalName, archived: Boolean) {
    name("id").value(id)
    name("name").value(label.en)
    name("nameRu").value(label.ru)
    name("archived").value(archived)
}

private fun JsonWriter.denomination(unit: MoneyUnit, amount: Long?) {
    name("currency").value(unit.name)
    name("scale").value(unit.scale.toLong())
    name("amount").value(amount?.let(unit::decimal))
    name("minor").value(amount?.toString())
}

private fun JsonWriter.money(key: String, e: Entry, unit: MoneyUnit) {
    name(key).beginObject()
    denomination(unit, e.amountIn(unit))
    name("status").value(e.conversionState(unit).name)
    endObject()
}

private fun JsonWriter.account(key: String, e: Entry, account: Account?) {
    name(key)
    if (account == null) nullValue() else {
        beginObject()
        identity(account.id, account.name, account.archived)
        money("value", e, account.unit)
        endObject()
    }
}

private fun JsonWriter.category(key: String, category: Category?) {
    name(key)
    if (category == null) nullValue() else {
        beginObject()
        identity(category.id, category.name, category.archived)
        endObject()
    }
}

private fun moneyColumns(key: String) = listOf("Currency", "Scale", "Amount", "Minor", "Status").map { key + it }
private fun identityColumns(key: String) = listOf("Id", "Name", "NameRu", "Archived").map { key + it }

private fun MutableList<String?>.identity(id: String?, name: LocalName?, archived: Boolean?) {
    add(id)
    add(name?.en)
    add(name?.ru)
    add(archived?.toString())
}

private fun MutableList<String?>.money(e: Entry, unit: MoneyUnit?) {
    val amount = unit?.let(e::amountIn)
    add(unit?.name)
    add(unit?.scale?.toString())
    add(if (unit == null || amount == null) null else unit.decimal(amount))
    add(amount?.toString())
    add(unit?.let { e.conversionState(it).name })
}

private fun Writer.csvLine(cells: List<String?>, delimiter: Char) {
    cells.forEachIndexed { i, raw ->
        if (i != 0) append(delimiter)
        append('"')
        if (raw != null) {
            if (raw.needsTextPrefix()) append('\'')
            append(raw.replace("\"", "\"\""))
        }
        append('"')
    }
    append("\r\n")
}

// Quoting alone does not neutralize formulas. Guard every cell including names, IDs and notes.
private fun String.needsTextPrefix(): Boolean {
    for (char in this) when {
        char in "=+-@＝＋－＠\t\r\n" -> return true
        char.isWhitespace() || char.isISOControl() || char.category == CharCategory.FORMAT -> continue
        else -> return false
    }
    return false
}
