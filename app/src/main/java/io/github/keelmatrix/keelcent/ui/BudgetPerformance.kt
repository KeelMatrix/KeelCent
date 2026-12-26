package io.github.keelmatrix.keelcent.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.keelmatrix.keelcent.R
import io.github.keelmatrix.keelcent.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate

@Composable
internal fun BudgetPerformance(
    profile: Profile, report: Analytics, previous: Analytics?,
    onDrill: (HistoryFilter) -> Unit, onBudgets: () -> Unit
) {
    var comparing by rememberSaveable { mutableStateOf(false) }
    val active = if (comparing && previous != null) previous else report
    val span = active.span
    val windows = remember(profile, span) { profile.budgetWindows(span) }
    Column {
        if (previous != null) Row(Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(!comparing, { comparing = false }, { Text(stringResource(R.string.ar_current)) })
            FilterChip(comparing, { comparing = true }, { Text(stringResource(R.string.ar_budget_compare)) })
        }
        Text(span.caption(), style = MaterialTheme.typography.titleMedium)
        ManagementHint(stringResource(if (windows.isEmpty()) R.string.ar_budget_none else R.string.ar_budget_scope))
        var index by rememberSaveable(span) { mutableIntStateOf(0) }
        if (windows.isNotEmpty()) {
            val selected = index.coerceIn(windows.indices)
            if (windows.size > 1) Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton({ index = selected - 1 }, enabled = selected > 0) {
                    Icon(Icons.Rounded.ChevronLeft, stringResource(R.string.ar_prev_budget))
                }
                Text(stringResource(R.string.ar_budget_period, selected + 1, windows.size))
                IconButton({ index = selected + 1 }, enabled = selected < windows.lastIndex) {
                    Icon(Icons.Rounded.ChevronRight, stringResource(R.string.ar_next_budget))
                }
            }
            val window = windows[selected]
            key(window.seriesId, span) { BudgetSnapshot(profile, window, active, onDrill) }
        }
        TextButton(onBudgets) { Text(stringResource(R.string.ar_manage)) }
    }
}

@Composable
private fun BudgetSnapshot(profile: Profile, window: BudgetWindow, report: Analytics, onDrill: (HistoryFilter) -> Unit) {
    val today = LocalReportingDay.current
    var cursor by rememberSaveable { mutableStateOf(window.last) }
    val date = cursor.coerceIn(window.first, window.last)
    val preview = LocalInspectionMode.current
    fun calculate() = profile.budgetResults(date, today, window.seriesId).singleOrNull()?.let { row ->
        val compare = report.filter.isFiltered() || row.from < report.span.start || row.through > report.span.end
        row to if (compare) row.contribution(profile, report) else null
    }
    var result by remember(report, date, today) { mutableStateOf(if (preview) calculate() else null) }
    if (!preview) LaunchedEffect(report, date, today) { result = withContext(Dispatchers.Default) { calculate() } }
    val row = result?.first
    if (row == null) LinearProgressIndicator(Modifier.fillMaxWidth())
    else Surface(shape = MaterialTheme.shapes.large) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
            val older = window.before(row.from)
            val newer = window.after(row.through)
            if (older != null || newer != null) Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton({ older?.let { cursor = it } }, enabled = older != null) {
                    Icon(Icons.Rounded.ChevronLeft, stringResource(R.string.ar_next_page))
                }
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    Text(DateSpan(row.from, row.through).caption(), style = MaterialTheme.typography.labelLarge)
                }
                IconButton({ newer?.let { cursor = it } }, enabled = newer != null) {
                    Icon(Icons.Rounded.ChevronRight, stringResource(R.string.ar_previous_page))
                }
            }
            BudgetLine(profile, row, onDrill, detailed = true)
            result?.second?.let { amount ->
                HorizontalDivider()
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .clickable(enabled = amount.count > 0) { onDrill(amount.filter) },
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.ar_matches), Modifier.weight(1f))
                    Text(amount.reportAmount(row.plan.unit), Modifier.widthIn(max = 170.dp))
                    if (amount.count > 0) DrillArrow()
                }
            }
        }
    }
}
