package io.github.keelmatrix.keelcent.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.keelmatrix.keelcent.R
import io.github.keelmatrix.keelcent.data.*
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.text.NumberFormat

private enum class Section(val label: Int) {
    OVERVIEW(R.string.dash_overview), SPENDING(R.string.dash_split), TRENDS(R.string.dash_trends),
    ACCOUNTS(R.string.fx_balances), BUDGETS(R.string.budgets)
}

@Composable
internal fun Dashboard(
    profile: Profile, report: Analytics, previous: Analytics?,
    onDrill: (HistoryFilter) -> Unit, onBudgets: () -> Unit,
    masked: Boolean = LocalPrivacyMask.current, onUnmask: () -> Unit = {}, refreshing: Boolean = false,
    separate: Boolean = false,
    header: @Composable () -> Unit
) {
    var section by rememberSaveable(profile.id, profile.viewerKey) { mutableStateOf(Section.OVERVIEW) }
    val state = rememberLazyListState()
    val scope = rememberCoroutineScope()
    LazyColumn(
        state = state, modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 8.dp, bottom = 26.dp)
    ) {
        item(key = "controls") { Column { header() } }
        if (masked) {
            item {
                Column(Modifier.fillMaxWidth().padding(vertical = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Rounded.VisibilityOff, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(stringResource(R.string.dash_hidden), Modifier.padding(vertical = 12.dp))
                    FilledTonalButton(onClick = onUnmask) { Text(stringResource(R.string.dash_reveal)) }
                }
            }
            return@LazyColumn
        }
        stickyHeader(key = "sections") {
            val scroll = androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.2f
            Row(
                Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background)
                    .then(if (scroll) Modifier.horizontalScroll(rememberScrollState()) else Modifier)
                    .selectableGroup().padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Section.entries.forEach { option ->
                    val active = section == option
                    val colors = MaterialTheme.colorScheme
                    Box(
                        Modifier.then(if (scroll) Modifier else Modifier.weight(when (option) {
                            Section.SPENDING -> 1.2f
                            Section.TRENDS -> .91f
                            else -> 1f
                        })).clip(CircleShape).background(if (active) colors.primaryContainer else Color.Transparent)
                            .selectable(active, role = Role.Tab) {
                                section = option
                                if (state.firstVisibleItemIndex >= 1) scope.launch { state.scrollToItem(1) }
                            }.heightIn(min = 48.dp).padding(horizontal = if (scroll) 10.dp else 3.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Fitted(stringResource(option.label), MaterialTheme.typography.labelLarge.copy(
                            color = if (active) colors.onPrimaryContainer else colors.onSurfaceVariant,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium), min = 10)
                    }
                }
            }
        }
        if (refreshing) {
            item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            return@LazyColumn
        }
        item(key = section.name) {
            Column(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                when (section) {
                    Section.OVERVIEW -> if (separate && report.originalFlows.isNotEmpty()) {
                        CurrencyFlows(report.originalFlows, onDrill)
                    } else Overview(report, previous, onDrill)
                    Section.SPENDING -> Spending(profile, report, previous, onDrill)
                    Section.TRENDS -> Trends(profile, report, onDrill)
                    Section.ACCOUNTS -> WalletChart(report, onDrill)
                    Section.BUDGETS -> BudgetPerformance(profile, report, previous, onDrill, onBudgets)
                }
            }
        }
    }
}

@Composable
internal fun ReportCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), content = content)
    }
}

@Composable
internal fun ReportTitle(title: String) {
    Text(title, Modifier.semantics { heading() }.padding(vertical = 8.dp),
        style = MaterialTheme.typography.titleMedium)
}

@Composable
internal fun ReportCaption(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
}

@Composable
internal fun DrillArrow() {
    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, Modifier.size(18.dp),
        tint = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun MissingConversions(count: Int, unit: MoneyUnit, modifier: Modifier = Modifier, open: () -> Unit) {
    if (count == 0) return
    Row(modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClick = open),
        verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.fx_missing_amounts, unit.name, count), Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        DrillArrow()
    }
}

@Composable
internal fun Measure.reportAmount(unit: MoneyUnit, includeOpening: Boolean = false): String {
    if (!includeOpening && missing > 0 && missing == count) return "—"
    val amount = (if (estimated) "≈ " else "") + money(known, unit)
    return if (missing > 0) stringResource(R.string.dash_partial, amount) else amount
}

@Composable
internal fun Measure.Disclosures(unit: MoneyUnit, onDrill: (HistoryFilter) -> Unit) {
    if (estimated) ReportCaption(stringResource(R.string.fx_includes_estimates), Modifier.padding(top = 6.dp))
    MissingConversions(missing, unit) { onDrill(filter.copy(missingIn = unit)) }
}

@Composable
internal fun reportPercent(value: BigDecimal): String {
    val locale = appLocale()
    val format = remember(locale) { NumberFormat.getPercentInstance(locale).apply { maximumFractionDigits = 1 } }
    return if (value.signum() != 0 && value.abs() < BigDecimal("0.1"))
        (if (value.signum() < 0) "−" else "") + "<" + format.format(BigDecimal("0.001"))
    else format.format(value.movePointLeft(2))
}

@Composable
internal fun Measure.changeLabel(previous: Measure, unit: MoneyUnit): String {
    val change = changeFrom(previous) ?: return stringResource(R.string.dash_incomplete)
    val delta = change.delta
    val number = if (delta.bitLength() < 64) money(delta.toLong(), unit)
    else NumberFormat.getNumberInstance(appLocale()).apply {
        minimumFractionDigits = unit.scale
        maximumFractionDigits = unit.scale
    }.format(delta.toBigDecimal(unit.scale)) + " " + unit.name
    val sign = if (delta.signum() > 0) "+" else ""
    val estimate = if (estimated || previous.estimated) "≈ " else ""
    val percent = change.percent?.let { reportPercent(it) } ?: "—"
    return "$estimate$sign$number · $percent"
}

@Composable
private fun Overview(report: Analytics, previous: Analytics?, onDrill: (HistoryFilter) -> Unit) {
    val flow = report.flow
    val net = flow.net
    val unit = report.unit
    val colors = MaterialTheme.colorScheme
    if (net.missing > 0) {
        ReportTitle(stringResource(R.string.fx_unpriced))
        CurrencyFlows(report.unpricedFlows, onDrill)
    }
    if (net.count == 0) ManagementHint(stringResource(R.string.dash_empty), Modifier.padding(bottom = 12.dp))
    ReportCard {
        Column(Modifier.fillMaxWidth().clickable(enabled = net.count > 0, role = Role.Button) { onDrill(net.filter) }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.dash_net), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge,
                    color = colors.onSurfaceVariant)
                if (net.count > 0) DrillArrow()
            }
            Fitted(net.reportAmount(unit), MaterialTheme.typography.headlineMedium.copy(color = colors.onSurface),
                Modifier.fillMaxWidth().padding(vertical = 4.dp))
        }
        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp)
            .clickable(enabled = net.count > 0) { onDrill(net.filter) }, verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.dash_savings), Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            val savings = flow.savings?.let { (if (net.estimated) "≈ " else "") + reportPercent(it) } ?: "—"
            Text(savings, style = MaterialTheme.typography.titleMedium, color = colors.secondary)
        }
        if (previous != null) {
            val old = previous.flow.net
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(enabled = old.count > 0) { onDrill(old.filter) },
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    ReportCaption(stringResource(R.string.dash_baseline_net, old.reportAmount(unit)))
                    Text(net.changeLabel(old, unit), style = MaterialTheme.typography.labelLarge)
                }
                if (old.count > 0) DrillArrow()
            }
        }
        net.Disclosures(unit, onDrill)
        HorizontalDivider(Modifier.padding(vertical = 5.dp))
        ReportTitle(stringResource(R.string.report_comparison))
        val peak = maxOf(1L, flow.income.known, flow.expenses.known, previous?.flow?.income?.known ?: 0L,
            previous?.flow?.expenses?.known ?: 0L)
        for (kind in listOf(Kind.INCOME, Kind.EXPENSE)) {
            val current = if (kind == Kind.INCOME) flow.income else flow.expenses
            val old = if (kind == Kind.INCOME) previous?.flow?.income else previous?.flow?.expenses
            FlowBar(kind.label(), current, unit, peak, kind.color(), onDrill)
            if (old != null) {
                FlowBar(stringResource(R.string.dash_baseline), old, unit, peak, kind.color(), onDrill, compare = true)
                ReportCaption(current.changeLabel(old, unit), Modifier.fillMaxWidth().padding(bottom = 4.dp))
            }
        }
        previous?.flow?.net?.let { old ->
            if (old.missing > 0 || old.estimated) {
                ReportCaption(stringResource(R.string.dash_baseline))
                old.Disclosures(unit, onDrill)
            }
        }
    }
}

@Composable
private fun FlowBar(
    title: String, value: Measure, unit: MoneyUnit, peak: Long, color: Color,
    onDrill: (HistoryFilter) -> Unit, compare: Boolean = false
) {
    Column(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(enabled = value.count > 0, role = Role.Button) {
        onDrill(value.filter)
    }.padding(vertical = 5.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, Modifier.weight(.9f), style = MaterialTheme.typography.bodyMedium,
                color = if (compare) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
            Fitted(value.reportAmount(unit), MaterialTheme.typography.titleSmall.copy(textAlign = TextAlign.End,
                color = if (compare) MaterialTheme.colorScheme.onSurfaceVariant else color), Modifier.weight(1.25f))
            if (value.count > 0) DrillArrow() else Spacer(Modifier.width(18.dp))
        }
        MagnitudeBar(value.known.toFloat() / peak, if (compare) color.copy(alpha = .45f) else color)
    }
}

@Composable
internal fun MagnitudeBar(fraction: Float, color: Color) {
    Box(Modifier.padding(top = 6.dp).height(7.dp).fillMaxWidth().clip(CircleShape)
        .background(MaterialTheme.colorScheme.surfaceVariant)) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(fraction.coerceIn(0f, 1f)).background(color, CircleShape))
    }
}
