package io.github.keelmatrix.keelcent.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.keelmatrix.keelcent.R
import io.github.keelmatrix.keelcent.data.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FilterPanel(title: Int, dismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(onDismissRequest = dismiss, containerColor = MaterialTheme.colorScheme.surface,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).imePadding().padding(bottom = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(title), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                IconButton(onClick = dismiss) { Icon(Icons.Rounded.Close, stringResource(R.string.close)) }
            }
            content()
        }
    }
}

private val decimalBound = Regex("[0-9]{1,12}([.,][0-9]{1,4})?")
internal fun String.filterBound() = if (decimalBound.matches(this)) replace(',', '.').toBigDecimal() else null

@Composable
internal fun FilterSheet(profile: Profile, current: HistoryFilter, dismiss: () -> Unit, apply: (HistoryFilter) -> Unit) {
    var f by remember { mutableStateOf(current) }
    var low by remember { mutableStateOf(f.minimum?.toPlainString().orEmpty()) }
    var high by remember { mutableStateOf(f.maximum?.toPlainString().orEmpty()) }
    val min = low.filterBound()
    val max = high.filterBound()
    val valid = (low.isEmpty() || min != null) && (high.isEmpty() || max != null) &&
        (min == null || max == null || min <= max)
    var expanded by remember { mutableStateOf(emptySet<Int>()) }
    val currencies = remember(profile.entries) { profile.entries.mapTo(mutableSetOf()) { it.unit }.sortedBy { it.name } }
    val categories = remember(profile.categories) {
        val groups = profile.categories.groupBy { it.parentId }
        groups[null].orEmpty().flatMap { listOf(it) + groups[it.id].orEmpty() }
    }

    @Composable fun section(id: Int, count: Int, label: String = stringResource(id), body: @Composable () -> Unit) {
        val open = id in expanded
        Row(Modifier.fillMaxWidth().heightIn(min = 50.dp).clickable { expanded = expanded.toggle(id) },
            verticalAlignment = Alignment.CenterVertically) {
            Text(if (count == 0) label else stringResource(R.string.f7_filter_count, label, count),
                Modifier.weight(1f), color = if (count > 0) MaterialTheme.colorScheme.primary else LocalContentColor.current)
            Icon(if (open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null)
        }
        if (open) Column(Modifier.fillMaxWidth().padding(bottom = 10.dp)) { body() }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }

    FilterPanel(R.string.f7_title, dismiss) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            section(R.string.f7_types, f.kinds.size) {
                Options(Kind.entries, f.kinds, { it.label() }) { f = f.copy(kinds = it) }
            }
            section(R.string.f7_accounts, f.accountIds.size) {
                ManagementHint(stringResource(R.string.f7_transfer_account))
                Options(profile.accounts.map { it.id }, f.accountIds, { id ->
                    val a = profile.accounts.first { it.id == id }
                    archiveLabel(a.name.localized() + " · " + a.unit.name, a.archived)
                }) { f = f.copy(accountIds = it) }
            }
            section(R.string.categories, f.categoryIds.size) {
                ManagementHint(stringResource(R.string.f7_category_hint))
                for (type in listOf(Kind.EXPENSE, Kind.INCOME)) {
                    val subset = categories.filter { it.kind == type }.associateBy { it.id }
                    if (subset.isEmpty()) continue
                    Text(type.label(), style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.padding(top = 8.dp))
                    Options(subset.keys, f.categoryIds, { id ->
                        val c = subset.getValue(id)
                        archiveLabel(c.transactionLabel(profile), c.archived || profile.root(c).archived)
                    }) { f = f.copy(categoryIds = it) }
                }
            }
            section(R.string.f7_payers, f.payerIds.size) {
                Options(profile.members.map { it.id }, f.payerIds, { id ->
                    val member = profile.members.first { it.id == id }
                    archiveLabel(member.name.localized(), member.archived)
                }) { f = f.copy(payerIds = it) }
            }
            section(R.string.f7_actors, f.creatorIds.size) {
                Options(profile.creatorKeys, f.creatorIds, { profile.creatorLabel(it) }) { f = f.copy(creatorIds = it) }
            }
            section(R.string.f7_currencies, f.currencies.size) {
                Options(currencies, f.currencies, { it.name }) { f = f.copy(currencies = it) }
            }
            section(R.string.f7_amount, listOf(low, high).count { it.isNotEmpty() }) {
                ManagementHint(stringResource(R.string.f7_amount_hint))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BoundField(low, R.string.f7_min, Modifier.weight(1f)) { low = it }
                    BoundField(high, R.string.f7_max, Modifier.weight(1f)) { high = it }
                }
            }
            section(R.string.f7_occurrence, if (f.recurring == null) 0 else 1) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (value in listOf(true, false)) {
                        FilterChip(selected = f.recurring == value,
                            onClick = { f = f.copy(recurring = value.takeUnless { it == f.recurring }) },
                            label = { Text(stringResource(if (value) R.string.f7_recurring else R.string.f7_manual)) })
                    }
                }
            }
            section(R.string.f7_conversion, f.conversions.size, stringResource(R.string.f7_conversion, profile.unit.name)) {
                Options(ConversionState.entries, f.conversions, { it.filterLabel() }) { f = f.copy(conversions = it) }
            }
        }
        if (!valid) Text(stringResource(R.string.f7_amount_error), color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall)
        Button(onClick = { apply(f.copy(minimum = min, maximum = max)) }, enabled = valid,
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 48.dp)) {
            Text(stringResource(R.string.f7_apply))
        }
    }
}

@Composable
private fun BoundField(value: String, label: Int, modifier: Modifier, change: (String) -> Unit) {
    OutlinedTextField(value, { change(it.take(20)) }, modifier, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        visualTransformation = protectedFilterInput(), label = { Text(stringResource(label)) })
}

private fun <T> Set<T>.toggle(value: T) = if (value in this) this - value else this + value

@Composable
private fun <T> Options(
    options: Collection<T>, selected: Set<T>, label: @Composable (T) -> String, change: (Set<T>) -> Unit
) {
    if (options.isEmpty()) ManagementHint(stringResource(R.string.f7_empty))
    else FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (option in options) FilterChip(option in selected, { change(selected.toggle(option)) },
            label = { Text(label(option)) },
            leadingIcon = if (option in selected) {
                { Icon(Icons.Rounded.Check, null, Modifier.size(16.dp)) }
            } else null)
    }
}

@Composable
internal fun SavedFilters(profile: Profile, active: HistoryFilter, dismiss: () -> Unit, apply: (HistoryFilter) -> Unit) {
    val context = LocalContext.current
    val store = remember(profile) { FilterStore(context.noBackupFilesDir, profile) }
    val scope = rememberCoroutineScope()
    var saved by remember { mutableStateOf<List<SavedFilter>>(emptyList()) }
    var failed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(true) }
    var name by remember { mutableStateOf("") }
    var includeDates by remember { mutableStateOf(!active.isFiltered()) }
    var deleting by remember { mutableStateOf<SavedFilter?>(null) }
    val masked = LocalPrivacyMask.current

    suspend fun update(action: () -> List<SavedFilter>) {
        busy = true
        failed = false
        try {
            saved = withContext(Dispatchers.IO) { action() }
            name = ""
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
        } finally {
            busy = false
        }
    }

    LaunchedEffect(store) { update(store::read) }
    FilterPanel(R.string.f7_presets, dismiss) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (failed) Text(stringResource(R.string.f7_error), color = MaterialTheme.colorScheme.error)
            for ((index, item) in saved.withIndex()) {
                val title = if (masked) stringResource(R.string.f7_saved_mask, index + 1) else item.name
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).heightIn(min = 52.dp)
                        .clickable(enabled = !busy) { apply(item.applyTo(active)) },
                        verticalArrangement = Arrangement.Center) {
                        Text(title)
                        if (item.filter != item.filter.withoutDates()) ManagementHint(item.filter.dateLabel())
                    }
                    IconButton(onClick = { deleting = item }, enabled = !busy) {
                        Icon(Icons.Rounded.DeleteOutline, stringResource(R.string.f7_delete_name, title))
                    }
                }
                HorizontalDivider()
            }
            if (active == HistoryFilter()) {
                ManagementHint(stringResource(R.string.f7_save_hint))
            } else {
                val duplicate = saved.any { it.name.equals(name.trim(), ignoreCase = true) }
                OutlinedTextField(name, { name = it.textPrefix(48) }, Modifier.fillMaxWidth().padding(top = 8.dp),
                    label = { Text(stringResource(R.string.f7_name)) }, singleLine = true, isError = duplicate,
                    visualTransformation = protectedFilterInput())
                if (duplicate) Text(stringResource(R.string.f7_exists), color = MaterialTheme.colorScheme.error)
                if (active != active.withoutDates()) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value = includeDates,
                        role = Role.Checkbox, onValueChange = { includeDates = it }),
                        verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(includeDates, onCheckedChange = null)
                        Text(stringResource(R.string.f7_pin), Modifier.padding(start = 10.dp))
                    }
                    ManagementHint(stringResource(R.string.f7_pin_hint))
                }
                val combination = if (includeDates) active else active.withoutDates()
                Button(onClick = {
                    val item = SavedFilter(name.trim(), combination)
                    scope.launch { update { store.add(item) } }
                }, enabled = !busy && name.isNotBlank() && !duplicate && combination != HistoryFilter(),
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.save))
                }
            }
        }
    }
    val removal = deleting
    if (removal != null) AlertDialog(onDismissRequest = { deleting = null },
        title = { Text(stringResource(R.string.f7_delete)) },
        text = if (masked) null else { { Text(removal.name) } },
        confirmButton = {
            TextButton(onClick = {
                deleting = null
                scope.launch { update { store.remove(removal) } }
            }) { Text(stringResource(R.string.tx_delete)) }
        },
        dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.cancel)) } })
}
