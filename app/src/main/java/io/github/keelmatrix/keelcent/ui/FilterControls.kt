package io.github.keelmatrix.keelcent.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.keelmatrix.keelcent.R
import io.github.keelmatrix.keelcent.portability.mayExport
import io.github.keelmatrix.keelcent.data.*

@Composable
internal fun Profile.creatorLabel(id: String): String {
    val label = creatorLabels[id]
    return when {
        id == "unknown" -> stringResource(R.string.jh_unknown)
        id == "owner" -> stringResource(R.string.co_owner)
        label?.isBlank() == true -> stringResource(R.string.jh_device)
        label != null -> label
        else -> {
            val index = creatorKeys.indexOf(id)
            if (index < 0) stringResource(R.string.f7_inaccessible)
            else stringResource(R.string.f7_creator, index + 1)
        }
    }
}

@Composable
internal fun ConversionState.filterLabel() = stringResource(when (this) {
    ConversionState.CONFIRMED -> R.string.f7_confirmed
    ConversionState.ESTIMATED -> R.string.f7_estimated
    ConversionState.UNRESOLVED -> R.string.f7_unresolved
})

@Composable
internal fun HistoryFilter.dateLabel() = when {
    month != null -> monthName(month)
    from != null && through != null -> if (from == through) displayDate(from)
        else DateSpan(from, through).caption()
    from != null -> stringResource(R.string.f7_open_start, displayDate(from))
    through != null -> stringResource(R.string.f7_open_end, displayDate(through))
    else -> stringResource(R.string.history_all_periods)
}

@Composable
internal fun protectedFilterInput(): VisualTransformation =
    if (LocalPrivacyMask.current) PasswordVisualTransformation() else VisualTransformation.None

private enum class FilterDialog { DATES, ADVANCED, SAVED }

@Composable
internal fun FilterControls(
    profile: Profile, filter: HistoryFilter, onChange: (HistoryFilter) -> Unit, includeDates: Boolean,
    onExport: ((HistoryFilter) -> Unit)? = null
) {
    var dialog by remember(profile.id, profile.viewerKey) { mutableStateOf<FilterDialog?>(null) }
    val focus = LocalFocusManager.current
    fun show(value: FilterDialog) {
        focus.clearFocus()
        dialog = value
    }
    val hasDates = filter.withoutDates() != filter
    val active = filter.isFiltered() || includeDates && hasDates
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = filter.search, onValueChange = { onChange(filter.copy(search = it.textPrefix(240))) },
                modifier = Modifier.weight(1f), singleLine = true,
                leadingIcon = { Icon(Icons.Rounded.Search, stringResource(R.string.history_search)) },
                placeholder = { Text(stringResource(R.string.f7_placeholder), maxLines = 1) },
                trailingIcon = if (filter.search.isEmpty()) null else {
                    { IconButton(onClick = { onChange(filter.copy(search = "")) }) {
                        Icon(Icons.Rounded.Close, stringResource(R.string.history_clear))
                    } }
                },
                shape = RoundedCornerShape(16.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                    focusedContainerColor = MaterialTheme.colorScheme.surface,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
                ),
                visualTransformation = protectedFilterInput(),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() })
            )
            IconButton(onClick = { show(FilterDialog.ADVANCED) }) {
                Icon(Icons.Rounded.Tune, stringResource(R.string.f7_title),
                    tint = if (active) MaterialTheme.colorScheme.primary else LocalContentColor.current)
            }
            IconButton(onClick = { show(FilterDialog.SAVED) }) {
                Icon(Icons.Rounded.Bookmarks, stringResource(R.string.f7_presets))
            }
            if (onExport != null && profile.mayExport()) IconButton({ focus.clearFocus(); onExport(filter) }) {
                Icon(Icons.Rounded.FileDownload, stringResource(R.string.files_export))
            }
        }
        if (includeDates || active) Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (active) TextButton(onClick = {
                focus.clearFocus()
                onChange(if (includeDates) HistoryFilter() else
                    HistoryFilter(month = filter.month, from = filter.from, through = filter.through))
            }, contentPadding = PaddingValues(horizontal = 2.dp)) {
                Text(stringResource(R.string.history_reset))
            }
            if (includeDates) {
                if (hasDates) {
                    IconButton(onClick = { show(FilterDialog.DATES) }) {
                        Icon(Icons.Rounded.CalendarMonth, stringResource(R.string.history_period))
                    }
                    ActiveChip(filter.dateLabel()) { onChange(filter.withoutDates()) }
                } else AssistChip(onClick = { show(FilterDialog.DATES) },
                    label = { Text(filter.dateLabel()) },
                    leadingIcon = { Icon(Icons.Rounded.CalendarMonth, null, Modifier.size(18.dp)) })
            }
            if (!includeDates) ActiveFilters(profile, filter, onChange)
        }
        if (includeDates && filter.isFiltered()) Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            ActiveFilters(profile, filter, onChange)
        }
    }
    when (dialog) {
        FilterDialog.DATES -> {
            val span = when {
                filter.month != null -> DateSpan(filter.month.atDay(1), filter.month.atEndOfMonth())
                filter.from != null && filter.through != null -> DateSpan(filter.from, filter.through)
                else -> null
            }
            DateRangeDialog(profile, span, {
                onChange(filter.copy(month = null, from = it.start, through = it.end))
                dialog = null
            }, { dialog = null })
        }
        FilterDialog.ADVANCED -> FilterSheet(profile, filter, { dialog = null }) {
            onChange(it)
            dialog = null
        }
        FilterDialog.SAVED -> SavedFilters(profile, filter, { dialog = null }) {
            onChange(it)
            dialog = null
        }
        null -> Unit
    }
}

@Composable
private fun ActiveChip(label: String, remove: () -> Unit) {
    FilterChip(
        selected = true, onClick = remove,
        label = { Text(label, Modifier.widthIn(max = 224.dp), maxLines = 1, overflow = TextOverflow.Ellipsis) },
        trailingIcon = { Icon(Icons.Rounded.Close, stringResource(R.string.f7_remove, label), Modifier.size(16.dp)) }
    )
}

@Composable
private fun ActiveFilters(p: Profile, f: HistoryFilter, change: (HistoryFilter) -> Unit) {
    @Composable fun account(id: String) =
        p.accounts.find { it.id == id }?.name?.localized() ?: stringResource(R.string.f7_inaccessible)
    @Composable fun category(id: String) = if (id == Category.TRANSFER.id) Category.TRANSFER.label()
        else p.categories.find { it.id == id }?.transactionLabel(p) ?: stringResource(R.string.f7_inaccessible)
    @Composable fun payer(id: String) = stringResource(R.string.f7_member_chip,
        p.members.find { it.id == id }?.name?.localized() ?: stringResource(R.string.f7_inaccessible))
    @Composable fun author(id: String) = stringResource(R.string.f7_creator_chip, p.creatorLabel(id))

    if (f.entryId != null) ActiveChip(stringResource(R.string.f7_selected)) { change(f.copy(entryId = null)) }
    if (f.kind != null) ActiveChip(f.kind.label()) { change(f.copy(kind = null)) }
    for (kind in f.kinds) ActiveChip(kind.label()) { change(f.copy(kinds = f.kinds - kind)) }
    if (f.category != null) ActiveChip(category(f.category.id)) { change(f.copy(category = null)) }
    if (f.directCategoryId != null) ActiveChip(stringResource(R.string.f7_direct, category(f.directCategoryId))) {
        change(f.copy(directCategoryId = null))
    }
    for (id in f.categoryIds) ActiveChip(category(id)) { change(f.copy(categoryIds = f.categoryIds - id)) }
    if (f.accountId != null) ActiveChip(account(f.accountId)) { change(f.copy(accountId = null)) }
    for (id in f.accountIds) ActiveChip(account(id)) { change(f.copy(accountIds = f.accountIds - id)) }
    if (f.memberId != null) ActiveChip(payer(f.memberId)) { change(f.copy(memberId = null)) }
    for (id in f.payerIds) ActiveChip(payer(id)) { change(f.copy(payerIds = f.payerIds - id)) }
    if (f.creatorId != null) ActiveChip(author(f.creatorId)) { change(f.copy(creatorId = null)) }
    for (id in f.creatorIds) ActiveChip(author(id)) { change(f.copy(creatorIds = f.creatorIds - id)) }
    if (f.originalUnit != null) ActiveChip(f.originalUnit.name) { change(f.copy(originalUnit = null)) }
    for (unit in f.currencies) ActiveChip(unit.name) { change(f.copy(currencies = f.currencies - unit)) }
    if (f.unit != null) ActiveChip(stringResource(R.string.fx_valued_in, f.unit.name)) { change(f.copy(unit = null)) }
    if (f.missingIn != null) ActiveChip(stringResource(R.string.fx_missing_in, f.missingIn.name)) {
        change(f.copy(missingIn = null))
    }
    val masked = LocalPrivacyMask.current
    if (f.minimum != null) ActiveChip("≥ " + if (masked) "••••" else f.minimum.toPlainString()) {
        change(f.copy(minimum = null))
    }
    if (f.maximum != null) ActiveChip("≤ " + if (masked) "••••" else f.maximum.toPlainString()) {
        change(f.copy(maximum = null))
    }
    if (f.recurring != null) ActiveChip(stringResource(if (f.recurring) R.string.f7_recurring else R.string.f7_manual)) {
        change(f.copy(recurring = null))
    }
    for (state in f.conversions) ActiveChip(state.filterLabel() + " · " + p.unit.name) {
        change(f.copy(conversions = f.conversions - state))
    }
}
