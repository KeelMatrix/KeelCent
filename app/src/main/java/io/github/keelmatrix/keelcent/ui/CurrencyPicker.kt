package io.github.keelmatrix.keelcent.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import io.github.keelmatrix.keelcent.R
import io.github.keelmatrix.keelcent.data.MoneyUnit
import java.util.Currency
import java.util.Locale

// The platform may predate an ISO currency. Never drop such codes from the list.
private fun displayName(unit: MoneyUnit, locale: Locale): String = try {
    Currency.getInstance(unit.name).getDisplayName(locale)
} catch (_: IllegalArgumentException) {
    unit.name
}

@Composable
private fun currencyName(unit: MoneyUnit, locale: Locale) = when (unit) {
    MoneyUnit.USD -> stringResource(R.string.currency_usd)
    MoneyUnit.KZT -> stringResource(R.string.currency_kzt)
    else -> remember(unit, locale) { displayName(unit, locale) }
}

@Composable
internal fun CurrencyPicker(label: Int, current: MoneyUnit, enabled: Boolean = true, select: (MoneyUnit) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val name = currencyName(current, appLocale())
    Surface(
        onClick = { focus.clearFocus(); open = true }, modifier = Modifier.fillMaxWidth(),
        enabled = enabled, shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(label), style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(if (name == current.name) name else "${current.name} · $name",
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(if (enabled) Icons.Rounded.KeyboardArrowDown else Icons.Rounded.Lock, null)
        }
    }
    if (open && enabled) CurrencySheet(current, { open = false }, select)
}

@Composable
internal fun CurrencySheet(current: MoneyUnit, dismiss: () -> Unit, select: (MoneyUnit) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val locale = appLocale()
    val matches = remember(current, query, locale) {
        val needle = query.trim()
        (listOf(current, MoneyUnit.USD, MoneyUnit.KZT) + MoneyUnit.entries.sortedBy { it.name })
            .distinct().filter {
                it.name.contains(needle, true) || displayName(it, locale).contains(needle, true)
            }.sortedByDescending { it.name.startsWith(needle, true) }
    }
    Dialog(onDismissRequest = dismiss) {
        Surface(shape = RoundedCornerShape(24.dp)) {
            Column(Modifier.fillMaxWidth().heightIn(max = 536.dp).padding(horizontal = 14.dp, vertical = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.mg_currency), modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.titleLarge)
                    IconButton(onClick = dismiss) { Icon(Icons.Rounded.Close, stringResource(R.string.close)) }
                }
                OutlinedTextField(query, { query = it }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp),
                    leadingIcon = { Icon(Icons.Rounded.Search, null) },
                    placeholder = { Text(stringResource(R.string.fx_search)) },
                    trailingIcon = if (query.isEmpty()) null else { {
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Rounded.Close, stringResource(R.string.fx_clear))
                        }
                    } })
                if (matches.isEmpty()) Text(stringResource(R.string.fx_no_matches), Modifier.padding(16.dp))
                key(query) {
                    LazyColumn(Modifier.weight(1f, fill = false).selectableGroup()) {
                        items(matches, key = { it.name }) { unit ->
                            Row(Modifier.fillMaxWidth().selectable(current == unit, role = Role.RadioButton) {
                                select(unit)
                                dismiss()
                            }.heightIn(min = 54.dp).padding(6.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Text(unit.name, modifier = Modifier.widthIn(min = 52.dp),
                                    color = MaterialTheme.colorScheme.secondary, fontWeight = FontWeight.Bold)
                                Text(currencyName(unit, locale), modifier = Modifier.weight(1f),
                                    style = MaterialTheme.typography.bodyMedium)
                                if (current == unit) Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.secondary)
                            }
                        }
                    }
                }
            }
        }
    }
}
