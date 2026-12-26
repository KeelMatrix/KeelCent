package io.github.keelmatrix.keelcent.ui

import io.github.keelmatrix.keelcent.cloud.Right
import io.github.keelmatrix.keelcent.data.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.time.LocalDate
import java.time.YearMonth

internal data class SavedFilter(val name: String, val filter: HistoryFilter) {
    fun applyTo(active: HistoryFilter): HistoryFilter =
        if (filter.withoutDates() == filter) filter.copy(
            month = active.month, from = active.from, through = active.through
        ) else filter

    override fun toString() = "SavedFilter(redacted)"
}

/** Private to a viewer and a ledger. No serialized Java objects, credentials or category labels. */
internal class FilterStore(noBackupDir: File, private val profile: Profile) {
    private val path: File

    init {
        val identity = "${profile.viewerKey.length}:${profile.viewerKey}${profile.id}"
        val tag = MessageDigest.getInstance("SHA-256").digest(identity.toByteArray()).joinToString("") {
            (it.toInt() and 255).toString(16).padStart(2, '0')
        }
        path = File(noBackupDir, "filters-$tag.json")
    }

    fun read(): List<SavedFilter> = synchronized(lock) {
        if (!canRead()) return emptyList()
        val text = try {
            path.readText()
        } catch (_: java.io.FileNotFoundException) {
            return emptyList()
        }
        val document = JSONObject(text)
        require(document.getInt("format") == 1)
        val rows = document.getJSONArray("filters")
        List(rows.length()) { index ->
            val item = rows.getJSONObject(index)
            SavedFilter(item.getString("name"), decode(item))
        }
    }

    fun add(item: SavedFilter) = modify { previous ->
        require(item.name.isNotBlank() && item.name.length <= 48 &&
            previous.none { it.name.equals(item.name, true) })
        previous + item
    }

    fun remove(item: SavedFilter) = modify { previous -> previous - item }

    private fun canRead() = !profile.deleted && Right.VIEW in profile.rights

    private fun modify(transform: (List<SavedFilter>) -> List<SavedFilter>): List<SavedFilter> =
        synchronized(lock) {
            check(canRead())
            val next = transform(read())
            val rows = JSONArray()
            for (item in next) rows.put(encode(item.filter).put("name", item.name))
            val bytes = JSONObject().put("format", 1).put("filters", rows).toString().toByteArray()
            // Publish only complete snapshots. Surface replacement errors to the sheet.
            val temp = File.createTempFile("filters-", ".tmp", path.parentFile)
            try {
                temp.outputStream().use {
                    it.write(bytes)
                    it.fd.sync()
                }
                Files.move(temp.toPath(), path.toPath(),
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } finally {
                temp.delete()
            }
            next
        }

    private fun MoneyUnit.code() = "$name/$scale"
    private fun String.currency() = MoneyUnit.valueOf(substringBefore('/'), substringAfter('/').toInt())

    private fun encode(f: HistoryFilter) = JSONObject().apply {
        put("month", f.month?.toString())
        put("kind", f.kind?.name)
        put("category", f.category?.id)
        put("payer", f.memberId)
        put("priced", f.unit?.code())
        put("original", f.originalUnit?.code())
        put("missing", f.missingIn?.code())
        put("from", f.from?.toString())
        put("through", f.through?.toString())
        put("accounts", JSONArray(f.accountIds))
        put("categories", JSONArray(f.categoryIds))
        put("payers", JSONArray(f.payerIds))
        put("creators", JSONArray(f.creatorIds))
        put("kinds", JSONArray(f.kinds.map { it.name }))
        put("currencies", JSONArray(f.currencies.map { it.code() }))
        put("minimum", f.minimum?.toPlainString())
        put("maximum", f.maximum?.toPlainString())
        put("recurring", f.recurring)
        put("conversions", JSONArray(f.conversions.map { it.name }))
        put("search", f.search)
        put("direct", f.directCategoryId)
        put("account", f.accountId)
        put("creator", f.creatorId)
        put("entry", f.entryId)
    }

    private fun decode(json: JSONObject): HistoryFilter {
        fun value(key: String) = if (json.has(key)) json.getString(key) else null
        fun strings(key: String): Set<String> {
            val array = json.getJSONArray(key)
            return (0 until array.length()).mapTo(linkedSetOf()) { array.getString(it) }
        }
        return HistoryFilter(
            month = value("month")?.let(YearMonth::parse),
            kind = value("kind")?.let(Kind::valueOf),
            category = value("category")?.let { id ->
                if (id == Category.TRANSFER.id) Category.TRANSFER else profile.categories.first { it.id == id }
            },
            memberId = value("payer"), unit = value("priced")?.currency(),
            originalUnit = value("original")?.currency(), missingIn = value("missing")?.currency(),
            from = value("from")?.let(LocalDate::parse), through = value("through")?.let(LocalDate::parse),
            accountIds = strings("accounts"), categoryIds = strings("categories"),
            payerIds = strings("payers"), creatorIds = strings("creators"),
            kinds = strings("kinds").mapTo(linkedSetOf(), Kind::valueOf),
            currencies = strings("currencies").mapTo(linkedSetOf()) { it.currency() },
            minimum = value("minimum")?.toBigDecimal(), maximum = value("maximum")?.toBigDecimal(),
            recurring = if (json.has("recurring")) json.getBoolean("recurring") else null,
            conversions = strings("conversions").mapTo(linkedSetOf(), ConversionState::valueOf),
            search = json.getString("search"), directCategoryId = value("direct"),
            accountId = value("account"), creatorId = value("creator"), entryId = value("entry")
        )
    }

    private companion object {
        val lock = Any()
    }
}
