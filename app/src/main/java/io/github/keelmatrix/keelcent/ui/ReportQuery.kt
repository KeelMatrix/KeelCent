package io.github.keelmatrix.keelcent.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalInspectionMode
import io.github.keelmatrix.keelcent.cloud.Right
import io.github.keelmatrix.keelcent.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.Serializable
import java.time.LocalDate

/** One query follows the two main tabs. A drill gets a temporary copy on the back stack. */
internal data class ReportQuery(
    val filter: HistoryFilter = HistoryFilter(),
    val preset: PeriodPreset = PeriodPreset.MONTH,
    val offset: Int = 0
) : Serializable {
    fun span(profile: Profile, today: LocalDate): DateSpan {
        if (preset != PeriodPreset.CUSTOM) return preset.span(today, HistoryFilter().entries(profile), offset)
        filter.month?.let { return DateSpan(it.atDay(1), it.atEndOfMonth()) }
        val first = filter.from ?: minOf(profile.entries.minOfOrNull { it.date } ?: today, filter.through ?: today)
        val last = filter.through ?: maxOf(profile.entries.maxOfOrNull { it.date } ?: today, first)
        return DateSpan(first, last)
    }

    fun select(span: DateSpan): ReportQuery =
        ReportQuery(span.applyTo(filter), span.preset)

    fun edited(next: HistoryFilter): ReportQuery {
        val datesChanged = next.month != filter.month || next.from != filter.from || next.through != filter.through
        return when {
            !datesChanged -> copy(filter = next)
            next.withoutDates() == next -> ReportQuery(next, PeriodPreset.ALL)
            else -> ReportQuery(next, PeriodPreset.CUSTOM)
        }
    }
}

private data class DashboardData(val report: Analytics, val previous: Analytics?)
private fun Profile.summarize(current: DateSpan, prior: DateSpan?, grain: Grain, unit: MoneyUnit, filter: HistoryFilter): DashboardData {
    val main = analytics(current, filter, grain, unit)
    return DashboardData(main, prior?.let { analytics(it, filter, grain, unit) })
}

@Composable
internal fun Reports(
    profile: Profile, today: LocalDate,
    shared: ReportQuery? = null, onChange: ((ReportQuery) -> Unit)? = null,
    masked: Boolean = false, unmask: () -> Unit = {}, onBudgets: () -> Unit = {},
    unit: MoneyUnit = profile.unit, setUnit: (MoneyUnit) -> Unit = {},
    separate: Boolean = false, choose: ((MoneyUnit?) -> Unit)? = null,
    onExport: ((HistoryFilter) -> Unit)? = null,
    onDrill: (HistoryFilter) -> Unit
) {
    if (profile.deleted || Right.VIEW !in profile.rights) return
    var local by rememberSaveable { mutableStateOf(ReportQuery()) }
    val query = shared ?: local
    val change = onChange ?: { next: ReportQuery -> local = next }
    val span = remember(profile, today, query.preset, query.offset, query.filter.from, query.filter.through, query.filter.month) {
        query.span(profile, today)
    }
    val active = span.applyTo(query.filter)
    var chosen by rememberSaveable { mutableStateOf<Grain?>(null) }
    val grain = chosen?.takeIf { it in span.grains() } ?: span.recommendedGrain()
    var compare by rememberSaveable { mutableStateOf(true) }
    var custom by rememberSaveable { mutableStateOf<DateSpan?>(null) }
    val previous = if (compare) custom ?: span.previous() else null
    val preview = LocalInspectionMode.current
    val priced = profile.displayRates(unit, listOfNotNull(span, previous), !masked && !preview && choose != null)
    val small = preview || profile.entries.size < 400 && active.search.isEmpty()
    val ready = remember(priced, span, previous, grain, unit, active, masked) {
        if (small && !masked) priced.summarize(span, previous, grain, unit, active) else null
    }
    // Keep the text field focused and the selected section alive while an earlier search cancels.
    var loaded by remember(priced, span, previous, grain, unit, active, masked) { mutableStateOf(ready) }
    if (!masked && !small) LaunchedEffect(priced, span, previous, grain, unit, active) {
        if (active.search.isNotBlank()) delay(150)
        loaded = withContext(Dispatchers.Default) { priced.summarize(span, previous, grain, unit, active) }
    }
    val empty = remember(profile.id, profile.unit, today) {
        profile.copy(entries = emptyList(), accounts = emptyList(), creators = emptyMap(), creatorLabels = emptyMap())
            .analytics(DateSpan(today, today))
    }
    Dashboard(priced, loaded?.report ?: empty, loaded?.previous, onDrill, onBudgets,
        masked = masked, onUnmask = unmask, separate = separate, refreshing = loaded == null && !masked) {
        Column {
            PeriodHeader(profile, span, grain, previous, query.offset, unit, setUnit,
                pick = { change(query.select(it)) },
                move = { delta ->
                    val next = if (query.preset == PeriodPreset.CUSTOM) query.select(span.shift(delta)) else {
                        val shifted = query.copy(offset = query.offset + delta)
                        shifted.copy(filter = shifted.span(profile, today).applyTo(query.filter))
                    }
                    change(next)
                },
                setGrain = { chosen = it },
                setCompare = { enabled, other -> compare = enabled; custom = other })
            if (!masked && choose != null) TotalsPicker(profile, unit, separate, choose)
            if (!masked) FilterControls(profile, active, { next ->
                val dated = query.copy(filter = active)
                change(if (next.withoutDates() == next) query.copy(filter = span.applyTo(next)) else dated.edited(next))
            }, includeDates = false, onExport = onExport)
        }
    }
}
