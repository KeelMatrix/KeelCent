package io.github.keelmatrix.keelcent.portability

import io.github.keelmatrix.keelcent.cloud.Right
import io.github.keelmatrix.keelcent.data.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.util.concurrent.CancellationException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TransactionExportTest {
    private val day = LocalDate.of(2024, 2, 29)
    private val now = Instant.parse("2024-03-02T12:05:31Z")
    private val usd = MoneyUnit.USD
    private val kwd = MoneyUnit.KWD
    private val base = Finance.create("Private", usd, "Cash", 800)
    private val food = base.categories.first { it.icon == Symbol.GROCERIES }
    private val fruit = food.copy(id = "fruit", parentId = food.id, archived = true,
        name = LocalName("Fresh fruit", "Фрукты"))
    private val buyer = Member("buyer", LocalName("Pat", "Ира"), archived = true)
    private val reserve = Account("reserve", LocalName("Reserve", "Резерв"), 0L, true, kwd)
    private val quoted = Entry("quoted", Kind.EXPENSE, 12400L, fruit, base.accounts.first().id, null,
        buyer.id, day, LocalName("Покупка, \"яблоки\";\r\nна рынке"), LocalTime.of(10, 12, 14, 123456789),
        "Asia/Tokyo", 7L, kwd, mapOf(usd to Quote(1550L, "1.25", Quote.FRANKFURTER, day.minusDays(1))),
        scheduleId = "series", scheduledDate = day.minusDays(1))
    private val transfer = quoted.copy(id = "move", kind = Kind.TRANSFER, category = Category.TRANSFER,
        toAccountId = reserve.id, amount = 401L, unit = usd, quotes = mapOf(kwd to Quote(925L)),
        scheduleId = null, scheduledDate = null, note = LocalName("Reserve"))
    private val pending = quoted.copy(id = "pending", unit = MoneyUnit.JPY, amount = 75L, quotes = emptyMap(),
        scheduleId = null, scheduledDate = null, note = LocalName("Later"), date = day.minusDays(1))
    private val ledger = base.copy(
        entries = listOf(quoted, transfer, pending),
        trash = listOf(quoted.copy(id = "trash-only", note = LocalName("NEVER EXPORT"))),
        categories = base.categories + fruit, members = base.members + buyer, accounts = base.accounts + reserve,
        creators = mapOf(quoted.id to "private-uid", transfer.id to "private-uid"),
        creatorLabels = mapOf("private-uid" to "Создатель", "unrelated" to "Unrelated person"),
        ownerUid = "cloud-owner", viewerKey = "user:session", rights = setOf(Right.VIEW, Right.EXPORT)
    )

    private fun encoded(
        profile: Profile = ledger,
        filter: HistoryFilter = HistoryFilter(),
        format: ExportFormat = ExportFormat.JSON
    ) = ByteArrayOutputStream().apply { TransactionExport.write(this, profile, filter, format, now) }
        .toString("UTF-8")

    @Test fun jsonPreservesPostingPrecisionAttributionTransferLegsAndUnknowns() {
        val text = encoded()
        assertTrue(text.startsWith("{"))
        listOf("private-uid", "cloud-owner", "user:session", "Unrelated person", "NEVER EXPORT",
            "trash-only", "EXPORT").forEach { assertFalse(text.contains(it)) }
        val file = JSONObject(text)
        assertEquals("keelcent.transactions", file.getString("format"))
        assertEquals(1, file.getInt("version"))
        assertEquals(now.toString(), file.getString("createdAt"))
        assertEquals(3, file.getInt("count"))
        val rows = file.getJSONArray("transactions")
        assertEquals(3, rows.length())
        val first = rows.getJSONObject(0)
        assertEquals(quoted.note.en, first.getString("note"))
        assertEquals("2024-02-29", first.getString("date"))
        assertEquals("10:12:14.123456789", first.getString("time"))
        assertEquals("2024-02-29T01:12:14.123456789Z", first.getString("derivedInstant"))
        assertEquals("2024-02-28", first.getString("scheduledDate"))
        assertEquals("series", first.getString("scheduleId"))
        assertEquals("7", first.get("revision"))
        assertEquals("12.400", first.getJSONObject("original").get("amount"))
        assertEquals("12400", first.getJSONObject("original").get("minor"))
        assertEquals("ESTIMATED", first.getJSONObject("profileValue").getString("status"))
        assertEquals("15.50", first.getJSONObject("account").getJSONObject("value").get("amount"))
        val quote = first.getJSONArray("conversions").getJSONObject(0)
        assertEquals("1.25", quote.get("rate"))
        assertEquals("FRANKFURTER", quote.getString("method"))
        assertEquals("2024-02-28", quote.getString("effectiveDate"))
        assertEquals("Ира", first.getJSONObject("payer").getString("nameRu"))
        assertEquals("Создатель", first.getJSONObject("creator").getString("label"))
        assertEquals(food.id, first.getJSONObject("parentCategory").getString("id"))
        assertTrue(first.getJSONObject("category").getBoolean("archived"))
        val move = rows.getJSONObject(1)
        assertTrue(move.isNull("category"))
        assertEquals("TRANSFER", move.getString("type"))
        assertEquals("0.925", move.getJSONObject("toAccount").getJSONObject("value").get("amount"))
        assertEquals(first.getJSONObject("creator").get("key"), move.getJSONObject("creator").get("key"))
        assertEquals("SETTLEMENT", move.getJSONArray("conversions").getJSONObject(0).get("method"))
        val last = rows.getJSONObject(2)
        assertTrue(last.isNull("creator"))
        assertEquals("UNRESOLVED", last.getJSONObject("profileValue").get("status"))
        assertTrue(last.getJSONObject("profileValue").isNull("amount"))
    }

    @Test fun reportDrillsAndCombinedFiltersSelectIdenticalRowsInAllFormats() {
        val f = HistoryFilter(from = day, through = day, search = "Покупка Ира",
            accountIds = ledger.accounts.map { it.id }.toSet(), creatorIds = setOf("private-uid"),
            minimum = BigDecimal("12.40"), maximum = BigDecimal("12.4000"),
            payerIds = setOf(buyer.id), categoryIds = setOf(food.id), recurring = true,
            conversions = setOf(ConversionState.ESTIMATED), currencies = setOf(kwd, usd))
        val report = ledger.analytics(DateSpan(day.minusDays(1), day))
        val filters = listOf(f, HistoryFilter(search = "no such transaction"), report.flow.net.filter,
            report.flow.expenses.filter, report.balances.getValue(reserve).last().balance.filter) +
            report.timeline.map { it.flow.expenses.filter } +
            Breakdown.entries.flatMap { group -> report.breakdown(group).map { it.amount.filter } }
        assertEquals(listOf(quoted), f.entries(ledger))
        for (filter in filters) {
            val expected = filter.entries(ledger).map { it.id }
            val json = JSONObject(encoded(filter = filter)).getJSONArray("transactions")
            assertEquals(expected, List(json.length()) { json.getJSONObject(it).getString("id") })
            for ((format, separator) in dialects) {
                val table = parse(encoded(filter = filter, format = format), separator)
                assertEquals(expected, table.map { it.getValue("id") })
            }
        }
    }

    private val dialects = listOf(ExportFormat.CSV_COMMA to ',', ExportFormat.CSV_SEMICOLON to ';')

    // Independent reader for the quoted subset of RFC 4180, including embedded CR/LF and escaped quotes.
    private fun parse(input: String, separator: Char): List<Map<String, String>> {
        assertEquals('\uFEFF', input.first())
        val records = mutableListOf<List<String>>()
        var i = 1
        while (i < input.length) {
            val fields = mutableListOf<String>()
            do {
                check(input[i++] == '"')
                fields += buildString {
                    while (true) {
                        val c = input[i++]
                        if (c == '"') {
                            if (input[i] != '"') break
                            i++
                        }
                        append(c)
                    }
                }
            } while (input[i++] == separator)
            check(input[i - 1] == '\r' && input[i++] == '\n')
            records += fields
        }
        val keys = records.first()
        assertEquals(keys.size, keys.toSet().size)
        return records.drop(1).map {
            assertEquals(keys.size, it.size)
            keys.zip(it).toMap()
        }
    }

    @Test fun csvQuotesMultilineRussianAndEveryFormulaBearingField() {
        val attacks = listOf("=2+2", "+42", "-13", "@formula", "\t1+1", "\rtext", "\ntext",
            "\uFEFF\u200B ＝1", " \t @text", "  +1", "\u00A0-1", "＠cmd", "＋2", "－3")
        val account = base.accounts.single().copy(name = LocalName(" +0", "=Кошелёк"))
        val p = ledger.copy(entries = listOf(quoted) + attacks.mapIndexed { i, value ->
            quoted.copy(id = "row$i", note = LocalName(value))
        }, accounts = listOf(account), creatorLabels = mapOf("private-uid" to "@user"))
        for ((format, separator) in dialects) {
            val rows = parse(encoded(p, format = format), separator)
            val first = rows.first()
            assertEquals(quoted.note.en, first["note"])
            assertEquals("' +0", first["accountName"])
            assertEquals("'=Кошелёк", first["accountNameRu"])
            assertEquals("'@user", first["creatorLabel"])
            assertEquals("12.400", first["originalAmount"])
            assertEquals("1.25", first["quote_USD_2_rate"])
            assertEquals(attacks.map { "'$it" }, rows.drop(1).map { it["note"] })
        }
    }

    @Test fun exactDecimalsAreNotLimitedToSpreadsheetPrecision() {
        val old = MoneyUnit.valueOf("USD", 4)
        val high = quoted.copy(amount = 9_999_999_999_999_999L, unit = old,
            quotes = mapOf(usd to Quote(1L, "0.00000000000001"), MoneyUnit.KZT to Quote(2585L)))
        val p = ledger.copy(entries = listOf(high))
        val original = JSONObject(encoded(p)).getJSONArray("transactions").getJSONObject(0)
        assertEquals("999999999999.9999", original.getJSONObject("original").get("amount"))
        assertEquals("9999999999999999", original.getJSONObject("original").get("minor"))
        assertEquals(4, original.getJSONObject("original").getInt("scale"))
        for ((format, separator) in dialects) {
            val row = parse(encoded(p, format = format), separator).single()
            assertEquals("999999999999.9999", row["originalAmount"])
            assertEquals("25.85", row["quote_KZT_2_amount"])
            assertEquals("0.00000000000001", row["quote_USD_2_rate"])
            assertEquals("MANUAL_RATE", row["quote_USD_2_method"])
        }
    }

    @Test fun absentGrantOrDeletedProfileWritesNothingAndCancellationStopsEarly() {
        val out = ByteArrayOutputStream()
        for (denied in listOf(ledger.copy(rights = setOf(Right.VIEW)), ledger.copy(rights = setOf(Right.EXPORT)),
            ledger.copy(deleted = true))) {
            for (format in ExportFormat.entries) assertThrows(SecurityException::class.java) {
                TransactionExport.write(out, denied, HistoryFilter(), format, now)
            }
        }
        assertEquals(0, out.size())
        var checks = 0
        assertThrows(CancellationException::class.java) {
            TransactionExport.write(out, ledger.copy(entries = List(1000) { quoted.copy(id = "row$it") }),
                HistoryFilter(), ExportFormat.JSON, now) {
                if (++checks == 3) throw CancellationException()
            }
        }
        assertEquals(3, checks)
        assertFalse(out.toString("UTF-8").contains("row999"))
    }

    @Test fun filenamesDescribeScopeWithoutUserData() {
        val filter = HistoryFilter(from = day, through = day, search = "private-query")
        val first = TransactionExport.filename(ExportFormat.CSV_SEMICOLON, filter, now)
        assertTrue(first.startsWith("KeelCent_transactions_2024-02-29_to_2024-02-29_filtered_20240302T120531Z_"))
        assertTrue(first.endsWith(".csv"))
        assertFalse(first.contains("private-query"))
        assertNotEquals(first, TransactionExport.filename(ExportFormat.CSV_SEMICOLON, filter, now))
        assertTrue(TransactionExport.filename(ExportFormat.JSON, HistoryFilter(), now).endsWith(".json"))
    }

    @Test fun streamFiftyThousandTransactionsInBothFormats() {
        val p = ledger.copy(entries = List(50_000) { quoted.copy(id = "bulk-$it") })
        for (format in listOf(ExportFormat.JSON, ExportFormat.CSV_SEMICOLON)) {
            // Count the unique record prefix across arbitrary UTF-8 write boundaries without retaining the file.
            val out = object : OutputStream() {
                val prefix = "bulk-".toByteArray()
                var found = 0
                var position = 0
                var closed = false
                override fun write(b: Int) {
                    if (b == prefix[position].toInt()) {
                        if (++position == prefix.size) {
                            found++
                            position = 0
                        }
                    } else position = if (b == prefix[0].toInt()) 1 else 0
                }
                override fun close() { closed = true }
            }
            TransactionExport.write(out, p, HistoryFilter(), format, now)
            assertEquals(50_000, out.found)
            assertFalse(out.closed)
        }
    }
}
