package io.github.keelmatrix.keelcent.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.keelmatrix.keelcent.R
import io.github.keelmatrix.keelcent.data.*
import java.time.LocalDate
import java.time.YearMonth

@Composable
fun History(
    profile: Profile,
    today: LocalDate,
    initial: HistoryFilter,
    onEntry: (Entry) -> Unit,
    onBack: (() -> Unit)?
) {
    var filter by rememberSaveable(profile.id, initial) { mutableStateOf(initial) }
    var query by rememberSaveable(profile.id, initial) { mutableStateOf("") }
    val categories = (profile.categories + Category.TRANSFER).associateWith { it.label() }
    val kinds = Kind.entries.associateWith { it.label() }
    val groups = remember(profile, filter, query, categories, kinds) {
        filter.entries(profile, query, categories, kinds).groupBy { it.date }
    }
    val focus = LocalFocusManager.current
    val filtered = filter != HistoryFilter() || query.isNotEmpty()
    fun reset() {
        query = ""
        filter = HistoryFilter()
        focus.clearFocus()
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(
                start = if (onBack == null) 20.dp else 8.dp,
                end = 20.dp, top = 8.dp, bottom = 8.dp
            ).heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (onBack != null) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.history_back))
                }
            }
            Text(
                stringResource(R.string.history_title),
                Modifier.weight(1f).semantics { heading() },
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            if (filtered) TextButton(onClick = ::reset) { Text(stringResource(R.string.history_reset)) }
        }
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            singleLine = true,
            leadingIcon = { Icon(Icons.Rounded.Search, null) },
            placeholder = { Text(stringResource(R.string.history_search)) },
            trailingIcon = if (query.isEmpty()) null else {
                { IconButton(onClick = { query = "" }) {
                    Icon(Icons.Rounded.Close, stringResource(R.string.history_clear))
                } }
            },
            shape = RoundedCornerShape(16.dp),
            colors = OutlinedTextFieldDefaults.colors(
                unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                focusedContainerColor = MaterialTheme.colorScheme.surface,
                unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
            ),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() })
        )
        val filters: @Composable () -> Unit = {
            HistoryFilters(profile, today, filter) {
                filter = it
                focus.clearFocus()
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            // Short windows need the full list height once the filter chips wrap.
            val pinFilters = maxHeight >= 320.dp
            LazyColumn(
                state = key(profile.id, query, filter) { rememberLazyListState() },
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 24.dp)
            ) {
                if (pinFilters) {
                    stickyHeader { Surface(color = MaterialTheme.colorScheme.background, content = filters) }
                } else {
                    item { filters() }
                }
                if (groups.isEmpty()) item {
                    Column(
                        Modifier.fillMaxWidth().padding(vertical = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            stringResource(if (filtered) R.string.history_no_results else R.string.history_empty),
                            color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center
                        )
                        if (filtered) TextButton(onClick = ::reset) { Text(stringResource(R.string.history_show_all)) }
                    }
                }
                groups.forEach { (day, entries) ->
                    item(key = day.toString()) { DayHeading(day, today, entries, filter.unit) }
                    items(entries, key = { it.id }) { entry ->
                        TransactionRow(profile, entry, reportUnit = filter.unit) {
                            focus.clearFocus()
                            onEntry(entry)
                        }
                    }
                }
            }
        }
    }
}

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
            // A report drill-down uses its priced rows. Regular History totals original amounts separately.
            val byUnit = remember(entries, reportUnit) {
                entries.filter { it.kind != Kind.TRANSFER }.groupBy { reportUnit ?: it.unit }
            }
            Column(Modifier.fillMaxWidth(.58f), horizontalAlignment = Alignment.End) {
                byUnit.forEach { (unit, rows) ->
                    val net = Math.subtractExact(rows.total(Kind.INCOME, unit), rows.total(Kind.EXPENSE, unit))
                    Fitted((if (net > 0) "+" else "") + money(net, unit),
                        MaterialTheme.typography.labelLarge.copy(color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.End))
                }
            }
        }
    }
}

@Composable
private fun HistoryFilters(
    profile: Profile,
    today: LocalDate,
    filter: HistoryFilter,
    onChange: (HistoryFilter) -> Unit
) {
    val latest = YearMonth.from(today)
    val months = remember(profile.entries, latest, filter.month) {
        (listOfNotNull(latest, latest.minusMonths(1), filter.month) +
            profile.entries.map { YearMonth.from(it.date) }).distinct().sortedDescending()
    }
    val categories = remember(profile.categories) {
        val children = profile.categories.groupBy { it.parentId }
        buildList {
            children[null].orEmpty().forEach { parent ->
                add(parent)
                addAll(children[parent.id].orEmpty())
            }
            add(Category.TRANSFER)
        }
    }
    FlowRow(
        Modifier.fillMaxWidth().padding(top = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        val conversion = filter.unit ?: filter.missingIn
        if (conversion != null) {
            FilterChip(
                selected = true,
                onClick = { onChange(filter.copy(unit = null, missingIn = null)) },
                label = {
                    Text(stringResource(if (filter.missingIn != null) R.string.fx_missing_in
                        else R.string.fx_valued_in, conversion.name))
                },
                shape = RoundedCornerShape(50),
                trailingIcon = {
                    Icon(Icons.Rounded.Close, stringResource(R.string.fx_remove_conversion), Modifier.size(16.dp))
                }
            )
        }
        if (filter.kind != null) {
            FilterChip(
                selected = true,
                onClick = { onChange(filter.copy(kind = null)) },
                label = { Text(filter.kind.label()) },
                shape = RoundedCornerShape(50),
                trailingIcon = {
                    Icon(Icons.Rounded.Close, stringResource(R.string.history_remove_kind), Modifier.size(16.dp))
                }
            )
        }
        if (filter.from != null && filter.through != null) {
            FilterChip(
                selected = true,
                onClick = { onChange(filter.copy(from = null, through = null)) },
                label = { Text(displayDate(filter.from) + " – " + displayDate(filter.through)) },
                trailingIcon = { Icon(Icons.Rounded.Close, stringResource(R.string.history_all_periods), Modifier.size(16.dp)) }
            )
        } else HistoryMenu(
            stringResource(R.string.history_period), stringResource(R.string.history_all_periods),
            months, filter.month, { monthName(it) }
        ) { onChange(filter.copy(month = it, from = null, through = null)) }
        val originals = remember(profile.entries) {
            profile.entries.map { it.unit }.distinct().sortedBy { it.name }
        }
        if (originals.size > 1 || filter.originalUnit != null || originals.singleOrNull()?.let { it != profile.unit } == true) {
            HistoryMenu(
                stringResource(R.string.fx_currency), stringResource(R.string.fx_all_originals),
                originals, filter.originalUnit, { it.name }
            ) { onChange(filter.copy(originalUnit = it)) }
        }
        HistoryMenu(
            stringResource(R.string.history_member), stringResource(R.string.history_all_members),
            profile.members, profile.members.find { it.id == filter.memberId },
            { archiveLabel(it.name.localized(), it.archived) }
        ) { onChange(filter.copy(memberId = it?.id)) }
        HistoryMenu(
            stringResource(R.string.history_category), stringResource(R.string.history_all_categories),
            categories, categories.find { it.id == filter.category?.id }, {
                val parent = if (it.parentId == null) null else profile.root(it)
                val name = if (parent == null) it.label() else parent.label() + " › " + it.label()
                archiveLabel(name, it.archived || parent?.archived == true)
            }
        ) { category ->
            val kind = filter.kind?.takeIf { category == null || category.kind == it }
            onChange(filter.copy(category = category, kind = kind))
        }
    }
}

@Composable
private fun <T : Any> HistoryMenu(
    title: String,
    all: String,
    options: List<T>,
    selected: T?,
    label: @Composable (T) -> String,
    onSelect: (T?) -> Unit
) {
    var open by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    Box {
        FilterChip(
            selected = selected != null,
            onClick = {
                focus.clearFocus()
                open = true
            },
            shape = RoundedCornerShape(50),
            label = {
                Text(
                    if (selected == null) title else label(selected),
                    Modifier.widthIn(max = 154.dp),
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            },
            trailingIcon = { Icon(Icons.Rounded.KeyboardArrowDown, null, Modifier.size(16.dp)) }
        )
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            modifier = Modifier.widthIn(min = 184.dp).heightIn(max = 384.dp)
        ) {
            (listOf<T?>(null) + options).forEach { option ->
                DropdownMenuItem(
                    text = { Text(if (option == null) all else label(option)) },
                    trailingIcon = if (option == selected) {
                        { Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.primary) }
                    } else null,
                    onClick = {
                        open = false
                        onSelect(option)
                    }
                )
            }
        }
    }
}
