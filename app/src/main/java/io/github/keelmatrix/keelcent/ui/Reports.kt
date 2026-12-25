package io.github.keelmatrix.keelcent.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.KeyboardArrowDown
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
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.keelmatrix.keelcent.R
import io.github.keelmatrix.keelcent.data.*
import java.text.NumberFormat
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.abs
import kotlin.math.atan2

private class MonthSummary(val month: YearMonth, profile: Profile) {
    private val entries = profile.entries.filter { YearMonth.from(it.date) == month }
    val income = entries.total(Kind.INCOME)
    val spent = entries.total(Kind.EXPENSE)
    private val expenses = entries.filter { it.kind == Kind.EXPENSE }
    val categories = expenses.groupBy { it.category }.mapValues { it.value.sumOf(Entry::amount) }
    val members = expenses.groupBy { it.memberId }.mapValues { it.value.sumOf(Entry::amount) }
}

private data class Share(
    val spent: Long,
    val previous: Long,
    val category: Category? = null,
    val member: Member? = null
) {
    val key = category?.name ?: requireNotNull(member).id.toString()

    @Composable
    fun label() = category?.label() ?: requireNotNull(member).name.localized()

    @Composable
    fun color() = category?.color() ?: requireNotNull(member).color()
}

@Composable
fun Reports(
    profile: Profile,
    today: LocalDate,
    onDrill: (month: YearMonth, kind: Kind, category: Category?, memberId: Int?) -> Unit
) {
    val latest = YearMonth.from(today)
    val periods = remember(profile.entries, latest) {
        (listOf(latest, latest.minusMonths(1)) + profile.entries.map { YearMonth.from(it.date) })
            .distinct().sortedDescending()
    }
    var month by rememberSaveable(profile.id, latest) { mutableStateOf(latest) }
    var byMember by rememberSaveable { mutableStateOf(false) }
    var focus by rememberSaveable(profile.id, month, byMember) { mutableStateOf<String?>(null) }
    val current = remember(profile, month) { MonthSummary(month, profile) }
    val previous = remember(profile, month) { MonthSummary(month.minusMonths(1), profile) }
    val shares = remember(current, previous, byMember) {
        val groups = if (byMember) {
            profile.members.map {
                Share(current.members[it.id] ?: 0L, previous.members[it.id] ?: 0L, member = it)
            }
        } else {
            current.categories.map { (category, amount) ->
                Share(amount, previous.categories[category] ?: 0L, category = category)
            }
        }
        groups.filter { it.spent > 0 }.sortedByDescending { it.spent }
    }
    val selected = shares.firstOrNull { it.key == focus }
    val locale = appLocale()
    val percent = remember(locale) {
        NumberFormat.getPercentInstance(locale).apply { maximumFractionDigits = 1 }
    }
    fun drill(share: Share?) {
        onDrill(month, Kind.EXPENSE, share?.category, share?.member?.id)
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 28.dp)
    ) {
        ReportHeader(month, periods) { month = it }
        Spacer(Modifier.height(12.dp))
        BreakdownSwitch(byMember) { byMember = it }
        if (shares.isEmpty()) {
            Text(
                stringResource(R.string.report_empty),
                Modifier.fillMaxWidth().padding(vertical = 40.dp),
                textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            Spacer(Modifier.height(18.dp))
            SpendingRing(
                shares, current.spent, profile.unit, selected,
                onFocus = { focus = if (it == selected) null else it.key },
                onOpen = { drill(selected) }
            )
            ChangeCaption(selected?.spent ?: current.spent, selected?.previous ?: previous.spent, percent)
            Surface(shape = RoundedCornerShape(20.dp)) {
                Column {
                    shares.forEach { share ->
                        ShareRow(
                            share, share == selected, money(share.spent, profile.unit),
                            percent.ratio(share.spent, current.spent)
                        ) { drill(share) }
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
        Text(
            stringResource(R.string.report_comparison), style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold
        )
        // Every bar uses the same scale, including the previous month's bars.
        val peak = maxOf(current.income, current.spent, previous.income, previous.spent, 1L)
        for (summary in listOf(current, previous)) {
            Text(
                monthName(summary.month), Modifier.padding(top = 16.dp, bottom = 4.dp),
                style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            ComparisonBar(Kind.INCOME, summary.income, peak, profile.unit) {
                onDrill(summary.month, Kind.INCOME, null, null)
            }
            ComparisonBar(Kind.EXPENSE, summary.spent, peak, profile.unit) {
                onDrill(summary.month, Kind.EXPENSE, null, null)
            }
        }
    }
}

@Composable
private fun ReportHeader(month: YearMonth, periods: List<YearMonth>, onChange: (YearMonth) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    FlowRow(
        Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
        itemVerticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            stringResource(R.string.report_title), style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold
        )
        Box {
            Surface(onClick = { expanded = true }, shape = CircleShape) {
                Row(
                    Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        monthName(month), Modifier.weight(1f, fill = false),
                        style = MaterialTheme.typography.labelLarge
                    )
                    Icon(Icons.Rounded.KeyboardArrowDown, null, Modifier.padding(start = 4.dp).size(18.dp))
                }
            }
            DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
                periods.forEach { period ->
                    DropdownMenuItem(
                        text = { Text(monthName(period)) },
                        trailingIcon = { if (month == period) Icon(Icons.Rounded.Check, null) },
                        onClick = { expanded = false; onChange(period) }
                    )
                }
            }
        }
    }
}

@Composable
private fun BreakdownSwitch(byMember: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectableGroup()
            .background(MaterialTheme.colorScheme.primary.copy(alpha = .09f), RoundedCornerShape(16.dp))
            .padding(3.dp)
    ) {
        for (members in listOf(false, true)) {
            val selected = byMember == members
            Box(
                Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(13.dp))
                    .background(if (selected) MaterialTheme.colorScheme.surface else Color.Transparent)
                    .selectable(selected, role = Role.Tab) { onChange(members) },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    stringResource(if (members) R.string.report_members else R.string.report_categories),
                    style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center,
                    color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                )
            }
        }
    }
}

@Composable
private fun SpendingRing(
    shares: List<Share>, total: Long, unit: MoneyUnit, selected: Share?,
    onFocus: (Share) -> Unit, onOpen: () -> Unit
) {
    val sweeps = shares.map { (360.0 * it.spent / total).toFloat() }
    val colors = shares.map { it.color() }
    val actions = shares.map { share ->
        val label = if (share == selected) stringResource(R.string.report_reset)
        else stringResource(R.string.report_focus, share.label())
        CustomAccessibilityAction(label) { onFocus(share); true }
    }
    val emphasis = shares.map { share ->
        animateFloatAsState(
            if (selected == null || share == selected) 1f else .35f,
            tween(180), label = "segment"
        )
    }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Box(Modifier.widthIn(max = 218.dp).aspectRatio(1f), contentAlignment = Alignment.Center) {
            Canvas(
                Modifier.fillMaxSize().pointerInput(shares, selected) {
                    detectTapGestures { tap ->
                        val delta = tap - Offset(size.width / 2f, size.height / 2f)
                        val radius = minOf(size.width, size.height) / 2f
                        if (delta.getDistance() !in radius * .66f..radius) return@detectTapGestures
                        // Start at 12 o'clock, clockwise, matching drawArc.
                        var angle = (Math.toDegrees(atan2(delta.y, delta.x).toDouble()) + 450) % 360
                        for (i in shares.indices) {
                            angle -= sweeps[i]
                            if (angle <= 0) {
                                onFocus(shares[i])
                                break
                            }
                        }
                    }
                }
            ) {
                val inset = 12.dp.toPx()
                val diameter = size.minDimension - 2 * inset
                var start = -90f
                sweeps.forEachIndexed { index, sweep ->
                    val gap = if (shares.size == 1) 0f else minOf(sweep * .18f, 2f)
                    val active = emphasis[index].value
                    drawArc(
                        color = colors[index], startAngle = start + gap / 2,
                        sweepAngle = sweep - gap, useCenter = false,
                        topLeft = Offset(inset, inset), size = Size(diameter, diameter),
                        style = Stroke((14 + active * 8).dp.toPx()), alpha = active
                    )
                    start += sweep
                }
            }
            Column(
                Modifier.size(150.dp).clip(CircleShape)
                    .semantics { customActions = actions }
                    .clickable(role = Role.Button, onClick = onOpen).padding(horizontal = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
            ) {
                Text(
                    selected?.label() ?: stringResource(R.string.report_spending),
                    style = MaterialTheme.typography.labelMedium, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Amount(money(selected?.spent ?: total, unit), Modifier.fillMaxWidth().padding(vertical = 4.dp), true)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.report_open), style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, Modifier.size(16.dp))
                }
            }
        }
    }
}

private fun NumberFormat.ratio(amount: Long, total: Long): String {
    val fraction = amount.toDouble() / total
    return if (fraction > 0 && fraction < .001) "<" + format(.001) else format(fraction)
}

@Composable
private fun ChangeCaption(spent: Long, previous: Long, percent: NumberFormat) {
    val message = when {
        previous == 0L -> stringResource(R.string.report_no_baseline)
        spent == previous -> stringResource(R.string.report_same)
        else -> stringResource(
            if (spent > previous) R.string.report_more else R.string.report_less,
            percent.ratio(abs(spent - previous), previous)
        )
    }
    Text(
        message, Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 18.dp),
        color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
        style = MaterialTheme.typography.bodySmall
    )
}

@Composable
private fun ShareRow(share: Share, selected: Boolean, amount: String, percent: String, onOpen: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .background(if (selected) share.color().copy(alpha = .1f) else Color.Transparent)
            .clickable(role = Role.Button, onClick = onOpen)
            .padding(start = 14.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (share.category != null) CategoryBadge(share.category, 36.dp)
        else MemberAvatar(requireNotNull(share.member), 36.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(share.label(), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            Text(percent, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Amount(amount, Modifier.weight(1f))
        DrillArrow()
    }
}

@Composable
private fun ComparisonBar(kind: Kind, amount: Long, peak: Long, unit: MoneyUnit, onOpen: () -> Unit) {
    val fraction by animateFloatAsState(amount.toFloat() / peak, tween(220), label = "monthly share")
    Column(
        Modifier.fillMaxWidth().clickable(enabled = amount > 0, role = Role.Button, onClick = onOpen)
            .padding(vertical = 10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(kind.label(), style = MaterialTheme.typography.bodyMedium)
            Amount(money(amount, unit), Modifier.weight(1f))
            if (amount > 0) DrillArrow() else Spacer(Modifier.width(20.dp))
        }
        Box(
            Modifier.padding(top = 6.dp).height(6.dp).fillMaxWidth().clip(CircleShape)
                .background(MaterialTheme.colorScheme.onSurface.copy(alpha = .07f))
        ) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(fraction).background(kind.color(), CircleShape))
        }
    }
}

@Composable
private fun DrillArrow() {
    Icon(
        Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, Modifier.width(20.dp).height(18.dp),
        tint = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
private fun Amount(value: String, modifier: Modifier, center: Boolean = false) {
    val style = if (center) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleMedium
    BasicText(
        value, modifier, maxLines = 1, overflow = TextOverflow.Ellipsis,
        autoSize = TextAutoSize.StepBased(minFontSize = 11.sp, maxFontSize = if (center) 26.sp else 15.sp),
        style = style.copy(
            color = MaterialTheme.colorScheme.onSurface, fontFeatureSettings = "tnum",
            textAlign = if (center) TextAlign.Center else TextAlign.End,
            fontWeight = if (center) FontWeight.Bold else FontWeight.SemiBold
        )
    )
}
