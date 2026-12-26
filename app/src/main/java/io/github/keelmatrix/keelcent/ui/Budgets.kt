package io.github.keelmatrix.keelcent.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.keelmatrix.keelcent.R
import io.github.keelmatrix.keelcent.cloud.Right
import io.github.keelmatrix.keelcent.data.*
import java.math.BigDecimal
import java.text.NumberFormat
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.abs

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

@Composable
fun Budgets(
    profile: Profile,
    today: LocalDate,
    onEdit: (Category, Long, MoneyUnit) -> Unit,
    onDrill: (HistoryFilter) -> Unit,
    onBack: () -> Unit
) {
    val month = YearMonth.from(today)
    val sections = remember(profile, month) { profile.budgetSections(month) }
    val categories = sections.flatMap { it.categories }
    val canEdit = Right.BUDGETS in profile.rights
    var editing by rememberSaveable(profile.id, canEdit) { mutableStateOf<String?>(null) }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 8.dp, end = 20.dp, top = 8.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.budget_back))
            }
            Column(Modifier.padding(start = 4.dp)) {
                Text(
                    stringResource(R.string.budget_title), style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    monthName(month), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Column(
            Modifier.verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, bottom = 28.dp)
        ) {
            sections.forEach { section ->
                BudgetOverview(section)
                Spacer(Modifier.height(10.dp))
            }
            Text(
                stringResource(R.string.budget_categories),
                Modifier.padding(top = 20.dp, bottom = 10.dp),
                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold
            )
            Text(
                stringResource(if (categories.none { !it.archived }) R.string.budget_empty else R.string.budget_grouping),
                Modifier.padding(bottom = 12.dp), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Surface(shape = RoundedCornerShape(20.dp)) {
                Column {
                    for (section in sections) {
                        if (sections.size > 1) Text(section.unit.name,
                            Modifier.padding(start = 14.dp, top = 12.dp), style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.secondary)
                        for (category in section.categories) {
                            val missing = section.missing.getValue(category)
                            BudgetRow(
                                category, section.spent.getValue(category), profile.budgets[category] ?: 0L, section.unit,
                                onOpen = { onDrill(HistoryFilter(month, Kind.EXPENSE, category, unit = section.unit)) },
                                onEdit = if (canEdit) ({ editing = category.id }) else null
                            )
                            if (missing > 0) {
                                MissingConversions(missing, section.unit, Modifier.padding(horizontal = 14.dp)) {
                                    onDrill(HistoryFilter(month, Kind.EXPENSE, category, missingIn = section.unit))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (canEdit) editing?.let { id ->
        val category = categories.firstOrNull { it.id == id && !it.archived }
        val target = category?.let { Triple(it, profile.budgets[it], profile.budgetUnit(it)) }
        if (staleEditor(target) { editing = null } || category == null) return@let
        LimitDialog(
            category, profile.budgets[category] ?: 0L, profile.budgetUnit(category),
            onSave = { amount, unit -> editing = null; onEdit(category, amount, unit) },
            onDismiss = { editing = null }
        )
    }
}

@Composable
private fun BudgetOverview(section: BudgetSection) {
    val spent = section.total
    val limit = section.limit
    val unit = section.unit
    val withoutLimit = section.withoutLimit
    Surface(shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.fillMaxWidth().padding(18.dp)) {
            val title = when {
                limit == 0L -> R.string.budget_spent
                spent > limit -> R.string.budget_over
                else -> R.string.budget_remaining
            }
            Text(
                stringResource(title) + " · " + unit.name, style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            BasicText(
                money(abs(limit - spent), unit), Modifier.padding(top = 4.dp), maxLines = 1,
                autoSize = TextAutoSize.StepBased(14.sp, 30.sp),
                style = MaterialTheme.typography.headlineMedium.copy(
                    fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum",
                    color = if (spent > limit && limit > 0) Kind.EXPENSE.color() else MaterialTheme.colorScheme.onSurface
                )
            )
            if (limit > 0) {
                Spacer(Modifier.height(12.dp))
                BudgetProgress(spent, limit, Modifier.height(8.dp))
                Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BudgetMetric(stringResource(R.string.budget_spent), money(spent, unit), TextAlign.Start)
                    BudgetMetric(stringResource(R.string.budget_limit), money(limit, unit), TextAlign.End)
                }
            }
            if (section.pending > 0) Text(
                stringResource(R.string.fx_budget_pending, section.pending),
                Modifier.padding(top = 10.dp), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
            if (limit == 0L || withoutLimit > 0) {
                Text(
                    if (limit == 0L) stringResource(R.string.budget_no_limits)
                    else stringResource(R.string.budget_unallocated, money(withoutLimit, unit)),
                    Modifier.padding(top = 10.dp), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun RowScope.BudgetMetric(label: String, amount: String, align: TextAlign) {
    Column(Modifier.weight(1f)) {
        Text(
            label, Modifier.fillMaxWidth(), textAlign = align, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        BasicText(
            amount, Modifier.fillMaxWidth(), maxLines = 1,
            autoSize = TextAutoSize.StepBased(10.sp, 15.sp),
            style = MaterialTheme.typography.titleSmall.copy(
                textAlign = align, color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"
            )
        )
    }
}

@Composable
private fun BudgetRow(
    category: Category, spent: Long, limit: Long, unit: MoneyUnit, onOpen: () -> Unit, onEdit: (() -> Unit)?
) {
    Row(Modifier.fillMaxWidth().padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f)
                .clickable(onClickLabel = stringResource(R.string.budget_history), role = Role.Button, onClick = onOpen)
                .padding(start = 14.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CategoryBadge(category, 36.dp)
            Column(Modifier.padding(start = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        archiveLabel(category.label(), category.archived), Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (limit == 0L || spent > limit) {
                        Text(
                            stringResource(if (limit == 0L) R.string.budget_none else R.string.budget_over),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (limit == 0L) MaterialTheme.colorScheme.onSurfaceVariant else Kind.EXPENSE.color()
                        )
                    }
                }
                Text(
                    if (limit == 0L) money(spent, unit)
                    else stringResource(R.string.budget_ratio, money(spent, unit), money(limit, unit)),
                    Modifier.fillMaxWidth(), textAlign = TextAlign.End,
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (limit > 0) {
                    Spacer(Modifier.height(5.dp))
                    BudgetProgress(spent, limit, Modifier.height(4.dp))
                }
            }
        }
        if (!category.archived && onEdit != null) IconButton(onClick = onEdit) {
            Icon(
                Icons.Outlined.Edit, stringResource(R.string.budget_edit, category.label()),
                Modifier.size(19.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun BudgetProgress(spent: Long, limit: Long, modifier: Modifier) {
    val fraction by animateFloatAsState(
        (spent.toFloat() / limit).coerceIn(0f, 1f), tween(220), label = "budget usage"
    )
    val color = if (spent > limit) Kind.EXPENSE.color() else MaterialTheme.colorScheme.primary
    Box(modifier.fillMaxWidth().clip(CircleShape).background(color.copy(alpha = .12f))) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(fraction).background(color, CircleShape))
    }
}

@Composable
private fun LimitDialog(
    category: Category, limit: Long, initialUnit: MoneyUnit,
    onSave: (Long, MoneyUnit) -> Unit, onDismiss: () -> Unit
) {
    var unit by rememberSaveable(category.id, initialUnit) { mutableStateOf(initialUnit) }
    val focus = remember { FocusRequester() }
    val locale = appLocale()
    var field by rememberSaveable(category.id, stateSaver = TextFieldValue.Saver) {
        val initial = NumberFormat.getNumberInstance(locale).apply {
            isGroupingUsed = false
            maximumFractionDigits = unit.scale
        }.format(BigDecimal.valueOf(limit, unit.scale))
        mutableStateOf(TextFieldValue(initial, TextRange(0, initial.length)))
    }
    val amount = unit.parse(field.text)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(category.label()) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                CurrencyPicker(R.string.fx_budget_unit, unit) { next ->
                    if (next != unit) {
                        unit = next
                        // A currency choice must not relabel the old limit as a different amount.
                        field = TextFieldValue("")
                    }
                }
                OutlinedTextField(
                    value = field, onValueChange = { field = it },
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                    label = { Text(stringResource(R.string.budget_limit)) },
                    suffix = { Text(unit.name) },
                    supportingText = {
                        Text(when {
                            amount != null -> stringResource(R.string.budget_zero)
                            unit.scale == 0 -> stringResource(R.string.budget_whole)
                            else -> stringResource(R.string.budget_format, unit.scale)
                        })
                    },
                    singleLine = true, isError = amount == null,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = if (unit.scale == 0) KeyboardType.Number else KeyboardType.Decimal,
                        imeAction = ImeAction.Done
                    ),
                    keyboardActions = KeyboardActions(onDone = { amount?.let { onSave(it, unit) } })
                )
                LaunchedEffect(category, unit) { focus.requestFocus() }
            }
        },
        confirmButton = {
            Button(enabled = amount != null, onClick = { amount?.let { onSave(it, unit) } }) {
                Text(stringResource(R.string.budget_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.budget_cancel)) }
        }
    )
}
