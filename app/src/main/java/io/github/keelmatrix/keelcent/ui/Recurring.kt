package io.github.keelmatrix.keelcent.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.keelmatrix.keelcent.KeelViewModel
import io.github.keelmatrix.keelcent.R
import io.github.keelmatrix.keelcent.cloud.Right
import io.github.keelmatrix.keelcent.data.*
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle

private enum class Ending { NEVER, DATE, COUNT }

private val Frequency.labelId get() = when (this) {
    Frequency.DAILY -> R.string.rec_daily
    Frequency.WEEKLY -> R.string.rec_weekly
    Frequency.MONTHLY -> R.string.rec_monthly
    Frequency.YEARLY -> R.string.rec_yearly
}

private val Frequency.intervalLabel get() = when (this) {
    Frequency.DAILY -> R.string.rec_days
    Frequency.WEEKLY -> R.string.rec_weeks
    Frequency.MONTHLY -> R.string.rec_months
    Frequency.YEARLY -> R.string.rec_years
}

@Composable
private fun Hint(value: String, error: Boolean = false) {
    Text(value, style = MaterialTheme.typography.bodyMedium,
        color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun RecurringHeader(@StringRes title: Int, close: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp, horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = close) { Icon(Icons.Rounded.Close, stringResource(R.string.close)) }
        Text(stringResource(title), Modifier.weight(1f).semantics { heading() },
            style = MaterialTheme.typography.titleLarge)
    }
}

@Composable
fun Recurring(model: KeelViewModel, profile: Profile, onBack: () -> Unit) {
    val manage = profile.ownerUid == null || Right.RECURRING in profile.rights && Right.VIEW in profile.rights
    val create = manage && (profile.ownerUid == null || Right.CREATE in profile.rights)
    var edit by rememberSaveable(profile.id) { mutableStateOf<String?>(null) }
    val editing = edit
    if (editing != null && manage && (editing.isNotEmpty() || create)) {
        val selected = profile.schedules.find { it.id == editing && !it.deleted }
        if (selected != null || editing.isEmpty()) {
            key(editing) { ScheduleEditor(model, profile, selected) { edit = null } }
            return
        }
    }
    val active = profile.schedules.filterNot { it.deleted }
    val used = remember(profile) {
        val occupied = (profile.entries + profile.trash).mapNotNull { row ->
            row.scheduleId?.let { it to checkNotNull(row.scheduledDate) }
        } + profile.skips.map { it.scheduleId to it.date }
        occupied.toSet()
    }
    Column(Modifier.fillMaxSize()) {
        RecurringHeader(R.string.rec_title, onBack)
        LazyColumn(contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 48.dp)) {
            item {
                Hint(stringResource(R.string.rec_intro))
                if (create) FilledTonalButton(onClick = { edit = "" }, modifier = Modifier.padding(vertical = 12.dp)) {
                    Icon(Icons.Rounded.Add, null)
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.rec_add))
                }
                if (active.isEmpty()) Text(stringResource(R.string.rec_empty), Modifier.padding(vertical = 18.dp))
            }
            items(active, key = { it.id }) { schedule ->
                val dates = remember(schedule, used) {
                    schedule.dates().filterNot { (schedule.id to it) in used }.take(4).toList()
                }
                ScheduleItem(profile, schedule, dates, manage && !model.busy,
                    onEdit = { edit = schedule.id }, change = { model.change(it, profile) })
            }
        }
    }
}

@Composable
private fun scheduleTime(template: Entry): String =
    template.time.format(DateTimeFormatter.ofPattern("HH:mm", appLocale())) + " · " + template.zone

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ScheduleItem(
    profile: Profile, schedule: Schedule, dates: List<LocalDate>, manage: Boolean,
    onEdit: () -> Unit, change: (Change) -> Unit
) {
    val template = schedule.template
    val ready = schedule.availableIn(profile)
    var expanded by rememberSaveable(schedule.id) { mutableStateOf(false) }
    var skipped by remember(schedule) { mutableStateOf<LocalDate?>(null) }
    var cancelling by remember(schedule) { mutableStateOf(false) }
    val toggle = { expanded = !expanded }
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { TransactionRow(profile, template, onClick = toggle) }
            IconButton(onClick = toggle) {
                Icon(if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    stringResource(if (expanded) R.string.rec_collapse else R.string.rec_expand))
            }
        }
        val cadence = if (schedule.interval == 1) stringResource(schedule.frequency.labelId)
            else stringResource(schedule.frequency.intervalLabel) + " · " + schedule.interval
        val status = when {
            schedule.paused -> stringResource(R.string.rec_paused)
            !ready -> stringResource(R.string.rec_unavailable)
            dates.isEmpty() -> stringResource(R.string.rec_ended)
            else -> stringResource(R.string.rec_next, displayDate(dates.first()))
        }
        Text("$cadence · $status", Modifier.fillMaxWidth().clickable(onClick = toggle).padding(vertical = 6.dp),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (expanded) {
            Hint(stringResource(R.string.rec_start, displayDate(template.date)) + " · " + scheduleTime(template))
            if (schedule.paused) Hint(stringResource(R.string.rec_resume_hint))
            if (ready && dates.isNotEmpty()) {
                Text(stringResource(R.string.rec_upcoming), Modifier.padding(top = 12.dp),
                    style = MaterialTheme.typography.titleSmall)
                for (date in dates) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(displayDate(date), Modifier.weight(1f))
                        if (manage) TextButton(onClick = { skipped = date }) { Text(stringResource(R.string.rec_skip)) }
                    }
                }
            }
            if (manage) FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(onClick = onEdit) { Text(stringResource(R.string.tx_edit)) }
                TextButton(enabled = !schedule.paused || ready, onClick = {
                    change(Change.Schedule(schedule.copy(paused = !schedule.paused)))
                }) { Text(stringResource(if (schedule.paused) R.string.rec_resume else R.string.rec_pause)) }
                TextButton(onClick = { cancelling = true }) {
                    Text(stringResource(R.string.rec_cancel), color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
    HorizontalDivider()
    val date = skipped
    if (manage && (cancelling || date != null)) {
        val dismiss = { cancelling = false; skipped = null }
        AlertDialog(
            onDismissRequest = dismiss,
            title = { Text(stringResource(if (date == null) R.string.rec_cancel_title else R.string.rec_skip_title)) },
            text = {
                Text(if (date == null) stringResource(R.string.rec_cancel_body) else
                    stringResource(R.string.rec_skip_body, money(template.amount, template.unit), displayDate(date)))
            },
            confirmButton = {
                TextButton(onClick = {
                    dismiss()
                    if (date == null) change(Change.Schedule(schedule.copy(deleted = true)))
                    else change(Change.Skip(schedule.id, date))
                }) { Text(stringResource(if (date == null) R.string.rec_cancel else R.string.rec_skip)) }
            },
            dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.rec_back)) } }
        )
    }
}

// Save the draft between the amount and schedule steps without storing financial data in preferences.
private fun draftSaver(profile: Profile) = listSaver<Entry?, String>(
    save = { draft ->
        if (draft == null) emptyList()
        else listOf(draft.kind.name, draft.amount.toString(), draft.category.id, draft.accountId, draft.memberId,
            draft.date.toString(), draft.note.en, draft.time.toString(), draft.zone, draft.unit.name) +
            draft.quotes.filterValues { !it.estimated }.map { (unit, q) ->
                listOf(unit.name, q.amount.toString(), q.rate.orEmpty()).joinToString(":")
            }
    },
    restore = { fields ->
        val category = profile.categories.find { it.id == fields.getOrNull(2) }
        if (category == null) null else Entry(
            "", Kind.valueOf(fields[0]), fields[1].toLong(), category, fields[3], null, fields[4],
            LocalDate.parse(fields[5]), LocalName(fields[6]), LocalTime.parse(fields[7]), fields[8],
            unit = MoneyUnit.valueOf(fields[9]), quotes = fields.drop(10).associate {
                val (code, amount, rate) = it.split(':')
                MoneyUnit.valueOf(code) to Quote(amount.toLong(), rate.ifEmpty { null })
            }
        )
    }
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ScheduleEditor(model: KeelViewModel, profile: Profile, editing: Schedule?, close: () -> Unit) {
    var draft by rememberSaveable(stateSaver = draftSaver(profile)) { mutableStateOf(editing?.template) }
    var entering by rememberSaveable { mutableStateOf(editing == null) }
    val revision by rememberSaveable { mutableStateOf(editing?.revision) }
    val stale = editing?.revision != revision
    var frequency by rememberSaveable { mutableStateOf(editing?.frequency ?: Frequency.MONTHLY) }
    var interval by rememberSaveable { mutableStateOf((editing?.interval ?: 1).toString()) }
    var week by rememberSaveable { mutableStateOf(editing?.weekdays.orEmpty().toIntArray()) }
    var month by rememberSaveable { mutableStateOf(editing?.monthDays.orEmpty().toIntArray()) }
    var ending by rememberSaveable {
        mutableStateOf(when {
            editing?.end != null -> Ending.DATE
            editing?.count != null -> Ending.COUNT
            else -> Ending.NEVER
        })
    }
    var end by rememberSaveable { mutableStateOf(editing?.end) }
    var times by rememberSaveable { mutableStateOf((editing?.count ?: 12).toString()) }
    var calendar by rememberSaveable { mutableStateOf(false) }
    var monthPicker by rememberSaveable { mutableStateOf(false) }
    val value = draft
    val back = { if (entering && value != null) entering = false else close() }
    BackHandler(onBack = back)
    if (entering || value == null) {
        AddTransaction(profile, model.today, profile.favorites, back, initial = value, template = true) {
            draft = it
            entering = false
        }
        return
    }

    val every = interval.toIntOrNull()?.takeIf { it > 0 }
    val count = times.toIntOrNull()?.takeIf { it > 0 }
    val finish = if (ending == Ending.DATE) end ?: value.date else null
    val validEnd = finish == null || finish >= value.date
    val weekdays = week.toSet().ifEmpty { setOf(value.date.dayOfWeek.value) }
    val monthDays = month.toSet().ifEmpty { setOf(value.date.dayOfMonth) }
    val schedule = if (every != null && validEnd && (ending != Ending.COUNT || count != null)) {
        Schedule(
            editing?.id.orEmpty(), value, frequency, every,
            if (frequency == Frequency.WEEKLY) weekdays else emptySet(),
            if (frequency == Frequency.MONTHLY) monthDays else emptySet(),
            end = finish, count = if (ending == Ending.COUNT) count else null,
            paused = editing?.paused == true, revision = revision ?: 1L
        )
    } else null
    val available = schedule?.availableIn(profile) != false
    val now = remember(schedule, model.today) { Instant.now() }
    val preview = remember(schedule, profile, now) {
        if (schedule == null) emptyList() else {
            val current = if (editing == null) schedule else schedule.copy(paused = false).fromNow(now)
            val done = (profile.entries + profile.trash).filter { it.scheduleId == current.id }.map { it.scheduledDate }.toSet() +
                profile.skips.filter { it.scheduleId == current.id }.map { it.date }
            current.dates().filterNot { it in done }.take(3).toList()
        }
    }
    var confirmBackfill by remember(schedule) { mutableStateOf(false) }
    val backfill = editing == null && schedule != null && preview.size > 1 && schedule.instant(preview[1]) <= now
    Column(Modifier.fillMaxSize().imePadding()) {
        RecurringHeader(if (editing == null) R.string.rec_add else R.string.rec_edit, close)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            TransactionRow(profile, value) { entering = true }
            Text(stringResource(R.string.rec_start, displayDate(value.date)) + " · " + scheduleTime(value))
            if (value.quotes.isNotEmpty()) Hint(stringResource(R.string.rec_quotes))
            TextButton(onClick = { entering = true }) { Text(stringResource(R.string.rec_edit_details)) }
            HorizontalDivider()
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (option in Frequency.entries) FilterChip(
                    selected = option == frequency, onClick = { frequency = option },
                    label = { Text(stringResource(option.labelId)) }
                )
            }
            NumberInput(frequency.intervalLabel, interval, every == null) { interval = it }
            when (frequency) {
                Frequency.WEEKLY -> {
                    Text(stringResource(R.string.rec_weekdays), style = MaterialTheme.typography.titleSmall)
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (day in DayOfWeek.values()) FilterChip(
                            selected = day.value in weekdays, onClick = { week = weekdays.toggle(day.value).toIntArray() },
                            label = { Text(day.getDisplayName(TextStyle.SHORT, appLocale())) }
                        )
                    }
                }
                Frequency.MONTHLY -> {
                    OutlinedButton(onClick = { monthPicker = true }) {
                        Text(stringResource(R.string.rec_monthdays) + " · " + monthDays.sorted().joinToString(", "))
                    }
                    if (monthDays.any { it > 28 }) Hint(stringResource(R.string.rec_month_hint))
                }
                Frequency.YEARLY -> if (value.date.monthValue == 2 && value.date.dayOfMonth == 29)
                    Hint(stringResource(R.string.rec_leap_hint))
                Frequency.DAILY -> Unit
            }
            Text(stringResource(R.string.rec_ends), style = MaterialTheme.typography.titleSmall)
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (mode in Ending.entries) FilterChip(
                    selected = ending == mode, onClick = {
                        ending = mode
                        if (mode == Ending.DATE) calendar = true
                    }, label = { Text(stringResource(when (mode) {
                        Ending.NEVER -> R.string.rec_forever
                        Ending.DATE -> R.string.rec_end_date
                        Ending.COUNT -> R.string.rec_count
                    })) }
                )
            }
            if (finish != null) {
                OutlinedButton(onClick = { calendar = true }) { Text(displayDate(finish)) }
                if (!validEnd) Hint(stringResource(R.string.rec_end_error), error = true)
            }
            if (ending == Ending.COUNT) {
                NumberInput(R.string.rec_count_label, times, count == null) { times = it }
                Hint(stringResource(R.string.rec_count_hint))
            }
            HorizontalDivider()
            if (editing != null) Hint(stringResource(R.string.rec_edit_hint))
            if (editing == null && schedule != null && preview.isNotEmpty() && schedule.instant(preview.first()) <= now) {
                Hint(stringResource(R.string.rec_catch_up))
            }
            if (preview.isNotEmpty()) {
                Text(stringResource(R.string.rec_preview), style = MaterialTheme.typography.titleSmall)
                Text(preview.map { displayDate(it) }.joinToString(" · "))
            } else if (schedule != null) Hint(stringResource(R.string.rec_ended))
            if (!available) Hint(stringResource(R.string.rec_unavailable), error = true)
            if (stale) Hint(stringResource(R.string.rec_stale), error = true)
            Spacer(Modifier.height(6.dp))
        }
        Button(
            enabled = schedule != null && !stale && !model.busy && available && preview.isNotEmpty(),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
            onClick = {
                if (backfill) confirmBackfill = true
                else if (schedule != null) model.change(Change.Schedule(schedule), profile, close)
            }
        ) { Text(stringResource(R.string.save)) }
    }
    if (confirmBackfill && schedule != null && backfill) {
        AlertDialog(onDismissRequest = { confirmBackfill = false },
            title = { Text(stringResource(R.string.rec_catch_up_title)) },
            text = { Text(stringResource(R.string.rec_catch_up_body, displayDate(preview.first()),
                money(value.amount, value.unit))) },
            confirmButton = {
                TextButton(enabled = !model.busy && available, onClick = {
                    confirmBackfill = false
                    model.change(Change.Schedule(schedule), profile, close)
                }) { Text(stringResource(R.string.save)) }
            },
            dismissButton = { TextButton(onClick = { confirmBackfill = false }) { Text(stringResource(R.string.rec_back)) } }
        )
    }
    if (calendar) EndPicker(value.date, end ?: value.date, { calendar = false }) { end = it; calendar = false }
    if (monthPicker) MonthPicker(monthDays, { monthPicker = false }) { month = it; monthPicker = false }
}

private fun Set<Int>.toggle(item: Int): Set<Int> = when {
    item !in this -> this + item
    size > 1 -> this - item
    else -> this
}

@Composable
private fun NumberInput(@StringRes title: Int, value: String, invalid: Boolean, update: (String) -> Unit) {
    OutlinedTextField(
        value = value, onValueChange = { next -> if (next.length <= 10 && next.all { it in '0'..'9' }) update(next) },
        label = { Text(stringResource(title)) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), isError = invalid
    )
    if (invalid) Hint(stringResource(R.string.rec_interval_error), error = true)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MonthPicker(selected: Set<Int>, dismiss: () -> Unit, done: (IntArray) -> Unit) {
    var current by rememberSaveable { mutableStateOf(selected.toIntArray()) }
    AlertDialog(onDismissRequest = dismiss, title = { Text(stringResource(R.string.rec_monthdays)) },
        text = {
            FlowRow(Modifier.verticalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                for (day in 1..31) FilterChip(selected = day in current, label = { Text(day.toString()) },
                    onClick = { current = current.toSet().toggle(day).toIntArray() })
            }
        },
        confirmButton = { TextButton(onClick = { done(current) }) { Text(stringResource(R.string.rec_continue)) } },
        dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.cancel)) } }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EndPicker(start: LocalDate, initial: LocalDate, dismiss: () -> Unit, select: (LocalDate) -> Unit) {
    val millis = 86_400_000L
    val allowed = remember(start) {
        object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis >= start.toEpochDay() * millis
        }
    }
    val state = rememberDatePickerState(initialSelectedDateMillis = maxOf(start, initial).toEpochDay() * millis,
        yearRange = start.year..9999, selectableDates = allowed)
    DatePickerDialog(onDismissRequest = dismiss,
        confirmButton = {
            TextButton(enabled = state.selectedDateMillis != null,
                onClick = { state.selectedDateMillis?.let { select(LocalDate.ofEpochDay(it / millis)) } }) {
                Text(stringResource(R.string.rec_continue))
            }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.cancel)) } }
    ) { DatePicker(state, title = null, headline = null) }
}
