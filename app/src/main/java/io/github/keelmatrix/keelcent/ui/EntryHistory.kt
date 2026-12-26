package io.github.keelmatrix.keelcent.ui

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.History
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.keelmatrix.keelcent.KeelViewModel
import io.github.keelmatrix.keelcent.R
import io.github.keelmatrix.keelcent.cloud.Fields
import io.github.keelmatrix.keelcent.data.*
import io.github.keelmatrix.keelcent.storage.LedgerEvent
import io.github.keelmatrix.keelcent.storage.fields
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

@Composable
internal fun EntryHistory(model: KeelViewModel, profile: Profile, entry: Entry) {
    val stream = remember(model, profile.id, entry.id) { model.history(profile, entry) }
    val history by stream.collectAsStateWithLifecycle(initialValue = null)
    val events = history ?: return
    // Never infer the creator from today's payer, the profile owner or the first surviving edit.
    val original = events.lastOrNull { it.beforeJson == null && it.generation != -2L }
    Detail(R.string.jh_recorded, original?.author() ?: stringResource(R.string.jh_unknown))
    var open by rememberSaveable(profile.id, entry.id) { mutableStateOf(false) }
    if (events.isEmpty()) {
        LegacyHint()
        return
    }
    TextButton(onClick = { open = true }) {
        Icon(Icons.Rounded.History, null)
        Spacer(Modifier.width(8.dp))
        Text(stringResource(R.string.jh_history))
    }
    if (open) Dialog(onDismissRequest = { open = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing).padding(16.dp)
                .widthIn(max = 540.dp).fillMaxWidth().heightIn(max = 720.dp),
            shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surface
        ) {
            Column {
                Row(Modifier.padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.jh_history), Modifier.weight(1f).semantics { heading() },
                        style = MaterialTheme.typography.titleLarge)
                    IconButton(onClick = { open = false }) {
                        Icon(Icons.Rounded.Close, stringResource(R.string.close))
                    }
                }
                HorizontalDivider()
                LazyColumn(Modifier.weight(1f, fill = false), contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp)) {
                    items(events, key = { it.eventId }) { EventDetails(profile, it) }
                    if (original == null) item { LegacyHint() }
                }
            }
        }
    }
}

@Composable
private fun LegacyHint() = Text(
    stringResource(R.string.jh_legacy), style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant
)

@Composable
private fun LedgerEvent.author() = label.ifBlank { stringResource(R.string.jh_device) }

@Composable
private fun EventDetails(profile: Profile, event: LedgerEvent) {
    val locale = appLocale()
    val context = LocalContext.current
    val summary = remember(event, profile, locale) {
        // Older or unreadable historical rows must not prevent inspection of the live transaction.
        runCatching { describeChange(event, profile, context, locale) }.getOrNull()
    }
    val timestamp = remember(locale, event.at) {
        DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM).withLocale(locale)
            .withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(event.at))
    }
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        Text(stringResource(summary?.action ?: R.string.jh_unavailable), style = MaterialTheme.typography.titleMedium)
        Text(timestamp, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(event.author(), style = MaterialTheme.typography.bodyMedium)
        val status = when (event.generation) {
            -2L -> R.string.jh_superseded
            -1L -> R.string.jh_local
            0L -> R.string.jh_pending
            else -> null
        }
        if (status != null) Text(stringResource(status), style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.secondary)
    }
    if (summary != null && summary.changes.isEmpty()) {
        Text(stringResource(R.string.jh_same), style = MaterialTheme.typography.bodySmall)
    }
    for (change in summary?.changes.orEmpty()) {
        val title = stringResource(change.title)
        val description = if (change.before == null) "$title. " + change.after
            else stringResource(R.string.jh_change_readout, title, change.before, change.after)
        Column(Modifier.fillMaxWidth().padding(top = 8.dp).clearAndSetSemantics { contentDescription = description }) {
            Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(if (change.before == null) change.after else change.before + " → " + change.after,
                style = MaterialTheme.typography.bodyMedium)
        }
    }
    HorizontalDivider(Modifier.padding(vertical = 16.dp))
}

internal data class FieldChange(val title: Int, val before: String?, val after: String)
internal data class EventSummary(val action: Int, val changes: List<FieldChange>)

/** Compare financial fields only. Revisions, row keys and audit metadata are not user-editable. */
internal fun describeChange(event: LedgerEvent, profile: Profile, context: Context, locale: Locale): EventSummary {
    val previous = event.beforeJson?.fields()
    val current = event.afterJson.fields()
    val action = when {
        previous == null -> R.string.jh_created
        previous["deletedAt"] == null && current["deletedAt"] != null -> R.string.jh_deleted
        previous["deletedAt"] != null && current["deletedAt"] == null -> R.string.jh_restored
        else -> R.string.jh_edited
    }
    val unknown = context.getString(R.string.jh_unavailable)
    fun LocalName.display() = if (locale.language == "ru") ru else en
    fun account(id: Any?) = profile.accounts.find { it.id == id }?.name?.display() ?: unknown
    fun category(id: Any?): String {
        val group = profile.categories.find { it.id == id } ?: return unknown
        val name = group.name.display()
        return if (group.parentId == null) name else profile.root(group).name.display() + " › " + name
    }

    fun values(row: Fields): Map<Int, String> = buildMap {
        val unit = MoneyUnit.valueOf(row["currency"] as String, Math.toIntExact(row["scale"] as Long))
        put(R.string.jh_type, context.getString(when (Kind.valueOf(row["kind"] as String)) {
            Kind.EXPENSE -> R.string.expense
            Kind.INCOME -> R.string.income
            Kind.TRANSFER -> R.string.transfer
        }))
        put(R.string.jh_value, formatMoney(row["amount"] as Long, unit, locale))
        row["categoryId"]?.let { put(R.string.category, category(it)) }
        put(R.string.account, account(row["accountId"]))
        row["toAccountId"]?.let { put(R.string.add_to, account(it)) }
        put(R.string.add_member, profile.members.find { it.id == row["payerId"] }?.name?.display() ?: unknown)
        put(R.string.date, LocalDate.ofEpochDay(row["localDay"] as Long)
            .format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)))
        put(R.string.tx_time, LocalTime.ofNanoOfDay(row["nanoOfDay"] as Long).toString())
        put(R.string.jh_zone, row["zone"] as String)
        val note = row["note"] as String
        if (note.isNotEmpty()) put(R.string.note, note)
        val quotes = row["quotes"] as String
        if (quotes.isNotEmpty()) put(R.string.jh_quotes, Quote.decode(quotes).entries.joinToString("\n") { (target, quote) ->
            val value = formatMoney(quote.amount, target, locale)
            val rate = quote.rate.orEmpty()
            val decimal = if (locale.language == "ru") rate.replace('.', ',') else rate
            val detail = if (rate.isEmpty()) value else "$value · 1 ${unit.name} = $decimal ${target.name}"
            val source = when {
                quote.effectiveDate != null -> context.getString(R.string.rate_saved_estimate,
                    quote.effectiveDate.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)))
                quote.rate != null -> context.getString(R.string.rate_entered)
                else -> context.getString(R.string.rate_settlement)
            }
            "$detail · $source"
        })
        if (previous != null) {
            put(R.string.jh_state, context.getString(if (row["deletedAt"] == null) R.string.jh_active else R.string.tx_trash))
        }
    }

    val before = previous?.let(::values)
    val after = values(current)
    val none = context.getString(R.string.jh_none)
    return EventSummary(action, (after.keys + before.orEmpty().keys).mapNotNull { key ->
        if (before?.get(key) == after[key]) null
        else FieldChange(key, before?.getOrDefault(key, none), after.getOrDefault(key, none))
    })
}
