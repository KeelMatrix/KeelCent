package io.github.keelmatrix.keelcent.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.keelmatrix.keelcent.R
import io.github.keelmatrix.keelcent.data.*
import java.time.LocalDate
import java.time.format.DateTimeFormatter

internal val LocalReportingDay = compositionLocalOf { LocalDate.now() }

private val PeriodPreset.label get() = when (this) {
    PeriodPreset.TODAY -> R.string.ar_today
    PeriodPreset.YESTERDAY -> R.string.ar_yesterday
    PeriodPreset.WEEK -> R.string.ar_week
    PeriodPreset.LAST_WEEK -> R.string.ar_last_week
    PeriodPreset.MONTH -> R.string.ar_month
    PeriodPreset.LAST_MONTH -> R.string.ar_last_month
    PeriodPreset.QUARTER -> R.string.ar_quarter
    PeriodPreset.LAST_QUARTER -> R.string.ar_last_quarter
    PeriodPreset.YEAR -> R.string.ar_year
    PeriodPreset.LAST_YEAR -> R.string.ar_last_year
    PeriodPreset.DAYS_7 -> R.string.ar_days_7
    PeriodPreset.DAYS_30 -> R.string.ar_days_30
    PeriodPreset.DAYS_90 -> R.string.ar_days_90
    PeriodPreset.DAYS_365 -> R.string.ar_days_365
    PeriodPreset.ALL -> R.string.ar_all
    PeriodPreset.CUSTOM -> R.string.ar_custom
}

private val Grain.label get() = when (this) {
    Grain.DAY -> R.string.ar_day
    Grain.WEEK -> R.string.ar_weeks
    Grain.MONTH -> R.string.ar_months
    Grain.YEAR -> R.string.ar_years
}

@Composable
internal fun DateSpan.caption(): String {
    if (start == end) return displayDate(start)
    val locale = appLocale()
    val pattern = when {
        start.year != end.year -> if (locale.language == "ru") "d MMM yyyy" else "MMM d, yyyy"
        start.month == end.month -> if (locale.language == "ru") "d" else "MMM d"
        else -> if (locale.language == "ru") "d MMM" else "MMM d"
    }
    val last = if (start.year == end.year && start.month == end.month && locale.language != "ru")
        end.format(DateTimeFormatter.ofPattern("d, yyyy", locale)) else displayDate(end)
    return start.format(DateTimeFormatter.ofPattern(pattern, locale)) + " – " + last
}

@Composable
internal fun DateRangeDialog(
    profile: Profile, initial: DateSpan?, onPick: (DateSpan) -> Unit, onDismiss: () -> Unit
) {
    val now = LocalReportingDay.current
    var start by rememberSaveable { mutableStateOf(initial?.start ?: now.withDayOfMonth(1)) }
    var end by rememberSaveable { mutableStateOf(initial?.end ?: now) }
    var chooseStart by rememberSaveable { mutableStateOf<Boolean?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text(stringResource(R.string.ar_period)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.ar_custom), style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(true, false).forEach { first ->
                        OutlinedButton({ chooseStart = first }, Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp)) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(stringResource(if (first) R.string.ar_start else R.string.ar_end),
                                    style = MaterialTheme.typography.labelSmall)
                                Text(displayDate(if (first) start else end), style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
                if (end < start) Text(stringResource(R.string.ar_order), color = MaterialTheme.colorScheme.error)
                Spacer(Modifier.height(8.dp))
                for (pair in PeriodPreset.entries.filterNot { it == PeriodPreset.CUSTOM }.chunked(2)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        pair.forEach { preset ->
                            val active = initial?.preset == preset
                            Surface(onClick = { onPick(preset.span(now, profile.entries)) },
                                modifier = Modifier.weight(1f).heightIn(min = 46.dp), shape = MaterialTheme.shapes.medium,
                                color = if (active) MaterialTheme.colorScheme.primaryContainer
                                    else MaterialTheme.colorScheme.surface) {
                                Box(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), contentAlignment = Alignment.CenterStart) {
                                    Text(stringResource(preset.label), style = MaterialTheme.typography.labelLarge)
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                }
            }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
        confirmButton = { Button({ onPick(DateSpan(start, end)) }, enabled = start <= end) {
            Text(stringResource(R.string.ar_apply))
        } }
    )
    chooseStart?.let { first ->
        PlanDatePicker((if (first) start else end).coerceIn(LocalDate.of(1900,1,1), LocalDate.of(9999,12,31)),
            { chooseStart = null }) { if (first) start = it else end = it }
    }
}

@Composable
internal fun PeriodHeader(
    profile: Profile, span: DateSpan, grain: Grain, comparison: DateSpan?, offset: Int,
    unit: MoneyUnit, setUnit: (MoneyUnit) -> Unit,
    pick: (DateSpan) -> Unit, move: (Int) -> Unit, setGrain: (Grain) -> Unit,
    setCompare: (Boolean, DateSpan?) -> Unit
) {
    var range by rememberSaveable { mutableStateOf(false) }
    var custom by rememberSaveable { mutableStateOf(false) }
    var grouping by remember { mutableStateOf(false) }
    var currency by rememberSaveable { mutableStateOf(false) }
    if (currency) CurrencySheet(unit, { currency = false }, setUnit)
    var comparing by remember { mutableStateOf(false) }
    val arrows = span.preset != PeriodPreset.ALL
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton({ move(-1) }, enabled = arrows && span.shift(-1).start.year >= 1900) {
            Icon(Icons.Rounded.ChevronLeft, stringResource(R.string.ar_earlier))
        }
        Column(Modifier.weight(1f).clip(MaterialTheme.shapes.large).clickable { range = true }
            .padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(if (offset == 0) span.preset.label else R.string.ar_period),
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Icon(Icons.Rounded.KeyboardArrowDown, null, Modifier.size(20.dp))
            }
            Text(span.caption(), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        TextButton({ currency = true }, contentPadding = PaddingValues(horizontal = 5.dp)) {
            Text(unit.name, style = MaterialTheme.typography.labelLarge)
            Icon(Icons.Rounded.ArrowDropDown, stringResource(R.string.fx_chart_currency), Modifier.size(17.dp))
        }
        IconButton({ move(1) }, enabled = arrows && span.shift(1).end.year <= 9999) {
            Icon(Icons.Rounded.ChevronRight, stringResource(R.string.ar_later))
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.weight(1f)) {
            AssistChip({ comparing = true }, modifier = Modifier.fillMaxWidth(),
                label = { Text(if (comparison == null) stringResource(R.string.ar_compare)
                    else stringResource(R.string.ar_against, comparison.caption()),
                    maxLines = 2, overflow = TextOverflow.Ellipsis) },
                trailingIcon = { Icon(Icons.Rounded.ExpandMore, null, Modifier.size(16.dp)) })
            DropdownMenu(comparing, { comparing = false }) {
                DropdownMenuItem({ Text(stringResource(R.string.ar_preceding)) },
                    { comparing = false; setCompare(true, null) })
                DropdownMenuItem({ Text(stringResource(R.string.ar_custom)) },
                    { comparing = false; custom = true })
                DropdownMenuItem({ Text(stringResource(R.string.ar_off)) },
                    { comparing = false; setCompare(false, null) })
            }
        }
        Box {
            AssistChip({ grouping = true }, label = { Text(stringResource(grain.label)) },
                trailingIcon = { Icon(Icons.Rounded.ExpandMore, stringResource(R.string.ar_grain), Modifier.size(16.dp)) })
            DropdownMenu(grouping, { grouping = false }) {
                span.grains().forEach { value ->
                    DropdownMenuItem({ Text(stringResource(value.label)) },
                        { grouping = false; setGrain(value) })
                }
            }
        }
    }
    if (range) DateRangeDialog(profile, span, { range = false; pick(it) }, { range = false })
    if (custom) DateRangeDialog(profile, comparison, { custom = false; setCompare(true, it) }, { custom = false })
}
