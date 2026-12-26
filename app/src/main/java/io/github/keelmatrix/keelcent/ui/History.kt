package io.github.keelmatrix.keelcent.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FileDownload
import io.github.keelmatrix.keelcent.portability.mayExport
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.keelmatrix.keelcent.R
import io.github.keelmatrix.keelcent.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.LocalDate

@Composable
fun History(
    profile: Profile,
    today: LocalDate,
    initial: HistoryFilter,
    onEntry: (Entry) -> Unit,
    onBack: (() -> Unit)?,
    displayUnit: MoneyUnit? = null,
    onExport: ((HistoryFilter) -> Unit)? = null,
    onFilterChange: ((HistoryFilter) -> Unit)? = null
) {
    var local by rememberSaveable(profile.viewerKey, profile.id, initial) { mutableStateOf(initial) }
    val filter = if (onFilterChange != null) initial else local
    val shownUnit = filter.unit ?: filter.originalUnit ?: displayUnit
    val focus = LocalFocusManager.current
    val filtered = filter != HistoryFilter()
    val change: (HistoryFilter) -> Unit = onFilterChange ?: { local = it }
    val state = rememberLazyListState()
    // A changed query invalidates every old row at once, including on loss of access.
    val preview = LocalInspectionMode.current
    var groups by remember(profile, filter) {
        mutableStateOf(if (preview) filter.days(profile) else null)
    }
    if (!preview) LaunchedEffect(profile, filter) {
        if (filter.search.isNotBlank()) delay(140)
        groups = withContext(Dispatchers.Default) { filter.days(profile) }
    }
    LaunchedEffect(filter) { state.scrollToItem(0) }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(
                start = if (onBack == null) 20.dp else 8.dp,
                end = 20.dp, top = 6.dp, bottom = 4.dp
            ).heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (onBack != null) IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.history_back))
            }
            Text(
                stringResource(R.string.history_title),
                Modifier.weight(1f).semantics { heading() },
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            if (onExport != null && profile.mayExport()) IconButton({ onExport(filter) }) {
                Icon(Icons.Rounded.FileDownload, stringResource(R.string.files_export))
            }
        }
        val filters: @Composable () -> Unit = {
            FilterControls(profile, filter, change, includeDates = true)
        }
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            val pinFilters = maxHeight >= 360.dp
            val days = groups
            LazyColumn(
                state = state,
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 24.dp)
            ) {
                if (pinFilters) {
                    stickyHeader { Surface(color = MaterialTheme.colorScheme.background, content = filters) }
                } else item { filters() }
                if (days == null) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                else if (days.isEmpty()) item {
                    Column(
                        Modifier.fillMaxWidth().padding(vertical = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            stringResource(if (filtered) R.string.history_no_results else R.string.history_empty),
                            color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center
                        )
                        if (filtered) TextButton(onClick = {
                            focus.clearFocus()
                            change(HistoryFilter())
                        }) { Text(stringResource(R.string.history_show_all)) }
                    }
                }
                days?.forEach { (day, entries) ->
                    item(key = day.toString()) { DayHeading(day, today, entries, shownUnit) }
                    items(entries, key = { it.id }) { entry ->
                        TransactionRow(profile, entry, reportUnit = shownUnit) {
                            focus.clearFocus()
                            onEntry(entry)
                        }
                    }
                }
            }
        }
    }
}

private fun HistoryFilter.days(profile: Profile) = entries(profile).groupBy { it.date }

@Composable
private fun DayHeading(day: LocalDate, today: LocalDate, entries: List<Entry>, reportUnit: MoneyUnit?) {
    val date = when (day) {
        today -> stringResource(R.string.history_today)
        today.minusDays(1) -> stringResource(R.string.history_yesterday)
        else -> displayDate(day)
    }
    Row(
        Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            date, Modifier.weight(1f).semantics { heading() },
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold
        )
        if (entries.size > 1) {
            // A drill uses its reporting unit. Ordinary History keeps original currencies separate.
            val byUnit = remember(entries, reportUnit) {
                entries.filter { it.kind != Kind.TRANSFER }.groupBy { reportUnit ?: it.unit }
                    .mapValues { (unit, rows) -> rows.flow(unit).net }
            }
            Column(Modifier.fillMaxWidth(.58f), horizontalAlignment = Alignment.End) {
                byUnit.forEach { (unit, net) ->
                    val label = when {
                        LocalPrivacyMask.current -> "••••"
                        net.missing == net.count -> stringResource(R.string.fx_pending_unit, unit.name)
                        else -> (if (net.known > 0 && !net.estimated && net.missing == 0) "+" else "") +
                            net.reportAmount(unit)
                    }
                    Fitted(label, MaterialTheme.typography.labelLarge.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.End))
                }
            }
        }
    }
}
