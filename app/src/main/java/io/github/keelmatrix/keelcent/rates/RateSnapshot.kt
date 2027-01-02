package io.github.keelmatrix.keelcent.rates

import io.github.keelmatrix.keelcent.data.MoneyUnit
import io.github.keelmatrix.keelcent.data.Quote
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate

/** Public, daily USD reference tables. Both sides of a cross must exist on one effective day. */
internal class RateSnapshot(
    val date: LocalDate,
    val fetchedAt: Long,
    private val rows: Map<LocalDate, Map<String, BigDecimal>>,
    val refreshFailed: Boolean = false
) {
    private val days = rows.keys.filter { it <= date && it >= date.minusDays(7) }.sortedDescending()
    val latest: LocalDate? get() = days.firstOrNull()

    fun forDay(day: LocalDate): RateSnapshot {
        require(day <= date && day >= date.minusDays(6))
        return if (day == date) this else RateSnapshot(day, fetchedAt, rows, refreshFailed)
    }

    /** Revalue signed wallet balances without the per-transaction input cap. */
    fun balance(amount: Long, original: MoneyUnit, target: MoneyUnit): Long? {
        if (original == target || amount == 0L) return amount
        val table = days.firstNotNullOfOrNull { day ->
            rows.getValue(day).takeIf { original.name in it && target.name in it }
        } ?: return null
        return try {
            BigDecimal.valueOf(amount, original.scale).multiply(table.getValue(target.name))
                .divide(table.getValue(original.name), target.scale, RoundingMode.HALF_EVEN)
                .movePointRight(target.scale).longValueExact()
        } catch (_: ArithmeticException) {
            null
        }
    }

    fun quote(amount: Long, original: MoneyUnit, target: MoneyUnit): Quote? {
        if (amount !in 1..original.maximum || original.name == target.name) return null
        val day = days.firstOrNull { date ->
            val table = rows.getValue(date)
            original.name in table && target.name in table
        } ?: return null
        val table = rows.getValue(day)
        val sourceRate = table.getValue(original.name)
        val targetRate = table.getValue(target.name)
        // Divide the exact decimal product once, at the precision of the target wallet.
        val posting = BigDecimal.valueOf(amount, original.scale).multiply(targetRate)
            .divide(sourceRate, target.scale, RoundingMode.HALF_EVEN).movePointRight(target.scale)
        if (posting.signum() <= 0 || posting > BigDecimal.valueOf(target.maximum)) return null

        // A repeating cross cannot always be written exactly. Choose a bounded decimal whose
        // replay preserves the exact posting even when the rational result lands on a half-cent.
        fun rate(rounding: RoundingMode) = targetRate.divide(sourceRate, 24, rounding)
            .stripTrailingZeros().toPlainString()
        val exact = posting.longValueExact()
        for (rounding in listOf(RoundingMode.HALF_EVEN, RoundingMode.DOWN, RoundingMode.UP)) {
            val replay = Quote.fromRate(amount, original, target, rate(rounding))
            if (replay?.amount == exact) return replay.copy(source = Quote.FRANKFURTER, effectiveDate = day)
        }
        return null
    }
}

internal typealias RateTable = Map<LocalDate, Map<String, BigDecimal>>

private val currencies = MoneyUnit.entries.mapTo(hashSetOf()) { it.name }

/** CSV avoids a binary floating-point conversion of the provider's decimal literals. */
internal fun parseTable(csv: String, start: LocalDate, end: LocalDate): RateTable {
    val lines = csv.lineSequence().iterator()
    require(lines.hasNext() && lines.next().trim() == "date,base,quote,rate")
    val rows = mutableMapOf<LocalDate, MutableMap<String, BigDecimal>>()
    for (line in lines) {
        if (line.isBlank()) continue
        val row = line.split(',')
        require(row.size == 4 && row[1] == "USD")
        val code = row[2]
        if (code !in currencies || code == "USD") continue
        val day = LocalDate.parse(row[0])
        val raw = row[3].trim()
        require(day in start..end && raw.length in 1..50)
        val rate = raw.toBigDecimal()
        require(rate.signum() > 0 && rate.scale() in -24..24 && rate.precision() <= 40)
        val table = rows.getOrPut(day) { mutableMapOf("USD" to BigDecimal.ONE) }
        require(table.put(code, rate) == null)
    }
    require(rows.isNotEmpty())
    return rows
}
