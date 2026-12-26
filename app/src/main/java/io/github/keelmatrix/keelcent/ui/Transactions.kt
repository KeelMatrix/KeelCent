package io.github.keelmatrix.keelcent.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.unit.sp
import io.github.keelmatrix.keelcent.KeelViewModel
import io.github.keelmatrix.keelcent.R
import io.github.keelmatrix.keelcent.data.*
import io.github.keelmatrix.keelcent.storage.can
import java.time.format.DateTimeFormatter
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign

@Composable
fun Fitted(value: String, style: TextStyle, modifier: Modifier = Modifier, min: Int = 12) {
    BasicText(value, modifier, style = style.copy(fontFeatureSettings = "tnum"),
        autoSize = TextAutoSize.StepBased(min.sp, style.fontSize, 0.5.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
internal fun Category.transactionLabel(profile: Profile): String =
    if (parentId == null) label() else profile.root(this).label() + " › " + label()

@Composable
private fun Entry.value() =
    when (kind) {
        Kind.EXPENSE -> "−"
        Kind.INCOME -> "+"
        Kind.TRANSFER -> ""
    } + money(amount, unit)

private fun Kind.memberRole() = when (this) {
    Kind.EXPENSE -> R.string.add_payer
    Kind.INCOME -> R.string.add_recipient
    Kind.TRANSFER -> R.string.add_member
}

@Composable
fun TransactionRow(
    profile: Profile, entry: Entry, reportUnit: MoneyUnit? = null, onClick: () -> Unit
) {
    val note = if (LocalPrivacyMask.current) "" else entry.note.localized()
    val category = entry.category.label()
    val payer = profile.members.first { it.id == entry.memberId }.name.localized()
    val description = if (entry.kind == Kind.TRANSFER) {
        val from = profile.accounts.first { it.id == entry.accountId }.name.localized()
        val to = profile.accounts.first { it.id == entry.toAccountId }.name.localized()
        "$from → $to"
    } else if (note.isBlank()) profile.accounts.first { it.id == entry.accountId }.name.localized() else category
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick)
        .heightIn(min = 58.dp).padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        CategoryBadge(entry.category)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(note.ifBlank { category }, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(3.dp))
            val recurring = if (entry.scheduleId == null) "" else "↻ "
            Text("$recurring$payer · $description", color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp, lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(6.dp))
        if (LocalPrivacyMask.current) {
            Text("••••", style = MaterialTheme.typography.titleMedium)
            return@Row
        }
        val value = entry.value()
        val target = reportUnit ?: profile.unit
        val accountUnit = profile.accounts.first { it.id == entry.accountId }.unit
        val destination = entry.toAccountId?.let { id -> profile.accounts.first { it.id == id }.unit }
        val units = buildSet {
            if (destination == null) add(target)
            add(accountUnit)
            destination?.let { add(it) }
            if (entry.kind == Kind.EXPENSE) addAll(profile.budgetTargets(entry.category, entry.date))
            remove(entry.unit)
        }
        Column(Modifier.widthIn(max = if (units.isNotEmpty() || value.length > 16) 164.dp
            else if (value.length > 12) 148.dp else 110.dp), horizontalAlignment = Alignment.End) {
            Fitted(value, MaterialTheme.typography.labelLarge.copy(
                fontSize = 15.sp, textAlign = TextAlign.End, color = entry.kind.color()
            ), min = 10)
            for (unit in units) {
                val amount = entry.amountIn(unit)
                val label = when {
                    amount == null -> stringResource(R.string.fx_pending_unit, unit.name)
                    unit == destination -> "→ " + money(amount, unit)
                    destination != null && unit == accountUnit -> "← " + money(amount, unit)
                    else -> money(amount, unit)
                }
                val priced = if (entry.quotes[unit]?.estimated == true) "≈ $label" else label
                Fitted(priced, MaterialTheme.typography.bodySmall.copy(
                    textAlign = TextAlign.End, color = if (amount == null) MaterialTheme.colorScheme.secondary
                        else MaterialTheme.colorScheme.onSurfaceVariant
                ), min = 10)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EntryDetails(
    model: KeelViewModel,
    profile: Profile,
    entry: Entry,
    onEdit: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
    close: () -> Unit,
) {
    val canEdit = profile.can(Change.Save(entry))
    val canDuplicate = profile.can(Change.Save(entry.copy(id = "")))
    val canDelete = profile.can(Change.Trash(entry, true))
    var confirming by rememberSaveable(entry.id, entry.revision, canDelete) { mutableStateOf(false) }
    if (confirming && canDelete) {
        AlertDialog(onDismissRequest = { confirming = false },
            title = { Text(stringResource(R.string.tx_confirm_delete)) },
            text = { Text(stringResource(R.string.tx_confirm_delete_body,
                entry.value(), displayDate(entry.date))) },
            confirmButton = {
                TextButton(onClick = { confirming = false; onDelete() }) {
                    Text(stringResource(R.string.tx_delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirming = false }) { Text(stringResource(R.string.add_cancel)) }
            })
    }
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CategoryBadge(entry.category, 48.dp)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(entry.kind.label(), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Fitted(entry.value(), MaterialTheme.typography.headlineMedium.copy(color = entry.kind.color()))
                }
                IconButton(onClick = close) { Icon(Icons.Rounded.Close, stringResource(R.string.close)) }
            }
            Spacer(Modifier.height(20.dp))
            if (entry.kind != Kind.TRANSFER) Detail(R.string.category, entry.category.transactionLabel(profile))
            Detail(R.string.date, displayDate(entry.date))
            entry.scheduledDate?.let { Detail(R.string.rec_title, displayDate(it)) }
            Detail(R.string.tx_time, entry.time.format(DateTimeFormatter.ofPattern("HH:mm", appLocale())) +
                " · " + entry.zone)
            Detail(entry.kind.memberRole(), profile.members.first { it.id == entry.memberId }.name.localized())
            ConversionDetails(profile, entry)
            val note = entry.note.localized()
            if (note.isNotBlank()) Detail(R.string.note, note)
            EntryHistory(model, profile, entry)
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (canEdit) FilledTonalButton(onClick = onEdit, modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(6.dp)) {
                    Text(stringResource(R.string.tx_edit), textAlign = TextAlign.Center)
                }
                if (canDuplicate) OutlinedButton(onClick = onDuplicate, modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(6.dp)) {
                    Text(stringResource(R.string.tx_duplicate), textAlign = TextAlign.Center)
                }
                if (canDelete) IconButton(onClick = { confirming = true }) {
                    Icon(Icons.Rounded.Delete, stringResource(R.string.tx_delete),
                        tint = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

@Composable
fun Trash(model: KeelViewModel, profile: Profile, onRestore: (Entry) -> Unit, onBack: () -> Unit) {
    var selected by rememberSaveable(profile.id) { mutableStateOf<String?>(null) }
    val entry = profile.trash.find { it.id == selected }
    if (entry != null) {
        val canRestore = profile.can(Change.Trash(entry, false))
        AlertDialog(
            onDismissRequest = { selected = null },
            title = { Text(stringResource(if (canRestore) R.string.tx_confirm_restore else R.string.tx_trash)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(entry.category.transactionLabel(profile), fontWeight = FontWeight.SemiBold)
                    Detail(R.string.date, displayDate(entry.date))
                    Detail(R.string.tx_time, entry.time.format(DateTimeFormatter.ofPattern("HH:mm", appLocale())))
                    ConversionDetails(profile, entry)
                    Detail(entry.kind.memberRole(), profile.members.first { it.id == entry.memberId }.name.localized())
                    if (entry.note.en.isNotBlank()) Detail(R.string.note, entry.note.localized())
                    Text(entry.value(), style = MaterialTheme.typography.titleLarge, color = entry.kind.color())
                    EntryHistory(model, profile, entry)
                }
            },
            confirmButton = {
                if (canRestore) TextButton(onClick = { selected = null; onRestore(entry) }) {
                    Text(stringResource(R.string.tx_restore))
                }
            },
            dismissButton = {
                TextButton(onClick = { selected = null }) {
                    Text(stringResource(if (canRestore) R.string.add_cancel else R.string.close))
                }
            })
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 20.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.Rounded.Close, stringResource(R.string.close))
            }
            Text(stringResource(R.string.tx_trash), style = MaterialTheme.typography.headlineMedium)
        }
        LazyColumn(contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp)) {
            item {
                val hint = when {
                    profile.trash.isEmpty() -> R.string.tx_empty_trash
                    profile.trash.all { profile.can(Change.Trash(it, false)) } -> R.string.tx_trash_hint
                    else -> R.string.jh_trash_hint
                }
                Text(stringResource(hint),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(profile.trash, key = { it.id }) { item ->
                Text(displayDate(item.date), style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(top = 16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                TransactionRow(profile, item) { selected = item.id }
            }
        }
    }
}

@Composable
private fun ConversionDetails(profile: Profile, entry: Entry) {
    for (id in listOfNotNull(entry.accountId, entry.toAccountId)) {
        val account = profile.accounts.first { it.id == id }
        val role = when {
            id == entry.toAccountId -> R.string.add_to
            entry.kind == Kind.TRANSFER -> R.string.add_from
            else -> R.string.account
        }
        Detail(role, account.name.localized() + " · " + account.unit.name)
    }
    val conversions = entry.targets(profile)
    if (conversions.isEmpty()) return
    HorizontalDivider(Modifier.padding(vertical = 6.dp))
    Detail(R.string.fx_original, entry.unit.name)
    for ((unit, roles) in conversions) {
        val quote = entry.quotes[unit]
        val description = roles.map { stringResource(it) }.joinToString(" · ")
        Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
            Text(description, color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelMedium)
            Text(if (quote == null) stringResource(R.string.fx_pending_unit, unit.name)
                else money(quote.amount, unit), fontWeight = FontWeight.SemiBold,
                color = if (quote == null) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurface)
            if (quote != null) {
                Text(quote.originLabel(), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (quote?.rate != null) {
                val rate = if (appLocale().language == "ru") quote.rate.replace('.', ',') else quote.rate
                Text("1 ${entry.unit.name} = $rate ${unit.name}", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    HorizontalDivider(Modifier.padding(vertical = 6.dp))
}

@Composable
internal fun Detail(label: Int, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(label), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, Modifier.weight(1f), fontWeight = FontWeight.Medium, textAlign = TextAlign.End)
    }
}
