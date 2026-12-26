package io.github.keelmatrix.keelcent.data

import java.math.BigInteger
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

/** Independent integer and calendar oracles. Do not use application sums to generate expectations. */
class FinancialReferenceTest {
    private val units = listOf(MoneyUnit.JPY, MoneyUnit.USD, MoneyUnit.KWD, MoneyUnit.valueOf("CLF"))
    private val first = LocalDate.of(2016, 1, 1)

    @Test fun exactRationalRateRoundingAcrossFractionalCurrencies() {
        val random = Random(8991)
        for (source in units) for (target in units) {
            if (source == target) continue
            repeat(400) {
                val input = random.nextLong(1, source.maximum + 1)
                val rate = random.nextLong(1, 1_000_000_000)
                val scale = random.nextInt(0, 14)
                val literal = if (scale == 0) rate.toString() else rate.toString().padStart(scale + 1, '0')
                    .let { it.dropLast(scale) + "." + it.takeLast(scale) }
                val numerator = input.toBigInteger() * rate.toBigInteger() * BigInteger.TEN.pow(target.scale)
                val denominator = BigInteger.TEN.pow(source.scale + scale)
                val (whole, remainder) = numerator.divideAndRemainder(denominator)
                val halfway = (remainder + remainder).compareTo(denominator)
                val rounded = if (halfway > 0 || halfway == 0 && whole.testBit(0)) whole + BigInteger.ONE else whole
                val expected = if (rounded.signum() > 0 && rounded <= target.maximum.toBigInteger())
                    rounded.longValueExact() else null
                assertEquals(expected, Quote.fromRate(input, source, target, literal)?.amount)
            }
        }
    }

    @Test fun convertedAndRecoverableAmountsRespectSignedLongBoundary() {
        val unit = MoneyUnit.valueOf("CLF")
        val opening = -(Long.MAX_VALUE % unit.maximum)
        val base = Finance.create("Boundary", unit, "Wallet", opening)
        val expense = Entry("expense", Kind.EXPENSE, 1L, base.categories.first(), base.accounts.single().id,
            null, base.members.single().id, first, LocalName(""), zone = "UTC", revision = 1, unit = MoneyUnit.JPY,
            quotes = mapOf(unit to Quote(unit.maximum)))
        val count = (Long.MAX_VALUE / unit.maximum).toInt()
        val p = Finance.validate(base.copy(entries = List(count) { expense.copy(id = "row$it") }))
        assertEquals(-Long.MAX_VALUE, p.accountBalance(base.accounts.single().id))
        val extra = expense.copy(quotes = mapOf(unit to Quote(1)))
        assertThrows(ArithmeticException::class.java) { Finance.validate(p.copy(trash = listOf(extra))) }
        assertThrows(ArithmeticException::class.java) { Finance.validate(p.copy(entries = p.entries + extra)) }
    }

    @Test fun multiYearLedgerAgreesWithIndependentWalletAndCashBook() {
        val random = Random(6663)
        val base = Finance.create("Reference", MoneyUnit.USD, "Initial", 0)
        val accounts = units.mapIndexed { index, unit ->
            Account("a$index", LocalName("Wallet $index"), -12345L + index, archived = index == 3, unit = unit)
        }
        val parent = base.categories.first()
        val child = parent.copy(id = "child", parentId = parent.id, name = LocalName("Child"), archived = true)
        val salary = base.categories.first { it.kind == Kind.INCOME }
        val active = mutableListOf<Entry>()
        val removed = mutableListOf<Entry>()
        val expected = accounts.associate { it.id to it.opening.toBigInteger() }.toMutableMap()
        val pending = accounts.associate { it.id to 0 }.toMutableMap()
        val income = mutableMapOf<YearMonth, Long>()
        val expense = mutableMapOf<YearMonth, Long>()
        val missing = mutableMapOf<YearMonth, Int>()
        repeat(6_000) { index ->
            val whenPaid = first.plusDays(random.nextLong(3653))
            val month = YearMonth.from(whenPaid)
            val source = accounts.random(random)
            val kind = Kind.entries.random(random)
            val destination = if (kind == Kind.TRANSFER) accounts.filter { it != source }.random(random) else null
            val unit = units.random(random)
            val amount = random.nextLong(1, 200_000)
            val values = units.filter { it != unit && random.nextInt(4) != 0 }
                .associateWith { random.nextLong(1, 500_000) } + (unit to amount)
            val category = when (kind) {
                Kind.EXPENSE -> if (index % 2 == 0) child else parent
                Kind.INCOME -> salary
                Kind.TRANSFER -> Category.TRANSFER
            }
            val row = Entry("posted$index", kind, amount, category, source.id, destination?.id,
                base.members.single().id, whenPaid, LocalName("Test"), zone = "Pacific/Auckland",
                unit = unit, revision = 1, quotes = (values - unit).mapValues { Quote(it.value) })
            if (index % 13 == 0) {
                removed.add(row)
                return@repeat
            }
            active.add(row)
            fun post(account: Account, sign: Int) {
                val settled = values[account.unit]
                if (settled == null) pending[account.id] = pending.getValue(account.id) + 1
                else expected[account.id] = expected.getValue(account.id) + (settled * sign).toBigInteger()
            }
            post(source, if (kind == Kind.INCOME) 1 else -1)
            if (destination != null) post(destination, 1) else {
                val value = values[base.unit]
                if (value == null) missing[month] = (missing[month] ?: 0) + 1
                else {
                    val book = if (kind == Kind.INCOME) income else expense
                    book[month] = (book[month] ?: 0L) + value
                }
            }
        }
        val p = Finance.validate(base.copy(accounts = accounts, categories = base.categories + child,
            entries = active.sortedWith(newestFirst), trash = removed))
        val report = p.analytics(DateSpan(first, first.plusDays(3652)), grain = Grain.MONTH)
        for (account in accounts) {
            val balance = expected.getValue(account.id).longValueExact()
            assertEquals(balance, p.accountBalance(account.id))
            val point = report.balances.getValue(account).last().balance
            assertEquals(balance, point.known)
            assertEquals(pending.getValue(account.id), point.missing)
            assertEquals(point.missing, p.pending(account.unit))
        }
        for (point in report.timeline) {
            val month = YearMonth.from(point.span.start)
            val home = p.monthSummary(month)
            assertEquals(income[month] ?: 0L, home.income)
            assertEquals(expense[month] ?: 0L, home.spent)
            assertEquals(missing[month] ?: 0, home.missingIncome + home.missingExpenses)
            assertEquals(home.income - home.spent, point.flow.net.known)
            assertEquals(home.missingIncome + home.missingExpenses, point.flow.net.missing)
            assertEquals(home.spent, home.categories[parent] ?: 0L)
            val drill = point.flow.expenses.filter.entries(p)
            assertTrue(drill.all { YearMonth.from(it.date) == month && it.kind == Kind.EXPENSE })
            assertEquals(home.spent, drill.sumOf { if (it.unit == p.unit) it.amount else it.quotes[p.unit]?.amount ?: 0L })
        }
    }

    @Test fun rollingBudgetsMatchPerPeriodReferenceForOverlappingScopesAndEmptyMonths() {
        val base = Finance.create("Budget", MoneyUnit.USD, "Cash", 0)
        val parent = base.categories.first()
        val child = parent.copy(id = "child", name = LocalName("Child"), parentId = parent.id)
        val scopes = listOf(null, parent.id, child.id)
        val plans = scopes.mapIndexed { i, category ->
            BudgetPlan("plan$i", "plan$i", category, 10_000, base.unit, BudgetPeriod.MONTHLY,
                first, first.plusDays(30), true, true)
        }
        val random = Random(2402)
        val costs = Array(3) { LongArray(120) }
        val rows = List(1000) { i ->
            val month = random.nextInt(120)
            val group = random.nextInt(3)
            val amount = random.nextLong(1, 4000)
            val date = YearMonth.from(first.plusMonths(month.toLong())).atEndOfMonth()
            val category = listOf(base.categories[1], parent, child)[group]
            if (month % 7 != 0) for (j in 0..group) costs[j][month] += amount
            Entry("expense$i", Kind.EXPENSE, amount, category, base.accounts.single().id, null,
                base.members.single().id, date, LocalName(""), zone = "UTC", revision = 1, unit = base.unit)
        }.filter { ChronoUnit.MONTHS.between(first, it.date.withDayOfMonth(1)) % 7 != 0L }
        val p = Finance.validate(base.copy(categories = base.categories + child, plans = plans, entries = rows))
        val carried = LongArray(3)
        for (month in 0 until 120) {
            val day = first.plusMonths(month.toLong())
            val results = p.budgetResults(day).associateBy { it.plan.categoryId }
            for (i in scopes.indices) {
                val actual = results.getValue(scopes[i])
                assertEquals(costs[i][month], actual.spent)
                assertEquals(carried[i].toBigInteger(), actual.carry)
                val remaining = carried[i] + 10_000 - costs[i][month]
                assertEquals(remaining.toBigInteger(), actual.remaining)
                carried[i] = maxOf(0L, remaining)
            }
            assertEquals(costs[0][month], p.monthSummary(YearMonth.from(day)).spent)
        }
    }

    @Test fun missedSlotsAcrossDecadesLeapYearsAndSkippedCivilDay() {
        val base = Finance.create("Schedule", MoneyUnit.USD, "Cash", 0)
        val start = LocalDate.of(2000, 2, 29)
        val draft = Entry("", Kind.EXPENSE, 1L, base.categories.first(), base.accounts.first().id,
            null, base.members.first().id, start, LocalName("Test"), LocalTime.NOON, "Pacific/Apia", unit = base.unit)
        val yearly = Schedule("yearly", draft, Frequency.YEARLY)
        val skipped = LocalDate.of(2011, 12, 30)
        val daily = Schedule("daily", draft.copy(date = skipped), Frequency.DAILY, count = 2)
        val p = base.copy(schedules = listOf(yearly, daily))
        val now = Instant.parse("2025-12-01T00:00:00Z")
        val due = p.due(now)
        assertEquals(28, due.size)
        val anniversaries = due.filter { it.scheduleId == yearly.id }
        assertEquals((2000..2025).map { YearMonth.of(it, 2).atEndOfMonth() }, anniversaries.map { it.date })
        val posted = due.fold(p) { current, change -> current.applyChange(change, now) }
        val edge = posted.entries.filter { it.scheduleId == daily.id }
        assertEquals(setOf(skipped, skipped.plusDays(1)), edge.map { it.scheduledDate }.toSet())
        assertEquals(setOf(skipped.plusDays(1)), edge.map { it.date }.toSet())
        assertEquals(2, edge.map { it.id }.distinct().size)
        assertTrue(posted.due(now).isEmpty())
        assertEquals(-28L, posted.accountBalance(base.accounts.single().id))
    }
}
