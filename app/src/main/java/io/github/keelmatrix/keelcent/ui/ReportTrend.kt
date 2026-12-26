package io.github.keelmatrix.keelcent.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.keelmatrix.keelcent.R
import io.github.keelmatrix.keelcent.data.*
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

@Composable
internal fun Trends(profile: Profile, report: Analytics, onDrill: (HistoryFilter) -> Unit) {
    val expenses = report.flow.expenses
    if (expenses.count == 0) {
        ManagementHint(stringResource(R.string.dash_no_expenses))
        return
    }
    ReportCard {
        ReportTitle(stringResource(R.string.dash_spending_trend))
        val points = remember(report) { report.timeline.map { Point(it.span, it.flow.expenses) } }
        InteractiveCurve(points, report.unit, report.grain, false, onDrill)
        expenses.Disclosures(report.unit, onDrill)
        HorizontalDivider(Modifier.padding(vertical = 12.dp))
        ReportTitle(stringResource(R.string.dash_average))
        for ((title, value) in listOf(R.string.dash_daily to report.daily, R.string.dash_weekly to report.weekly,
            R.string.dash_monthly to report.monthly)) {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) { onDrill(expenses.filter) },
                verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(title), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                val formatted = value?.let { (if (expenses.estimated) "≈ " else "") + money(it, report.unit) } ?: "—"
                Fitted(formatted, MaterialTheme.typography.titleSmall.copy(textAlign = TextAlign.End,
                    color = MaterialTheme.colorScheme.onSurface), Modifier.weight(1.35f))
                DrillArrow()
            }
        }
    }
    if (report.largest.isNotEmpty()) {
        Spacer(Modifier.height(12.dp))
        ReportTitle(stringResource(R.string.dash_largest))
        if (expenses.missing > 0) ReportCaption(stringResource(R.string.dash_priced_only))
        for (entry in report.largest) {
            TransactionRow(profile, entry, report.unit) { onDrill(report.filter.copy(entryId = entry.id)) }
        }
    }
}

@Composable
internal fun WalletChart(report: Analytics, onDrill: (HistoryFilter) -> Unit) {
    val accounts = report.balances.keys.toList()
    if (accounts.isEmpty()) {
        ManagementHint(stringResource(R.string.dash_no_account))
        return
    }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val account = accounts.firstOrNull { it.id == selected } ?: accounts.first()
    val points = remember(report, account) {
        report.balances.getValue(account).map { Point(it.span, it.balance) }
    }
    ReportCard {
        var picking by remember { mutableStateOf(false) }
        ReportCaption(stringResource(R.string.dash_wallet))
        Box {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(enabled = accounts.size > 1) { picking = true },
                verticalAlignment = Alignment.CenterVertically) {
                Text(archiveLabel(account.name.localized(), account.archived), Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(account.unit.name, color = MaterialTheme.colorScheme.secondary, style = MaterialTheme.typography.labelLarge)
                if (accounts.size > 1) Icon(Icons.Rounded.ExpandMore, stringResource(R.string.dash_wallet))
            }
            DropdownMenu(expanded = picking, onDismissRequest = { picking = false }) {
                accounts.forEach { wallet ->
                    DropdownMenuItem(text = {
                        Text(archiveLabel(wallet.name.localized(), wallet.archived) + " · " + wallet.unit.name)
                    }, onClick = { selected = wallet.id; picking = false })
                }
            }
        }
        ReportCaption(stringResource(R.string.dash_opening, money(account.opening, account.unit)))
        Spacer(Modifier.height(10.dp))
        key(account.id) { InteractiveCurve(points, account.unit, report.grain, true, onDrill) }
        points.lastOrNull()?.value?.Disclosures(account.unit, onDrill)
    }
    ManagementHint(stringResource(R.string.dash_balance_scope), Modifier.padding(top = 12.dp))
}

private data class Point(val span: DateSpan, val value: Measure)

@Composable
private fun shortDate(date: LocalDate, grain: Grain): String {
    val locale = appLocale()
    val pattern = when (grain) {
        Grain.DAY, Grain.WEEK -> if (locale.language == "ru") "d MMM" else "MMM d"
        Grain.MONTH -> "MMM yy"
        Grain.YEAR -> "yyyy"
    }
    return date.format(DateTimeFormatter.ofPattern(pattern, locale))
}

@Composable
private fun InteractiveCurve(
    points: List<Point>, unit: MoneyUnit, grain: Grain, balance: Boolean,
    onDrill: (HistoryFilter) -> Unit
) {
    if (points.isEmpty()) return
    var selected by rememberSaveable(points.first().span.start, points.last().span.end, grain) {
        mutableIntStateOf(points.lastIndex)
    }
    val index = selected.coerceIn(points.indices)
    val point = points[index]
    val value = point.value
    val caption = when {
        balance -> stringResource(R.string.dash_as_of, displayDate(point.span.end))
        point.span.start == point.span.end -> displayDate(point.span.start)
        else -> displayDate(point.span.start) + " – " + displayDate(point.span.end)
    }
    val amount = value.reportAmount(unit, includeOpening = balance)
    val colors = MaterialTheme.colorScheme
    val stroke = colors.secondary
    val grid = colors.outlineVariant
    val muted = colors.onSurfaceVariant
    val fill = colors.surface
    val missing = colors.error
    val description = stringResource(if (balance) R.string.dash_wallet else R.string.dash_spending_trend)
    val stepBack = stringResource(R.string.dash_earlier)
    val stepAhead = stringResource(R.string.dash_later)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(enabled = index > 0, onClick = { selected = index - 1 }) {
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, stepBack)
        }
        Column(Modifier.weight(1f).heightIn(min = 56.dp)
            .clickable(enabled = value.count > 0, role = Role.Button, onClickLabel = stringResource(R.string.report_open)) {
                onDrill(value.filter)
            }, horizontalAlignment = Alignment.CenterHorizontally) {
            Text(caption, style = MaterialTheme.typography.labelMedium, color = muted, textAlign = TextAlign.Center)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                Fitted(amount, MaterialTheme.typography.titleLarge.copy(textAlign = TextAlign.Center, color = stroke),
                    Modifier.weight(1f, fill = false))
                if (value.count > 0) DrillArrow()
            }
            if (value.missing > 0) ReportCaption(stringResource(R.string.fx_pending_count, value.missing))
        }
        IconButton(enabled = index < points.lastIndex, onClick = { selected = index + 1 }) {
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, stepAhead)
        }
    }
    val priced = remember(points) {
        points.map { p -> p.value.known.takeIf { p.value.missing == 0 } }
    }
    val high = priced.filterNotNull().maxOrNull()
    val low = priced.filterNotNull().minOrNull()
    if (high == null || low == null) return
    // Distances alone use floating point. Exact minor units remain in the point used for the drill.
    val top = if (balance) high else maxOf(0L, high)
    val bottom = if (balance) low else minOf(0L, low)
    val range = top.toBigInteger() - bottom.toBigInteger()
    val positions = remember(priced, top, bottom) {
        priced.map { n -> n?.let {
            if (range.signum() == 0) .5f else ((top.toBigInteger() - n.toBigInteger()).toDouble() / range.toDouble()).toFloat()
        } }
    }
    val extent = (if (top == bottom) money(top, unit) else money(bottom, unit) + " – " + money(top, unit))
    ReportCaption(stringResource(R.string.dash_scale, extent))
    Canvas(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 4.dp).height(142.dp)
        .semantics {
            contentDescription = description
            stateDescription = "$caption · $amount"
            if (points.size > 1) {
                progressBarRangeInfo = ProgressBarRangeInfo(index.toFloat(), 0f..points.lastIndex.toFloat(), points.size - 2)
                setProgress { target ->
                    selected = target.roundToInt().coerceIn(points.indices)
                    true
                }
            }
        }
        .pointerInput(points.first().span.start, points.last().span.end, grain) {
            detectTapGestures { tap ->
                val inset = 7.dp.toPx()
                val fraction = ((tap.x - inset) / (size.width - 2 * inset)).coerceIn(0f, 1f)
                selected = (fraction * points.lastIndex).roundToInt()
            }
        }
    ) {
        val inset = 7.dp.toPx()
        val height = size.height - 2 * inset
        fun x(i: Int) = if (points.size == 1) size.width / 2
            else inset + (size.width - 2 * inset) * i / points.lastIndex
        fun y(fraction: Float) = inset + height * fraction
        for (fraction in listOf(0f, .5f, 1f)) {
            drawLine(grid, Offset(inset, y(fraction)), Offset(size.width - inset, y(fraction)), 1.dp.toPx())
        }
        val zero = when {
            top > 0 && bottom < 0 -> (top.toDouble() / range.toDouble()).toFloat()
            top <= 0 && bottom < 0 -> 0f
            else -> 1f
        }
        if (zero > .001f && zero < .999f) drawLine(muted, Offset(inset, y(zero)),
            Offset(size.width - inset, y(zero)), 1.dp.toPx())
        // A gap represents a bucket with unpriced records. Never connect it to a zero posting.
        var cursor = 0
        while (cursor < positions.size) {
            val start = cursor
            if (positions[start] == null) {
                drawCircle(missing, 2.dp.toPx(), Offset(x(cursor), y(1f)))
                cursor++
                continue
            }
            val path = Path().apply { moveTo(x(start), y(positions[start]!!)) }
            cursor++
            while (cursor < positions.size && positions[cursor] != null) {
                path.lineTo(x(cursor), y(positions[cursor]!!))
                cursor++
            }
            val end = cursor - 1
            if (start == end) {
                drawCircle(stroke, 3.dp.toPx(), Offset(x(start), y(positions[start]!!)))
            } else {
                drawPath(path, stroke, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round))
                if (top != bottom) {
                    path.lineTo(x(end), y(zero))
                    path.lineTo(x(start), y(zero))
                    path.close()
                    drawPath(path, stroke.copy(alpha = .09f))
                }
            }
        }
        drawLine(stroke.copy(alpha = .55f), Offset(x(index), y(0f)), Offset(x(index), y(1f)), 1.dp.toPx())
        positions[index]?.let { fraction ->
            val center = Offset(x(index), y(fraction))
            drawCircle(stroke, 6.dp.toPx(), center)
            drawCircle(fill, 2.8.dp.toPx(), center)
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        ReportCaption(shortDate(points.first().span.start, grain))
        if (points.size > 2) ReportCaption(shortDate(points[points.size / 2].span.end, grain))
        if (points.size > 1) ReportCaption(shortDate(points.last().span.end, grain))
    }
    if (priced.any { it == null }) ReportCaption(stringResource(R.string.dash_gaps), Modifier.padding(top = 4.dp))
}
