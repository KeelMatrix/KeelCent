package io.github.keelmatrix.keelcent.ui

import io.github.keelmatrix.keelcent.data.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class ReportQueryTest {
    private val today = LocalDate.of(2024, 3, 15)
    private val profile = Finance.create("Isolated", MoneyUnit.USD, "Cash", 0L)

    @Test fun switchingTabsAndClearingDatesPreservesSearchAndCalendarSteps() {
        val q = ReportQuery(offset = -1)
        val february = q.span(profile, today)
        assertEquals(29L, february.days)
        val history = february.applyTo(q.filter)
        val edited = q.copy(filter = history).edited(history.copy(search = "taxi"))
        assertEquals(february, edited.span(profile, today))
        assertEquals(15L, edited.copy(offset = 0).span(profile, today).days)
        val custom = edited.edited(edited.filter.copy(through = today))
        assertEquals(DateSpan(february.start, today), custom.span(profile, today))
        val all = custom.edited(custom.filter.withoutDates())
        assertEquals(PeriodPreset.ALL, all.preset)
        assertEquals("taxi", all.filter.search)
    }
}
