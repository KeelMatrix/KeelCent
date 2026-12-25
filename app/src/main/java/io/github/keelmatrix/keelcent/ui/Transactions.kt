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
import io.github.keelmatrix.keelcent.R
import io.github.keelmatrix.keelcent.data.*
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
private fun Entry.value(unit: MoneyUnit) =
    when (kind) {
        Kind.EXPENSE -> "−"
        Kind.INCOME -> "+"
        Kind.TRANSFER -> ""
    } + money(amount, unit)

@Composable
fun TransactionRow(profile: Profile, entry: Entry, onClick: () -> Unit) {
    val note = entry.note.localized()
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
            Text("$payer · $description", color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp, lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(6.dp))
        val value = entry.value(profile.unit)
        Fitted(value, MaterialTheme.typography.labelLarge.copy(
            fontSize = 15.sp, textAlign = TextAlign.End, color = entry.kind.color()
        ), Modifier.widthIn(max = if (value.length > 16) 175.dp else if (value.length > 12) 148.dp else 110.dp), min = 10)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EntryDetails(
    profile: Profile,
    entry: Entry,
    onEdit: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
    close: () -> Unit,
) {
    var confirming by rememberSaveable(entry.id) { mutableStateOf(false) }
    if (confirming) {
        AlertDialog(onDismissRequest = { confirming = false },
            title = { Text(stringResource(R.string.tx_confirm_delete)) },
            text = { Text(stringResource(R.string.tx_confirm_delete_body,
                entry.value(profile.unit), displayDate(entry.date))) },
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
                    Fitted(entry.value(profile.unit), MaterialTheme.typography.headlineMedium.copy(color = entry.kind.color()))
                }
                IconButton(onClick = close) { Icon(Icons.Rounded.Close, stringResource(R.string.close)) }
            }
            Spacer(Modifier.height(20.dp))
            if (entry.kind != Kind.TRANSFER) Detail(R.string.category, entry.category.transactionLabel(profile))
            Detail(R.string.date, displayDate(entry.date))
            Detail(R.string.tx_time, entry.time.format(DateTimeFormatter.ofPattern("HH:mm", appLocale())) +
                " · " + entry.zone)
            val member = when (entry.kind) {
                Kind.EXPENSE -> R.string.payer
                Kind.INCOME -> R.string.add_recipient
                Kind.TRANSFER -> R.string.add_member
            }
            Detail(member, profile.members.first { it.id == entry.memberId }.name.localized())
            Detail(R.string.account, profile.accounts.first { it.id == entry.accountId }.name.localized())
            entry.toAccountId?.let { id ->
                Detail(R.string.destination, profile.accounts.first { it.id == id }.name.localized())
            }
            val note = entry.note.localized()
            if (note.isNotBlank()) Detail(R.string.note, note)
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                FilledTonalButton(onClick = onEdit, modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(6.dp)) {
                    Text(stringResource(R.string.tx_edit), textAlign = TextAlign.Center)
                }
                OutlinedButton(onClick = onDuplicate, modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(6.dp)) {
                    Text(stringResource(R.string.tx_duplicate), textAlign = TextAlign.Center)
                }
                IconButton(onClick = { confirming = true }) {
                    Icon(Icons.Rounded.Delete, stringResource(R.string.tx_delete),
                        tint = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

@Composable
fun Trash(profile: Profile, onRestore: (Entry) -> Unit, onBack: () -> Unit) {
    var selected by rememberSaveable(profile.id) { mutableStateOf<String?>(null) }
    val entry = profile.trash.find { it.id == selected }
    if (entry != null) {
        AlertDialog(
            onDismissRequest = { selected = null },
            title = { Text(stringResource(R.string.tx_confirm_restore)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(entry.category.transactionLabel(profile), fontWeight = FontWeight.SemiBold)
                    Detail(R.string.date, displayDate(entry.date))
                    Detail(R.string.tx_time, entry.time.format(DateTimeFormatter.ofPattern("HH:mm", appLocale())))
                    Detail(R.string.account, profile.accounts.first { it.id == entry.accountId }.name.localized())
                    entry.toAccountId?.let { id ->
                        Detail(R.string.destination, profile.accounts.first { it.id == id }.name.localized())
                    }
                    Detail(R.string.add_member, profile.members.first { it.id == entry.memberId }.name.localized())
                    if (entry.note.en.isNotBlank()) Detail(R.string.note, entry.note.localized())
                    Text(entry.value(profile.unit), style = MaterialTheme.typography.titleLarge, color = entry.kind.color())
                }
            },
            confirmButton = {
                TextButton(onClick = { selected = null; onRestore(entry) }) {
                    Text(stringResource(R.string.tx_restore))
                }
            },
            dismissButton = {
                TextButton(onClick = { selected = null }) { Text(stringResource(R.string.add_cancel)) }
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
                Text(stringResource(if (profile.trash.isEmpty()) R.string.tx_empty_trash else R.string.tx_trash_hint),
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
private fun Detail(label: Int, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(label), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, Modifier.weight(1f), fontWeight = FontWeight.Medium, textAlign = TextAlign.End)
    }
}
