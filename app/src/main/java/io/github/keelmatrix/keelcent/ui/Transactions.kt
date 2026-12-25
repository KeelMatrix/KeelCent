package io.github.keelmatrix.keelcent.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.keelmatrix.keelcent.R
import io.github.keelmatrix.keelcent.data.*
import java.time.LocalDate
import java.time.YearMonth
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign

@Composable
fun Fitted(value: String, style: TextStyle, modifier: Modifier = Modifier, min: Int = 12) {
    BasicText(value, modifier, style = style.copy(fontFeatureSettings = "tnum"),
        autoSize = TextAutoSize.StepBased(min.sp, style.fontSize, 0.5.sp), maxLines = 1)
}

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
        ), Modifier.widthIn(max = if (value.length > 12) 148.dp else 110.dp))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EntryDetails(profile: Profile, entry: Entry, close: () -> Unit) {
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
            Detail(R.string.category, entry.category.label())
            Detail(R.string.date, displayDate(entry.date))
            Detail(R.string.payer, profile.members.first { it.id == entry.memberId }.name.localized())
            Detail(R.string.account, profile.accounts.first { it.id == entry.accountId }.name.localized())
            entry.toAccountId?.let { id ->
                Detail(R.string.destination, profile.accounts.first { it.id == id }.name.localized())
            }
            val note = entry.note.localized()
            if (note.isNotBlank()) Detail(R.string.note, note)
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
