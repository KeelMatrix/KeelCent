package io.github.keelmatrix.keelcent.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.keelmatrix.keelcent.KeelViewModel
import io.github.keelmatrix.keelcent.R
import io.github.keelmatrix.keelcent.cloud.Right
import io.github.keelmatrix.keelcent.data.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow

@Composable
fun Onboarding(model: KeelViewModel, content: @Composable () -> Unit = {}) {
    var panel by rememberSaveable { mutableStateOf<Panel?>(null) }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 520.dp).fillMaxWidth()
            .imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 22.dp, vertical = 12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.AccountBalanceWallet, null, tint = MaterialTheme.colorScheme.secondary)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.app_name), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                IconButton(onClick = { panel = Panel.LANGUAGE }) {
                    Icon(Icons.Rounded.Translate, stringResource(R.string.language))
                }
                IconButton(onClick = { panel = Panel.APPEARANCE }) {
                    Icon(Icons.Rounded.Contrast, stringResource(R.string.appearance))
                }
            }
            content()
            Spacer(Modifier.height(20.dp))
            Text(stringResource(R.string.mg_welcome), style = MaterialTheme.typography.headlineMedium)
            ManagementHint(stringResource(R.string.mg_first_subtitle), Modifier.padding(top = 6.dp, bottom = 18.dp))
            ProfileForm(model) {}
            TextButton(onClick = { model.openFiles(restore = true) }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.files_restore))
            }
            DeletedProfiles(model)
        }
    }
    panel?.let { current ->
        ManagementSheet(current, close = { panel = null }) {
            ManagePreferences(current, model) { panel = null }
        }
    }
}

@Composable
internal fun ProfileForm(model: KeelViewModel, created: () -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    var unit by rememberSaveable { mutableStateOf(model.preferences.defaultUnit) }
    var customAccount by rememberSaveable { mutableStateOf<String?>(null) }
    val wallet = customAccount ?: stringResource(R.string.mg_wallet)
    var raw by rememberSaveable { mutableStateOf("") }
    var customUnit by rememberSaveable { mutableStateOf<MoneyUnit?>(null) }
    val accountUnit = customUnit ?: unit
    val opening = if (raw.isBlank()) 0L else accountUnit.parse(raw, signed = true)
    val duplicate = model.profiles.any { it.name.matchesInput(name) }
    val focus = LocalFocusManager.current

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ManagementName(name, R.string.mg_profile_name, duplicate, R.string.mg_profile_placeholder) { name = it }
        CurrencyPicker(R.string.mg_profile_currency, unit) {
            if (raw.isNotBlank()) customUnit = accountUnit
            unit = it
        }
        ManagementHint(stringResource(R.string.mg_currency_info))
        ManagementSection(R.string.mg_first_account)
        ManagementName(wallet, R.string.mg_account_name) { customAccount = it }
        CurrencyPicker(R.string.fx_account_unit, accountUnit) {
            if (accountUnit != it) raw = ""
            customUnit = it
        }
        OpeningField(accountUnit, raw, opening == null) { raw = it }
        Button(
            enabled = !model.busy && !duplicate && name.isNotBlank() && wallet.isNotBlank() && opening != null,
            onClick = {
                focus.clearFocus()
                model.create(name.trim(), unit, wallet.trim(), requireNotNull(opening), accountUnit)
                created()
            },
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 52.dp),
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary)
        ) { Text(stringResource(R.string.new_profile)) }
    }
}

internal fun LocalName.matchesInput(input: String): Boolean =
    input.isNotBlank() && (input.trim().equals(en, true) || input.trim().equals(ru, true))

@Composable
internal fun ManagementName(
    name: String,
    label: Int,
    duplicate: Boolean = false,
    hint: Int? = null,
    update: (String) -> Unit
) {
    OutlinedTextField(name, { if (it.length <= 36) update(it) }, Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp), singleLine = true, isError = duplicate,
        label = { Text(stringResource(label)) },
        placeholder = { hint?.let { Text(stringResource(it)) } },
        supportingText = if (duplicate) { { Text(stringResource(R.string.mg_already_exists)) } } else null)
}

@Composable
internal fun OpeningField(unit: MoneyUnit, raw: String, invalid: Boolean, update: (String) -> Unit) {
    // Keep the sign separate so a keypad without a minus key can enter debts.
    val negative = raw.startsWith('-')
    val magnitude = raw.removePrefix("-")
    OutlinedTextField(
        value = magnitude,
        onValueChange = {
            if (it.length <= 24) update(if (negative && it.isNotEmpty() && !it.startsWith('-')) "-$it" else it)
        },
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        singleLine = true,
        isError = invalid,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        label = { Text(stringResource(R.string.opening)) },
        placeholder = { Text("0") },
        prefix = if (negative) { { Text("−") } } else null,
        suffix = { Text(unit.name) },
        trailingIcon = {
            IconButton(onClick = { update(if (negative) magnitude else "-$magnitude") }) {
                Icon(Icons.Rounded.Exposure, stringResource(R.string.mg_sign))
            }
        },
        supportingText = if (invalid) {
            { Text(stringResource(R.string.mg_bad_amount, unit.name)) }
        } else null
    )
}

@Composable
internal fun ManageCurrency(model: KeelViewModel) {
    val profile = model.active
    val prefs = model.preferences
    Spacer(Modifier.height(8.dp))
    val canEdit = Right.SETTINGS in profile.rights
    CurrencyPicker(R.string.mg_profile_currency, profile.unit, canEdit && !model.busy) {
        if (canEdit && profile.unit != it) model.currency(it)
    }
    ManagementHint(
        stringResource(R.string.mg_currency_info),
        Modifier.padding(top = 6.dp, bottom = 20.dp)
    )
    CurrencyPicker(R.string.mg_default_currency, prefs.defaultUnit) {
        model.prefer(prefs.copy(defaultUnit = it))
    }
    ManagementHint(stringResource(R.string.mg_default_info), Modifier.padding(top = 6.dp))
}

@Composable
internal fun <T> ManagementPicker(
    label: Int,
    labels: Map<T, String>,
    current: T,
    enabled: Boolean = true,
    select: (T) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    Box(Modifier.fillMaxWidth()) {
        Surface(
            onClick = { focus.clearFocus(); expanded = true },
            modifier = Modifier.fillMaxWidth(),
            enabled = enabled,
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(label), style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(labels.getValue(current), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Icon(if (enabled) Icons.Rounded.KeyboardArrowDown else Icons.Rounded.Lock, null)
            }
        }
        DropdownMenu(expanded, { expanded = false }, modifier = Modifier.heightIn(max = 328.dp)) {
            labels.forEach { (value, title) ->
                DropdownMenuItem(
                    text = { Text(title) },
                    onClick = { select(value); expanded = false },
                    trailingIcon = if (current == value) { { Icon(Icons.Rounded.Check, null) } } else null
                )
            }
        }
    }
}
