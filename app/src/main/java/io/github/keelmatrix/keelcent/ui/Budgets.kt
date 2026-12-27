package io.github.keelmatrix.keelcent.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.keelmatrix.keelcent.R
import io.github.keelmatrix.keelcent.cloud.Right
import io.github.keelmatrix.keelcent.data.*
import java.math.BigInteger
import java.text.NumberFormat
import java.time.LocalDate
import java.time.YearMonth

/** A category contributes to exactly one budget currency, even when several quotes exist. */
internal data class BudgetSection(
    val unit: MoneyUnit,
    val categories: List<Category>,
    val spent: Map<Category, Long>,
    val missing: Map<Category, Int>,
    val limit: Long,
    val withoutLimit: Long
) {
    val total = spent.values.checkedSum()
    val pending = missing.values.sum()
}

internal fun Profile.budgetSections(month: YearMonth): List<BudgetSection> {
    val parents = categories.filter { it.kind == Kind.EXPENSE && it.parentId == null }
    return parents.groupBy { budgetUnit(it) }.mapNotNull { (currency, group) ->
        val summary = monthSummary(month, currency)
        val rows = group.filter { !it.archived || it in summary.categories || it in summary.missingCategories }
        if (rows.isEmpty()) return@mapNotNull null
        val spent = rows.associateWith { summary.categories[it] ?: 0L }
        BudgetSection(
            currency, rows, spent, rows.associateWith { summary.missingCategories[it] ?: 0 },
            rows.mapNotNull { budgets[it] }.checkedSum(),
            spent.filterKeys { it !in budgets }.values.checkedSum()
        )
    }.sortedWith(compareByDescending<BudgetSection> { it.unit == unit }.thenBy { it.unit.name })
}

private val BudgetPeriod.title get() = when (this) {
    BudgetPeriod.WEEKLY -> R.string.bp_week
    BudgetPeriod.MONTHLY -> R.string.bp_month
    BudgetPeriod.YEARLY -> R.string.bp_year
    BudgetPeriod.CUSTOM -> R.string.bp_range
}

@Composable
private fun Profile.budgetLabel(category: Category?): String =
    category?.transactionLabel(this) ?: stringResource(R.string.bp_profile)

@Composable
private fun periodLabel(start: LocalDate, end: LocalDate): String =
    displayDate(start) + " – " + displayDate(end)

@Composable
private fun largeMoney(amount: BigInteger, unit: MoneyUnit): String {
    if (amount.bitLength() < 64) return money(amount.toLong(), unit)
    val fmt = NumberFormat.getNumberInstance(appLocale()).apply {
        minimumFractionDigits = unit.scale
        maximumFractionDigits = unit.scale
    }
    return fmt.format(amount.toBigDecimal(unit.scale)) + " " + unit.name
}

/** Compact and full views share the same effective period, limits and exact drill-down. */
@Composable
internal fun BudgetLine(
    profile: Profile, row: BudgetResult, onDrill: (HistoryFilter) -> Unit,
    detailed: Boolean = false, onEdit: (() -> Unit)? = null
) {
    val unit = row.plan.unit
    val remaining = row.remaining
    val over = remaining != null && remaining.signum() < 0
    val colors = MaterialTheme.colorScheme
    val percent = row.percentage?.let {
        NumberFormat.getPercentInstance(appLocale()).apply { maximumFractionDigits = 1 }
            .format(it.movePointLeft(2))
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).clickable(onClickLabel = stringResource(R.string.budget_history)) {
                onDrill(row.breakdown())
            }.heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
                if (row.category == null) {
                    Box(Modifier.size(36.dp).background(colors.primaryContainer, CircleShape), contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.DonutLarge, null, tint = colors.onPrimaryContainer)
                    }
                } else CategoryBadge(row.category, 36.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(profile.budgetLabel(row.category), fontWeight = FontWeight.SemiBold)
                    Text(stringResource(row.plan.period.title) + " · " + unit.name, style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant)
                }
                if (percent != null) Text(percent, fontWeight = FontWeight.SemiBold,
                    color = if (over) colors.error else colors.secondary)
            }
            if (onEdit != null) IconButton(onClick = onEdit) {
                Icon(Icons.Rounded.Edit, stringResource(R.string.budget_edit, profile.budgetLabel(row.category)))
            }
        }
        Text(periodLabel(row.from, row.through), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        if (remaining != null) {
            val progress by animateFloatAsState((row.percentage!!.toFloat() / 100f).coerceIn(0f, 1f), label = "budget")
            Box(Modifier.fillMaxWidth().padding(vertical = 8.dp).height(5.dp).clip(CircleShape).background(colors.surfaceVariant)) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(progress).background(if (over) colors.error else colors.secondary))
            }
            Text(stringResource(if (over) R.string.budget_over else R.string.bp_remaining) + " · " +
                largeMoney(remaining.abs(), unit), color = if (over) colors.error else colors.onSurface,
                style = MaterialTheme.typography.titleMedium)
        } else {
            Text(stringResource(R.string.bp_incomplete), color = colors.error, style = MaterialTheme.typography.bodyMedium)
        }
        val available = row.available
        Text(if (available != null) stringResource(R.string.spent_of, money(row.spent, unit), largeMoney(available, unit))
            else stringResource(R.string.budget_spent) + " · " + money(row.spent, unit),
            style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        if (row.estimates > 0) ManagementHint(stringResource(R.string.bp_estimated))
        if (detailed) {
            Text(stringResource(if (row.plan.repeating) R.string.bp_repeat else R.string.bp_once) +
                " · " + money(row.plan.amount, unit), style = MaterialTheme.typography.bodyMedium)
            if (row.plan.rollover && row.carry != null) {
                ManagementHint(stringResource(R.string.bp_carry, largeMoney(row.carry, unit)))
            }
            if (row.dailyAverage != null) ManagementHint(stringResource(R.string.bp_average, money(row.dailyAverage, unit)))
            if (row.allowance != null) ManagementHint(stringResource(R.string.bp_allowance, largeMoney(row.allowance, unit)))
            TextButton(onClick = { onDrill(row.breakdown()) }) {
                Text(stringResource(R.string.budget_history))
                Icon(Icons.Rounded.ChevronRight, null)
            }
        }
        MissingConversions(row.missing, unit) { onDrill(row.breakdown(unresolved = true)) }
        if (row.priorMissing > 0) TextButton(onClick = {
            onDrill(row.breakdown(unresolved = true, previous = true))
        }) { Text(stringResource(R.string.bp_missing_carry, row.priorMissing)) }
    }
}

@Composable
fun Budgets(
    profile: Profile,
    today: LocalDate,
    onEdit: (Category, Long, MoneyUnit) -> Unit,
    onDrill: (HistoryFilter) -> Unit,
    onBack: () -> Unit,
    onPlan: ((BudgetPlan) -> Unit)? = null
) {
    val canEdit = Right.BUDGETS in profile.rights
    var date by rememberSaveable(profile.id) { mutableStateOf(today) }
    var history by rememberSaveable(profile.id) { mutableStateOf(false) }
    var picking by rememberSaveable { mutableStateOf(false) }
    var editing by rememberSaveable(profile.id, canEdit) { mutableStateOf<String?>(null) }
    val rows = remember(profile, date, today) { profile.budgetResults(date, today) }
    val versions = remember(profile) { profile.budgetHistory() }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.budget_back))
            }
            Text(stringResource(R.string.budget_title), Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium)
            if (canEdit) IconButton(onClick = { editing = "" }) {
                Icon(Icons.Rounded.Add, stringResource(R.string.bp_new), tint = MaterialTheme.colorScheme.secondary)
            }
        }
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(start = 20.dp, end = 20.dp, bottom = 28.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(!history, { history = false }, { Text(stringResource(R.string.bp_periods)) })
                FilterChip(history, { history = true }, { Text(stringResource(R.string.bp_versions)) })
            }
            if (history) {
                if (versions.isEmpty()) ManagementHint(stringResource(R.string.bp_empty))
                for (version in versions) {
                    val scope = profile.categories.find { it.id == version.categoryId }
                    val start = if (version.revision == 0L) stringResource(R.string.bp_original)
                        else displayDate(version.start)
                    Row(Modifier.fillMaxWidth().clickable {
                        date = if (version.revision == 0L) {
                            profile.plans.filter { it.seriesId == version.seriesId }.minOfOrNull { it.start }?.minusDays(1) ?: today
                        } else version.start
                        history = false
                    }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(profile.budgetLabel(scope), fontWeight = FontWeight.Medium)
                            ManagementHint(start + " · " + stringResource(version.period.title))
                        }
                        Text(if (version.amount == 0L) stringResource(R.string.bp_stopped)
                            else money(version.amount, version.unit), Modifier.widthIn(max = 148.dp), textAlign = TextAlign.End)
                    }
                    HorizontalDivider()
                }
            } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(enabled = date > LocalDate.of(1900, 1, 31), onClick = { date = date.minusMonths(1) }) {
                        Icon(Icons.Rounded.ChevronLeft, stringResource(R.string.bp_prev_month))
                    }
                    TextButton(onClick = { picking = true }, modifier = Modifier.weight(1f)) {
                        Text(displayDate(date))
                        Icon(Icons.Rounded.KeyboardArrowDown, null)
                    }
                    IconButton(enabled = date < LocalDate.of(9999, 12, 1), onClick = { date = date.plusMonths(1) }) {
                        Icon(Icons.Rounded.ChevronRight, stringResource(R.string.bp_next_month))
                    }
                }
                if (date != today) TextButton(onClick = { date = today }) { Text(stringResource(R.string.history_today)) }
                ManagementHint(stringResource(if (rows.isEmpty()) R.string.bp_empty else R.string.bp_independent))
                if (canEdit) ManagementAction(R.string.bp_new, Icons.Rounded.Add) { editing = "" }
                for (row in rows) {
                    val latest = profile.plans.none { it.seriesId == row.plan.seriesId && it.revision > row.plan.revision }
                    val editable = canEdit && latest && row.through >= today
                    Surface(shape = RoundedCornerShape(18.dp), modifier = Modifier.padding(top = 10.dp)) {
                        Column(Modifier.padding(horizontal = 14.dp)) {
                            BudgetLine(profile, row, onDrill, true, if (editable) ({ editing = row.plan.seriesId }) else null)
                            if (row.plan.repeating) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                val earliest = versions.filter { it.seriesId == row.plan.seriesId }.minOf { it.start }
                                TextButton(enabled = row.from > earliest, onClick = { date = row.from.minusDays(1) }) {
                                    Text(stringResource(R.string.bp_previous))
                                }
                                TextButton(enabled = row.through < LocalDate.of(9999, 12, 31),
                                    onClick = { date = row.through.plusDays(1) }) {
                                    Text(stringResource(R.string.bp_next))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (picking) PlanDatePicker(date, { picking = false }) { date = it }
    if (canEdit) editing?.let { id ->
        val row = rows.find { it.plan.seriesId == id }
        val close = { editing = null }
        if (id.isNotEmpty() && staleEditor(row?.plan, close)) return@let
        PlanEditor(profile, row, date, close) { next ->
            if (onPlan != null) onPlan(next) else {
                val category = profile.categories.find { it.id == next.categoryId }
                if (category != null) onEdit(category, next.amount, next.unit)
            }
            date = next.start
            history = false
            close()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlanDatePicker(initial: LocalDate, dismiss: () -> Unit, choose: (LocalDate) -> Unit) {
    val state = rememberDatePickerState(
        initialSelectedDateMillis = initial.toEpochDay() * 86_400_000L, yearRange = 1900..9999
    )
    DatePickerDialog(onDismissRequest = dismiss, confirmButton = {
        TextButton(enabled = state.selectedDateMillis != null, onClick = {
            state.selectedDateMillis?.let { choose(LocalDate.ofEpochDay(it / 86_400_000L)) }
            dismiss()
        }) { Text(stringResource(R.string.budget_save)) }
    }, dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.cancel)) } }) {
        DatePicker(state, showModeToggle = true)
    }
}

internal fun defaultBudgetEnd(date: LocalDate): LocalDate =
    minOf(date.plusDays(6), LocalDate.of(9999, 12, 31))

@Composable
private fun PlanEditor(
    profile: Profile, row: BudgetResult?, date: LocalDate, dismiss: () -> Unit, save: (BudgetPlan) -> Unit
) {
    val original = row?.plan
    val enabled = original == null
    var unit by rememberSaveable { mutableStateOf(original?.unit ?: profile.unit) }
    val locale = appLocale()
    var raw by rememberSaveable {
        val value = original?.let { unit.decimal(it.amount) }.orEmpty()
        mutableStateOf(if (locale.language == "ru") value.replace('.', ',') else value)
    }
    var categoryId by rememberSaveable { mutableStateOf(original?.categoryId.orEmpty()) }
    var period by rememberSaveable { mutableStateOf(original?.period ?: BudgetPeriod.MONTHLY) }
    var anchor by rememberSaveable { mutableStateOf(row?.from ?: date) }
    var end by rememberSaveable { mutableStateOf(row?.through ?: defaultBudgetEnd(date)) }
    var repeating by rememberSaveable { mutableStateOf(original?.repeating ?: true) }
    var rollover by rememberSaveable { mutableStateOf(original?.rollover ?: false) }
    var picker by rememberSaveable { mutableIntStateOf(0) }
    var stop by rememberSaveable { mutableStateOf(false) }
    val scopes = linkedMapOf("" to stringResource(R.string.bp_profile))
    profile.activeCategories.filter { it.kind == Kind.EXPENSE }.forEach { scopes[it.id] = it.transactionLabel(profile) }
    if (categoryId !in scopes) {
        staleEditor(null, dismiss)
        return
    }
    val first = period.firstDay(anchor)
    val last = if (period == BudgetPeriod.CUSTOM) end else period.lastDay(first)
    val amount = unit.parse(raw)
    val validRange = first <= last && last.year <= 9999
    val existing = remember(profile, first, enabled) {
        if (enabled) profile.budgetResults(first) else emptyList()
    }
    val duplicate = existing.any {
        it.plan.categoryId.orEmpty() == categoryId && it.plan.period == period &&
            it.from == first && it.through == last && it.plan.unit == unit
    }
    AlertDialog(
        onDismissRequest = dismiss, title = { Text(stringResource(if (enabled) R.string.bp_new else R.string.bp_edit)) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ManagementPicker(R.string.history_category, scopes, categoryId, enabled) { categoryId = it }
                ManagementPicker(R.string.history_period, BudgetPeriod.entries.associateWith { stringResource(it.title) },
                    period, enabled) { period = it }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(enabled = enabled, onClick = { picker = 1 }, modifier = Modifier.weight(1f)) {
                        Text(displayDate(first))
                    }
                    TextButton(enabled = enabled && period == BudgetPeriod.CUSTOM, onClick = { picker = 2 },
                        modifier = Modifier.weight(1f)) { Text(displayDate(last)) }
                }
                if (!validRange) Text(stringResource(R.string.bp_invalid_range), color = MaterialTheme.colorScheme.error)
                CurrencyPicker(R.string.fx_budget_unit, unit) {
                    if (it != unit) { unit = it; raw = "" }
                }
                OutlinedTextField(
                    value = raw, onValueChange = { raw = it }, modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.bp_limit)) }, suffix = { Text(unit.name) },
                    singleLine = true, isError = raw.isNotBlank() && (amount == null || amount <= 0),
                    keyboardOptions = KeyboardOptions(keyboardType = if (unit.scale == 0) KeyboardType.Number else KeyboardType.Decimal),
                    supportingText = {
                        Text(if (unit.scale == 0) stringResource(R.string.budget_whole)
                            else stringResource(R.string.budget_format, unit.scale))
                    }
                )
                PlanSwitch(R.string.bp_repeat, repeating) { repeating = it; if (!it) rollover = false }
                if (repeating) {
                    PlanSwitch(R.string.bp_rollover, rollover) { rollover = it }
                    if (rollover) ManagementHint(stringResource(R.string.bp_rollover_hint))
                }
                if (duplicate) Text(stringResource(R.string.bp_duplicate), color = MaterialTheme.colorScheme.error)
                if (original != null) {
                    ManagementHint(stringResource(R.string.bp_effective, displayDate(first)))
                    ManagementAction(R.string.bp_stop, Icons.Rounded.StopCircle, true, true) { stop = true }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = !duplicate && validRange && amount != null && amount > 0, onClick = {
                val limit = amount ?: return@TextButton
                val id = newId()
                save(original?.replace(first, limit, unit, repeating, rollover)
                    ?: BudgetPlan(id, id, categoryId.ifEmpty { null }, limit, unit, period, first, last, repeating, rollover))
            }) { Text(stringResource(R.string.budget_save)) }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.budget_cancel)) } }
    )
    if (stop && original != null) ManagementConfirm(stringResource(R.string.bp_stop),
        stringResource(R.string.bp_stop_body, displayDate(first)), R.string.bp_stop, { stop = false }) {
        save(original.replace(first, 0L, original.unit, false, false))
    }
    if (picker > 0) PlanDatePicker(if (picker == 1) first else end, { picker = 0 }) {
        if (picker == 1) {
            anchor = it
            if (end < it) end = it
        } else end = it
    }
}

@Composable
private fun PlanSwitch(label: Int, checked: Boolean, onChange: (Boolean) -> Unit) {
    val stringLabel = stringResource(label)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(stringLabel, Modifier.weight(1f))
        Switch(checked, onCheckedChange = onChange, modifier = Modifier.semantics { contentDescription = stringLabel })
    }
}
