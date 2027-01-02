package io.github.keelmatrix.keelcent.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.keelmatrix.keelcent.KeelViewModel
import io.github.keelmatrix.keelcent.cloud.Right
import io.github.keelmatrix.keelcent.R
import io.github.keelmatrix.keelcent.data.*
import io.github.keelmatrix.keelcent.rates.RateRepository
import io.github.keelmatrix.keelcent.rates.missingTargets
import io.github.keelmatrix.keelcent.rates.priced
import java.text.DecimalFormatSymbols
import java.text.NumberFormat
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private enum class EntryPicker { CATEGORY, SOURCE, DESTINATION, DATE, MEMBER, NOTE, UNIT, CONVERSION, REVIEW, NEW_CATEGORY, NEW_ACCOUNT, NO_ACCOUNT, FOREIGN_UNIT }

// Keep a trailing separator and decimal zeroes in the draft until Save.
internal fun appendAmountKey(current: String, key: Char, unit: MoneyUnit): String = when {
    key == '.' -> if (unit.scale == 0 || '.' in current) current else current.ifEmpty { "0" } + key
    key !in '0'..'9' -> current
    current == "0" -> key.toString()
    '.' in current -> if (current.substringAfter('.').length < unit.scale) current + key else current
    current.length < 12 -> current + key
    else -> current
}

internal fun entryMinorUnits(input: String, unit: MoneyUnit): Long =
    unit.parse(input.removeSuffix(".")) ?: 0L

internal fun Profile.defaultEntryAccountId(
    currency: MoneyUnit = unit, preferred: String? = null, fallback: Boolean = true
): String? {
    val candidates = activeAccounts.filter { it.unit == currency }.ifEmpty {
        if (fallback) activeAccounts else emptyList()
    }
    if (preferred != null && candidates.any { it.id == preferred }) return preferred
    if (candidates.size <= 1) return candidates.firstOrNull()?.id
    val ids = candidates.mapTo(hashSetOf()) { it.id }
    // Entries are newest first. Room insertion order can differ between the owner and participants.
    return entries.firstOrNull {
        it.accountId in ids && when {
            recordedHere != null -> it.id in recordedHere
            viewerKey.startsWith("user:") -> creatorId(it) == viewerKey.removePrefix("user:")
            else -> true
        }
    }?.accountId ?: ids.minOrNull()
}

@Composable
fun AddTransaction(
    profile: Profile,
    today: LocalDate,
    favorites: List<Category>,
    onClose: () -> Unit,
    initial: Entry? = null,
    duplicate: Boolean = false,
    template: Boolean = false,
    model: KeelViewModel? = null,
    onSave: (Entry) -> Unit,
) {
    val editing = initial?.takeUnless { duplicate }
    val accounts = profile.activeAccounts
    val members = profile.activeMembers
    val categories = profile.activeCategories
    var kind by rememberSaveable { mutableStateOf(initial?.kind ?: Kind.EXPENSE) }
    var unit by rememberSaveable { mutableStateOf(initial?.unit ?: profile.unit) }
    var raw by rememberSaveable { mutableStateOf(initial?.let { it.unit.decimal(it.amount) }.orEmpty()) }
    var conversions by rememberSaveable {
        val draft = ConversionDraft.forEdit(initial, duplicate)
        mutableStateOf(if (template) draft.withoutEstimates() else draft)
    }
    val editRevision by rememberSaveable { mutableStateOf(editing?.revision) }
    val stale = editRevision != editing?.revision
    var note by rememberSaveable { mutableStateOf(initial?.note?.en.orEmpty()) }
    var date by rememberSaveable { mutableStateOf(editing?.date ?: today) }
    var time by rememberSaveable {
        mutableStateOf(editing?.time ?: LocalTime.now().withSecond(0).withNano(0))
    }
    val zone = rememberSaveable { editing?.zone ?: ZoneId.systemDefault().id }
    var member by rememberSaveable { mutableStateOf(initial?.memberId ?: members.firstOrNull { it.id == profile.payerId }?.id ?: members.firstOrNull()?.id) }
    var from by rememberSaveable { mutableStateOf(initial?.accountId ?: profile.defaultEntryAccountId(preferred = model?.preferredAccount(profile.unit))) }
    var to by rememberSaveable {
        mutableStateOf(initial?.toAccountId ?: accounts.firstOrNull { it.id != from }?.id)
    }
    var picker by rememberSaveable { mutableStateOf<EntryPicker?>(null) }
    val dismiss = { picker = null }
    fun switchUnit(next: MoneyUnit) {
        if (unit == next) return
        unit = next
        conversions = conversions.reset()
        // Preserve every typed digit. Extra trailing zeroes are safe to remove.
        if ('.' in raw && raw.substringAfter('.').length > unit.scale) {
            raw = raw.trimEnd('0').removeSuffix(".")
        }
        if (unit.scale == 0) raw = raw.removeSuffix(".")
    }
    fun useAccount(id: String) {
        if (id == to) to = from?.takeUnless { it == id } ?: accounts.firstOrNull { it.id != id }?.id
        from = id
    }
    val amount = entryMinorUnits(raw, unit)
    val invalidScale = raw.isNotBlank() && unit.parse(raw.removeSuffix(".")) == null
    val transfer = kind == Kind.TRANSFER
    val source = profile.accounts.find { it.id == from }
    val destination = profile.accounts.find { it.id == to }
    val person = profile.members.find { it.id == member }
    val memberTitle = stringResource(when (kind) {
        Kind.EXPENSE -> R.string.add_payer
        Kind.INCOME -> R.string.add_recipient
        Kind.TRANSFER -> R.string.add_member
    })
    val options = categories.filter { it.kind == kind }
    val starred = favorites.filter { it in options }
    val recent = remember(profile.entries, options) {
        if (options.isEmpty()) emptyList() else profile.entries.asSequence()
            .map { it.category }.filter { it in options }.distinct().take(4).toList()
    }
    var chosen by rememberSaveable(kind) {
        mutableStateOf(initial?.takeIf { it.kind == kind }?.category?.id
            ?: (starred.firstOrNull() ?: recent.firstOrNull() ?: options.firstOrNull())?.id)
    }
    val category = if (transfer) Category.TRANSFER else profile.categories.find { it.id == chosen }
    val targets = conversionTargets(
        unit, kind, source?.unit, destination?.unit, profile.unit,
        null, conversions.inputs.keys, category?.let { profile.budgetTargets(it, date) }.orEmpty()
    )
    val lookup = if (targets.isNotEmpty() && !template && amount > 0L) {
        val missing = targets.keys.any { it !in conversions.inputs }
        rateLookup(date, missing && RateRepository.enabled(LocalContext.current))
    } else null
    val swap = {
        val old = from
        from = to
        to = old
        conversions = conversions.reset()
    }
    // Editing a historical entry may preserve archived references, never introduce them.
    val sourceValid = source != null && (source in accounts || source.id == editing?.accountId)
    val targetValid = !transfer || destination != null && destination != source &&
        (destination in accounts || destination.id == editing?.toAccountId)
    val payerValid = person != null && (person in members || person.id == editing?.memberId)
    val categoryValid = transfer || category != null && category.kind == kind &&
        (category in options || category.id == editing?.category?.id)
    val valid = sourceValid && targetValid && payerValid && categoryValid && !stale
    fun submit(draft: ConversionDraft) {
        if (amount > 0L && valid && category != null) {
            val entry = Entry(
                id = if (template) "" else editing?.id.orEmpty(), kind = kind, amount = amount, category = category,
                accountId = source.id, toAccountId = if (transfer) destination?.id else null,
                memberId = person.id, date = date, note = LocalName(note.trim()),
                time = time, zone = zone, revision = if (template) 0L else editRevision ?: 0L,
                unit = unit, quotes = draft.quotes(amount, unit),
            )
            onSave(if (template || transfer) entry else entry.priced(entry.missingTargets(profile), lookup?.rates))
        }
    }
    val missing = stringResource(R.string.tx_choose)
    val title = when {
        template -> R.string.rec_template
        duplicate -> R.string.tx_duplicate_title
        editing != null -> R.string.tx_edit_title
        else -> R.string.add_title
    }
    val availableTransfer = accounts.size >= 2 || initial?.kind == Kind.TRANSFER
    val shortDate = DateTimeFormatter.ofPattern(
        if (date.year == today.year) "dd MMM" else "dd.MM.yy", appLocale()
    )
    val clock = DateTimeFormatter.ofPattern("HH:mm", appLocale())

    BoxWithConstraints(Modifier.fillMaxSize().imePadding(), contentAlignment = Alignment.TopCenter) {
        val split = maxWidth >= 640.dp && maxWidth > maxHeight
        val tiny = !split && maxHeight < 480.dp
        val compact = maxHeight < 760.dp
        // Reserve space for both detail rows before expanding the keypad.
        val reserve = when {
            targets.isNotEmpty() && !transfer -> 570.dp
            compact -> 502.dp
            else -> 546.dp
        }
        val keyHeight = ((maxHeight - reserve) / 4).coerceIn(48.dp, 58.dp)
        val form: @Composable (Modifier) -> Unit = { modifier ->
            val content = if (tiny) modifier else modifier.verticalScroll(rememberScrollState())
            Column(content.padding(horizontal = 20.dp)) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = if (compact) 52.dp else 66.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(title), style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold)
                        Text(profile.name.localized(), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(onClick = onClose) {
                        Icon(Icons.Rounded.Close, stringResource(R.string.add_close))
                    }
                }
                KindSwitch(kind, availableTransfer, template) { next ->
                    if (next != kind) {
                        kind = next
                        conversions = conversions.reset()
                    }
                }
                EntryAmount(raw, unit, compact || targets.isNotEmpty()) { picker = EntryPicker.UNIT }
                if (targets.isNotEmpty()) {
                    ConversionButton(amount, unit, targets.keys, conversions, lookup, !transfer && !template) { picker = EntryPicker.CONVERSION }
                }
                if (transfer) {
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Field(Modifier.weight(1f), Icons.Rounded.AccountBalanceWallet,
                            accountTitle(R.string.add_from, source), source?.name?.localized() ?: missing) { picker = EntryPicker.SOURCE }
                        IconButton(onClick = swap, enabled = source in accounts && destination in accounts) {
                            Icon(Icons.Rounded.SwapHoriz, stringResource(R.string.add_swap),
                                tint = MaterialTheme.colorScheme.primary)
                        }
                        Field(Modifier.weight(1f), Icons.Rounded.AccountBalanceWallet,
                            accountTitle(R.string.add_to, destination), destination?.name?.localized() ?: missing) { picker = EntryPicker.DESTINATION }
                    }
                } else if (category != null && categoryValid) {
                    CategoryShortcuts(starred, recent, options.ifEmpty { listOf(category) }, category,
                        onCreate = if (model != null && Right.CATEGORIES in profile.rights)
                            ({ picker = EntryPicker.NEW_CATEGORY }) else null,
                        onSelect = { chosen = it.id }, onShowAll = { picker = EntryPicker.CATEGORY })
                } else {
                    Field(Modifier.fillMaxWidth(), Icons.Rounded.GridView,
                        stringResource(R.string.add_category), missing) { picker = EntryPicker.CATEGORY }
                }
                if (invalidScale) Text(stringResource(R.string.fx_precision, unit.name, unit.scale),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                if (!valid || !template && !availableTransfer) {
                    val hint = when {
                        stale -> R.string.fx_stale
                        !sourceValid || !targetValid -> R.string.tx_accounts_required
                        !payerValid -> R.string.tx_payer_required
                        !categoryValid -> R.string.tx_category_required
                        else -> R.string.tx_transfer_required
                    }
                    Text(stringResource(hint), style = MaterialTheme.typography.bodySmall,
                        color = if (valid) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
                }
                Spacer(Modifier.height(if (compact) 6.dp else 14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!transfer) {
                        Field(Modifier.weight(1f), Icons.Rounded.AccountBalanceWallet,
                            accountTitle(R.string.add_account, source), source?.name?.localized() ?: missing) { picker = EntryPicker.SOURCE }
                    }
                    Field(Modifier.weight(1f), Icons.Rounded.CalendarToday,
                        stringResource(R.string.tx_date_time), "${date.format(shortDate)} · ${time.format(clock)}") { picker = EntryPicker.DATE }
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Field(Modifier.weight(1f), Icons.Rounded.Person, memberTitle, person?.name?.localized() ?: missing) {
                        picker = EntryPicker.MEMBER
                    }
                    Field(Modifier.weight(1f), Icons.Rounded.Edit, stringResource(R.string.add_note),
                        note.ifBlank { stringResource(R.string.add_optional) }) { picker = EntryPicker.NOTE }
                }
                Spacer(Modifier.height(12.dp))
            }
        }
        val keypad: @Composable (Modifier) -> Unit = { modifier ->
            AmountPad(modifier, raw, amount, unit, keyHeight, valid, template,
                onEdit = {
                    if (entryMinorUnits(it, unit) != amount) conversions = conversions.reset()
                    raw = it
                },
                onSave = {
                    if (transfer && targets.keys.any { it !in conversions.inputs }) picker = EntryPicker.REVIEW
                    else submit(conversions)
                })
        }
        if (split) {
            Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                form(Modifier.weight(1.2f).fillMaxHeight())
                keypad(Modifier.weight(1f).verticalScroll(rememberScrollState()))
            }
        } else {
            val scroll = if (tiny) Modifier.verticalScroll(rememberScrollState()) else Modifier
            Column(Modifier.widthIn(max = 560.dp).fillMaxSize().then(scroll),
                horizontalAlignment = Alignment.CenterHorizontally) {
                form(if (tiny) Modifier else Modifier.weight(1f))
                keypad(Modifier.fillMaxWidth())
            }
        }
    }

    when (picker) {
        EntryPicker.UNIT, EntryPicker.FOREIGN_UNIT -> {
            val independent = picker == EntryPicker.FOREIGN_UNIT || transfer
            CurrencySheet(unit, dismiss) { next ->
                switchUnit(next)
                if (!independent && source?.unit != next) {
                    val match = profile.defaultEntryAccountId(next, model?.preferredAccount(next), fallback = false)
                    if (match != null) useAccount(match)
                    else picker = EntryPicker.NO_ACCOUNT
                }
            }
        }
        EntryPicker.NO_ACCOUNT -> AlertDialog(
            onDismissRequest = dismiss,
            title = { Text(stringResource(R.string.fx_no_account, unit.name)) },
            text = { Text(stringResource(R.string.fx_keep_account, source?.name?.localized().orEmpty(),
                source?.unit?.name.orEmpty())) },
            confirmButton = {
                TextButton(onClick = dismiss) { Text(stringResource(R.string.fx_use_account)) }
            },
            dismissButton = {
                if (model != null && Right.ACCOUNTS in profile.rights)
                    TextButton(onClick = { picker = EntryPicker.NEW_ACCOUNT }) { Text(stringResource(R.string.new_account)) }
            }
        )
        EntryPicker.NEW_ACCOUNT -> if (model != null && Right.ACCOUNTS in profile.rights) {
            var currency by rememberSaveable { mutableStateOf(unit) }
            RecordEditor(
                title = R.string.new_account, label = R.string.mg_account_name, initialName = "",
                duplicate = { name -> profile.accounts.any { it.name.matchesInput(name) } },
                unit = currency, chooseUnit = { currency = it }, busy = model.busy, close = dismiss,
                save = { name, opening ->
                    model.change(Change.Wallet(null, name, opening, currency), profile) {
                        model.active.activeAccounts.singleOrNull {
                            it.name.en == name && it.unit == currency
                        }?.let {
                            useAccount(it.id)
                            switchUnit(it.unit)
                        }
                    }
                }
            )
        }
        EntryPicker.NEW_CATEGORY -> if (model != null && Right.CATEGORIES in profile.rights)
            CategoryEditor(model, null, fixedKind = kind, onCreated = { chosen = it.id }, close = dismiss)
        EntryPicker.CONVERSION, EntryPicker.REVIEW -> {
            val saving = picker == EntryPicker.REVIEW
            ConversionDialog(amount, unit, targets, conversions, saving, dismiss, lookup, template, !transfer) { next ->
                conversions = next
                dismiss()
                if (saving) submit(next)
            }
        }
        EntryPicker.CATEGORY -> ChoiceSheet(stringResource(R.string.add_categories),
            options, category, { it.transactionLabel(profile) }, dismiss, { chosen = it.id }, actions = {
                if (model != null && Right.CATEGORIES in profile.rights) {
                    ManagementAction(R.string.mg_new_category, Icons.Rounded.Add, !model.busy) {
                        picker = EntryPicker.NEW_CATEGORY
                    }
                } else ManagementHint(stringResource(R.string.fx_category_permission))
            }) { CategoryBadge(it) }
        EntryPicker.SOURCE, EntryPicker.DESTINATION -> {
            val selectingFrom = picker == EntryPicker.SOURCE
            val accountTitle = when {
                !transfer -> R.string.add_account
                selectingFrom -> R.string.add_from
                else -> R.string.add_to
            }
            ChoiceSheet(stringResource(accountTitle), accounts,
                if (selectingFrom) source else destination,
                { it.name.localized() + " · " + it.unit.name }, dismiss, { account ->
                    val previousFrom = from
                    val previousTo = to
                    when {
                        selectingFrom && account.id == to -> {
                            to = source?.takeIf { it in accounts }?.id
                                ?: accounts.firstOrNull { it.id != account.id }?.id
                            from = account.id
                        }
                        !selectingFrom && account.id == from -> {
                            from = destination?.takeIf { it in accounts }?.id
                                ?: accounts.firstOrNull { it.id != account.id }?.id
                            to = account.id
                        }
                        selectingFrom -> from = account.id
                        else -> to = account.id
                    }
                    if (transfer && (from != previousFrom || to != previousTo)) conversions = conversions.reset()
                    if (!transfer) switchUnit(account.unit)
                }, detail = { accountSummary(profile, it) }, actions = {
                    if (!transfer) {
                        if (model != null && Right.ACCOUNTS in profile.rights)
                            ManagementAction(R.string.new_account, Icons.Rounded.Add, !model.busy) {
                                picker = EntryPicker.NEW_ACCOUNT
                            }
                        ManagementAction(R.string.fx_independent, Icons.Rounded.CurrencyExchange, true) {
                            picker = EntryPicker.FOREIGN_UNIT
                        }
                    }
                })
        }
        EntryPicker.MEMBER -> ChoiceSheet(memberTitle, members,
            person, { it.name.localized() }, dismiss, { member = it.id }) {
            MemberAvatar(it)
        }
        EntryPicker.DATE -> EntryDatePicker(date, time, zone,
            if (template) LocalDate.of(9999, 12, 31) else today, dismiss) { newDate, newTime ->
            if (date != newDate) conversions = conversions.withoutEstimates()
            date = newDate
            time = newTime
        }
        EntryPicker.NOTE -> NoteDialog(note, dismiss) { note = it }
        null -> Unit
    }
}

@Composable
private fun KindSwitch(selected: Kind, allowTransfer: Boolean, template: Boolean, onChange: (Kind) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().selectableGroup()
        .background(colors.surfaceContainerLow, RoundedCornerShape(16.dp)).padding(3.dp)) {
        Kind.entries.filterNot { template && it == Kind.TRANSFER }.forEach { kind ->
            val active = kind == selected
            val enabled = kind != Kind.TRANSFER || allowTransfer
            val fill by animateColorAsState(
                if (active) colors.surface else colors.surfaceContainerLow,
                tween(140), label = "transaction type"
            )
            Box(Modifier.weight(1f).clip(RoundedCornerShape(13.dp))
                .background(fill)
                .selectable(active, enabled = enabled, role = Role.Tab, onClick = { onChange(kind) })
                .heightIn(min = 48.dp).padding(horizontal = 2.dp),
                contentAlignment = Alignment.Center) {
                Text(kind.label(), color = when {
                    active -> kind.color()
                    enabled -> colors.onSurfaceVariant
                    else -> colors.onSurfaceVariant.copy(alpha = 0.42f)
                },
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                    style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
private fun accountTitle(label: Int, account: Account?): String =
    stringResource(label) + if (account == null) "" else " · ${account.unit.name}"

@Composable
private fun EntryAmount(raw: String, unit: MoneyUnit, compact: Boolean, choose: () -> Unit) {
    val locale = appLocale()
    val number = remember(raw, locale) {
        val whole = NumberFormat.getIntegerInstance(locale).format(raw.substringBefore('.').toLongOrNull() ?: 0L)
        if ('.' in raw) whole + DecimalFormatSymbols.getInstance(locale).decimalSeparator +
            raw.substringAfter('.') else whole
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = if (compact) 60.dp else 90.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(onClick = choose, contentPadding = PaddingValues(horizontal = 8.dp)) {
            Text(unit.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.secondary)
            Icon(Icons.Rounded.KeyboardArrowDown, stringResource(R.string.fx_transaction_unit),
                tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(4.dp))
        BasicText(text = number, modifier = Modifier.weight(1f, fill = false),
            style = MaterialTheme.typography.displayMedium.copy(
                color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold,
                fontFeatureSettings = "tnum"),
            autoSize = TextAutoSize.StepBased(16.sp, 46.sp), maxLines = 1)
    }
}

@Composable
private fun CategoryShortcuts(
    favorites: List<Category>,
    recent: List<Category>,
    options: List<Category>,
    selected: Category,
    onSelect: (Category) -> Unit,
    onShowAll: () -> Unit,
    onCreate: (() -> Unit)?,
) {
    var showRecent by rememberSaveable(options.first()) { mutableStateOf(favorites.isEmpty()) }
    val colors = MaterialTheme.colorScheme
    val simple = options.size <= 2 || (favorites.isEmpty() && recent.isEmpty())
    val shortcuts = when {
        simple -> options
        showRecent -> recent
        else -> favorites
    }
    // A pick from the full list remains visible even if it is outside the quick picks.
    val visible = if (selected in shortcuts.take(4)) shortcuts else listOf(selected) + (shortcuts - selected)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (simple) {
            Text(stringResource(R.string.add_category), style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold)
        } else {
            listOf(false, true).forEach { isRecent ->
                if ((if (isRecent) recent else favorites).isEmpty()) return@forEach
                val active = isRecent == showRecent
                Text(
                    stringResource(if (isRecent) R.string.add_recent else R.string.add_favorites),
                    modifier = Modifier.selectable(active, role = Role.Tab, onClick = { showRecent = isRecent })
                        .padding(end = 14.dp, top = 14.dp, bottom = 14.dp),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                    color = if (active) colors.onSurface else colors.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.weight(1f))
        if (onCreate != null) IconButton(onClick = onCreate) {
            Icon(Icons.Rounded.Add, stringResource(R.string.mg_new_category), tint = colors.primary)
        }
        IconButton(onClick = onShowAll) {
            Icon(Icons.Rounded.GridView, stringResource(R.string.add_categories), tint = colors.primary)
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val count = minOf(visible.size, 4)
        val cell = (maxWidth - 6.dp * (count - 1) - if (visible.size > count) 20.dp else 0.dp) / count
        val scroll = key(showRecent, options.first()) { rememberScrollState() }
        Row(Modifier.selectableGroup().horizontalScroll(scroll), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            visible.forEach { category ->
                val active = category == selected
                Column(
                    Modifier.width(cell).clip(RoundedCornerShape(14.dp))
                        .background(if (active) colors.primaryContainer else colors.background)
                        .selectable(active, role = Role.RadioButton, onClick = { onSelect(category) })
                        .padding(vertical = 6.dp, horizontal = 2.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    CategoryBadge(category, 32.dp)
                    Spacer(Modifier.height(4.dp))
                    val fullName = category.label()
                    val label = if (category.name.en != category.name.ru && fullName == stringResource(R.string.dining) &&
                        appLocale().language == "ru") stringResource(R.string.dining_short) else fullName
                    Fitted(label, MaterialTheme.typography.labelMedium.copy(
                        color = if (active) colors.onPrimaryContainer else colors.onSurfaceVariant,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium
                    ), min = 10)
                }
            }
        }
    }
}

@Composable
private fun Field(modifier: Modifier, icon: ImageVector, label: String, value: String, click: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier.clip(RoundedCornerShape(14.dp)).background(colors.surface)
            .clickable(role = Role.Button, onClick = click)
            .heightIn(min = 56.dp).padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(icon, null, Modifier.size(19.dp), tint = colors.onSurfaceVariant)
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium,
                color = colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun AmountPad(
    modifier: Modifier,
    raw: String,
    amount: Long,
    unit: MoneyUnit,
    rowHeight: Dp,
    valid: Boolean,
    template: Boolean,
    onEdit: (String) -> Unit,
    onSave: () -> Unit,
) {
    val locale = appLocale()
    val separator = remember(locale) { DecimalFormatSymbols.getInstance(locale).decimalSeparator.toString() }
    val colors = MaterialTheme.colorScheme
    val decimalName = stringResource(R.string.add_decimal)
    val clearLabel = stringResource(R.string.add_clear)
    Column(
        modifier.background(colors.surface, RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
            .padding(horizontal = 20.dp, vertical = 10.dp),
    ) {
        listOf("123", "456", "789", ".0x").forEach { digits ->
            Row(Modifier.fillMaxWidth()) {
                digits.forEach { key ->
                    val button = Modifier.weight(1f).heightIn(min = rowHeight).clip(RoundedCornerShape(16.dp))
                    if (key == 'x') {
                        Box(button.combinedClickable(
                            role = Role.Button,
                            onClick = { onEdit(raw.dropLast(1)) },
                            onLongClickLabel = clearLabel,
                            onLongClick = { onEdit("") },
                        ), contentAlignment = Alignment.Center) {
                            Icon(Icons.AutoMirrored.Rounded.Backspace, stringResource(R.string.add_backspace))
                        }
                    } else {
                        if (unit.scale == 0 && key == '.') {
                            Spacer(button)
                        } else Box(button.clickable(role = Role.Button) { onEdit(appendAmountKey(raw, key, unit)) }
                            .semantics { if (key == '.') contentDescription = decimalName },
                            contentAlignment = Alignment.Center) {
                            Text(if (key == '.') separator else key.toString(),
                                style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Button(onClick = onSave, enabled = valid && amount > 0, shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
            Text(if (template) stringResource(R.string.rec_continue)
                else if (amount > 0) stringResource(R.string.add_save_amount, money(amount, unit))
                else stringResource(R.string.add_save), fontWeight = FontWeight.Bold)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T : Any> ChoiceSheet(
    title: String,
    choices: List<T>,
    selected: T?,
    label: @Composable (T) -> String,
    dismiss: () -> Unit,
    onSelect: (T) -> Unit,
    detail: (@Composable (T) -> String)? = null,
    actions: @Composable () -> Unit = {},
    leading: (@Composable (T) -> Unit)? = null,
) {
    ModalBottomSheet(onDismissRequest = dismiss, containerColor = MaterialTheme.colorScheme.surface,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Text(title, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        actions()
        LazyColumn(Modifier.selectableGroup(), contentPadding = PaddingValues(bottom = 16.dp)) {
            items(choices) { item ->
                Row(Modifier.fillMaxWidth().selectable(item == selected, role = Role.RadioButton) {
                    onSelect(item)
                    dismiss()
                }.heightIn(min = 56.dp).padding(horizontal = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    leading?.invoke(item)
                    Column(Modifier.weight(1f)) {
                        Text(label(item))
                        if (detail != null) Text(detail(item), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (selected == item) Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

private const val MILLIS_PER_DAY = 86_400_000L

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EntryDatePicker(
    date: LocalDate,
    time: LocalTime,
    zone: String,
    today: LocalDate,
    dismiss: () -> Unit,
    update: (LocalDate, LocalTime) -> Unit,
) {
    // The Material calendar stores UTC midnight. Interpret the selected day in the entry's zone.
    val valid = remember(today, date) {
        object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) =
                utcTimeMillis <= maxOf(today, date).toEpochDay() * MILLIS_PER_DAY
        }
    }
    val state = rememberDatePickerState(initialSelectedDateMillis = date.toEpochDay() * MILLIS_PER_DAY,
        yearRange = 1900..maxOf(today.year, date.year), selectableDates = valid)
    val clock = rememberTimePickerState(time.hour, time.minute, is24Hour = true)
    var showTime by rememberSaveable { mutableStateOf(false) }
    val day = state.selectedDateMillis?.let { LocalDate.ofEpochDay(it / MILLIS_PER_DAY) }
    val selectedTime = LocalTime.of(clock.hour, clock.minute)
    val validTime = day != null && ZoneId.of(zone).rules.getValidOffsets(day.atTime(selectedTime)).isNotEmpty()
    DatePickerDialog(onDismissRequest = dismiss, confirmButton = {
        TextButton(enabled = validTime, onClick = {
            if (day != null) update(day, selectedTime)
            dismiss()
        }) { Text(stringResource(R.string.add_done)) }
    }, dismissButton = {
        TextButton(onClick = dismiss) { Text(stringResource(R.string.add_cancel)) }
    }) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(!showTime, { showTime = false }, {
                    Text(day?.let { displayDate(it) } ?: stringResource(R.string.add_date))
                }, leadingIcon = { Icon(Icons.Rounded.CalendarToday, null, Modifier.size(16.dp)) })
                FilterChip(showTime, { showTime = true }, {
                    Text(selectedTime.format(DateTimeFormatter.ofPattern("HH:mm", appLocale())))
                }, leadingIcon = { Icon(Icons.Rounded.Schedule, stringResource(R.string.tx_time), Modifier.size(16.dp)) })
            }
            if (!validTime && day != null) {
                Text(stringResource(R.string.tx_invalid_time), color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 20.dp))
            }
            if (showTime) {
                Text(zone, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(10.dp))
                TimePicker(clock, layoutType = TimePickerLayoutType.Vertical)
            } else {
                DatePicker(state, title = null, headline = null, showModeToggle = false)
            }
        }
    }
}

@Composable
private fun NoteDialog(note: String, dismiss: () -> Unit, update: (String) -> Unit) {
    var draft by rememberSaveable { mutableStateOf(note) }
    val focus = remember { FocusRequester() }
    val done = { update(draft.trim()); dismiss() }
    AlertDialog(onDismissRequest = dismiss, title = { Text(stringResource(R.string.add_note)) },
        text = {
            OutlinedTextField(value = draft, onValueChange = { draft = it.textPrefix(500) },
                modifier = Modifier.fillMaxWidth().focusRequester(focus), singleLine = true,
                placeholder = { Text(stringResource(R.string.add_optional)) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { done() }))
            LaunchedEffect(Unit) { focus.requestFocus() }
        },
        confirmButton = { TextButton(onClick = done) { Text(stringResource(R.string.add_done)) } },
        dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.add_cancel)) } })
}
