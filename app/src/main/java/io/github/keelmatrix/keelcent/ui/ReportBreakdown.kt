package io.github.keelmatrix.keelcent.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.keelmatrix.keelcent.R
import io.github.keelmatrix.keelcent.data.*
import kotlin.math.atan2

private val Breakdown.text get() = when (this) {
    Breakdown.CATEGORY -> R.string.report_categories
    Breakdown.SUBCATEGORY -> R.string.dash_detail
    Breakdown.PAYER -> R.string.dash_by_payer
    Breakdown.CREATOR -> R.string.dash_by_creator
    Breakdown.ACCOUNT -> R.string.dash_by_account
    Breakdown.CURRENCY -> R.string.dash_by_currency
    Breakdown.RECURRENCE -> R.string.dash_by_source
}

@Composable
private fun Profile.rankLabel(group: Breakdown, rank: Rank): String = when (group) {
    Breakdown.CATEGORY, Breakdown.SUBCATEGORY -> {
        val category = categories.first { it.id == rank.key }
        archiveLabel(category.transactionLabel(this), category.archived || root(category).archived)
    }
    Breakdown.PAYER -> members.first { it.id == rank.key }.let { archiveLabel(it.name.localized(), it.archived) }
    Breakdown.CREATOR -> creatorLabel(rank.key)
    Breakdown.ACCOUNT -> accounts.first { it.id == rank.key }.let { archiveLabel(it.name.localized(), it.archived) }
    Breakdown.CURRENCY -> if (rank.unit == MoneyUnit.valueOf(rank.unit.name)) rank.unit.name
        else stringResource(R.string.dash_scale_digits, rank.unit.name, rank.unit.scale)
    Breakdown.RECURRENCE -> stringResource(if (rank.key == "true") R.string.dash_recurring else R.string.dash_manual)
}

@Composable
private fun Profile.rankColor(group: Breakdown, rank: Rank, index: Int): Color = when (group) {
    Breakdown.CATEGORY, Breakdown.SUBCATEGORY -> categories.first { it.id == rank.key }.color()
    Breakdown.PAYER -> members.first { it.id == rank.key }.color()
    else -> Symbol.entries[index % 8].color()
}

@Composable
internal fun Spending(profile: Profile, report: Analytics, previous: Analytics?, onDrill: (HistoryFilter) -> Unit) {
    var group by rememberSaveable { mutableStateOf(Breakdown.CATEGORY) }
    var showIncome by rememberSaveable { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    val original = group == Breakdown.CURRENCY
    val income = showIncome && original
    val total = if (income) report.flow.income else report.flow.expenses
    val ranks = if (income) report.incomeByCurrency else report.breakdown(group)
    val baseline = remember(previous, income, group) {
        val rows = if (income) previous?.incomeByCurrency else previous?.breakdown(group)
        rows.orEmpty().associateBy { it.key to it.unit }
    }
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
        itemVerticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(if (income) R.string.income else R.string.expenses),
            style = MaterialTheme.typography.titleMedium)
        Box {
            FilledTonalButton(onClick = { expanded = true }, contentPadding = PaddingValues(horizontal = 14.dp)) {
                Text(stringResource(group.text))
                Icon(Icons.Rounded.ExpandMore, null, Modifier.size(20.dp))
            }
            DropdownMenu(expanded, { expanded = false }) {
                Breakdown.entries.forEach { option ->
                    DropdownMenuItem(text = { Text(stringResource(option.text)) }, onClick = {
                        expanded = false
                        group = option
                    })
                }
            }
        }
    }
    if (original) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(!income, { showIncome = false }, { Text(stringResource(R.string.expenses)) })
            FilterChip(income, { showIncome = true }, { Text(stringResource(R.string.income)) })
        }
        ReportCaption(stringResource(R.string.dash_originals, report.unit.name))
    }
    if (ranks.isEmpty()) {
        ManagementHint(stringResource(if (income) R.string.dash_no_income else R.string.dash_no_expenses),
            Modifier.padding(vertical = 18.dp))
        return
    }
    total.Disclosures(report.unit, onDrill)
    var focus by rememberSaveable(report.span.start, report.span.end, group, income) { mutableStateOf<String?>(null) }
    val chosen = ranks.indexOfFirst { it.key == focus }
    val ring = !original && total.missing == 0 && total.known > 0
    if (ring) {
        SpendingRing(profile, group, ranks, total, report.unit, chosen,
            select = { index -> focus = if (chosen == index) null else ranks[index].key },
            onDrill = onDrill)
    } else if (!original) {
        ReportCaption(stringResource(R.string.dash_no_distribution), Modifier.padding(vertical = 8.dp))
    }
    val peak = ranks.first().amount.known.coerceAtLeast(1L)
    var limit by rememberSaveable(group, income) { mutableIntStateOf(12) }
    Spacer(Modifier.height(8.dp))
    ReportCard {
        for ((index, rank) in ranks.take(limit).withIndex()) {
            if (index != 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .6f))
            val color = profile.rankColor(group, rank, index)
            val amount = rank.amount
            val old = baseline[rank.key to rank.unit]?.amount
            val label = profile.rankLabel(group, rank)
            Column(Modifier.fillMaxWidth().clickable(role = Role.Button) { onDrill(amount.filter) }
                .padding(vertical = 10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    when (group) {
                        Breakdown.CATEGORY, Breakdown.SUBCATEGORY ->
                            CategoryBadge(profile.categories.first { it.id == rank.key }, 33.dp)
                        Breakdown.PAYER -> MemberAvatar(profile.members.first { it.id == rank.key }, 33.dp)
                        else -> Box(Modifier.size(10.dp).background(color, CircleShape))
                    }
                    Column(Modifier.weight(1f)) {
                        Text(label, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            fontWeight = if (index == chosen) FontWeight.Bold else FontWeight.Medium,
                            color = if (index == chosen) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurface,
                            style = MaterialTheme.typography.bodyMedium)
                        if (rank.percent != null) ReportCaption(reportPercent(rank.percent))
                        if (amount.missing > 0) ReportCaption(stringResource(R.string.fx_pending_count, amount.missing))
                    }
                    Fitted(amount.reportAmount(rank.unit), MaterialTheme.typography.titleSmall.copy(
                        textAlign = TextAlign.End, color = MaterialTheme.colorScheme.onSurface), Modifier.weight(.95f), min = 10)
                    DrillArrow()
                }
                if (ring) MagnitudeBar(amount.known.toFloat() / peak, color)
            }
            if (old != null) {
                Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable(role = Role.Button) { onDrill(old.filter) },
                    verticalAlignment = Alignment.CenterVertically) {
                    ReportCaption(stringResource(R.string.dash_was, old.reportAmount(rank.unit)), Modifier.weight(1f))
                    Text(amount.changeLabel(old, rank.unit), Modifier.weight(1.2f), textAlign = TextAlign.End,
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    DrillArrow()
                }
            }
        }
        if (limit < ranks.size) TextButton(onClick = { limit += 12 }) { Text(stringResource(R.string.dash_more)) }
    }
}

@Composable
private fun SpendingRing(
    profile: Profile, group: Breakdown, ranks: List<Rank>, total: Measure, unit: MoneyUnit,
    chosen: Int, select: (Int) -> Unit, onDrill: (HistoryFilter) -> Unit
) {
    val sweeps = remember(ranks) { ranks.map { (360.0 * it.amount.known / total.known).toFloat() } }
    val colors = ranks.mapIndexed { index, rank -> profile.rankColor(group, rank, index) }
    val current = ranks.getOrNull(chosen)
    val amount = current?.amount ?: total
    val title = current?.let { profile.rankLabel(group, it) } ?: stringResource(R.string.report_spending)
    val actions = ranks.take(12).mapIndexed { index, rank ->
        val action = if (chosen == index) stringResource(R.string.report_reset)
        else stringResource(R.string.report_focus, profile.rankLabel(group, rank))
        CustomAccessibilityAction(action) { select(index); true }
    }
    Box(Modifier.fillMaxWidth().padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.widthIn(max = 212.dp).aspectRatio(1f), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize().pointerInput(ranks, chosen) {
                detectTapGestures { tap ->
                    val delta = tap - Offset(size.width / 2f, size.height / 2f)
                    val radius = minOf(size.width, size.height) / 2f
                    if (delta.getDistance() !in radius * .66f..radius) return@detectTapGestures
                    var angle = (Math.toDegrees(atan2(delta.y, delta.x).toDouble()) + 450) % 360
                    for (i in ranks.indices) {
                        angle -= sweeps[i]
                        if (angle <= 0) {
                            select(i)
                            break
                        }
                    }
                }
            }) {
                val inset = 13.dp.toPx()
                val diameter = size.minDimension - 2 * inset
                var start = -90f
                sweeps.forEachIndexed { index, sweep ->
                    val gap = if (ranks.size == 1) 0f else minOf(sweep * .18f, 2f)
                    val active = chosen < 0 || chosen == index
                    drawArc(colors[index], start + gap / 2, sweep - gap, false, Offset(inset, inset), Size(diameter, diameter),
                        style = Stroke(if (active) 22.dp.toPx() else 14.dp.toPx()), alpha = if (active) 1f else .35f)
                    start += sweep
                }
            }
            Column(Modifier.fillMaxSize(.72f).clip(CircleShape).semantics { customActions = actions }
                .clickable(role = Role.Button) { onDrill(amount.filter) }.padding(horizontal = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Text(title, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Fitted(amount.reportAmount(unit), MaterialTheme.typography.titleLarge.copy(
                    textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurface),
                    Modifier.fillMaxWidth().padding(vertical = 3.dp), min = 10)
                current?.percent?.let { ReportCaption(reportPercent(it)) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.report_open), style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.secondary, maxLines = 1)
                    DrillArrow()
                }
            }
        }
    }
}
