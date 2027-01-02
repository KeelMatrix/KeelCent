package io.github.keelmatrix.keelcent.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.keelmatrix.keelcent.KeelViewModel
import io.github.keelmatrix.keelcent.R
import io.github.keelmatrix.keelcent.rates.RateRepository
import io.github.keelmatrix.keelcent.rates.RateSnapshot
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

internal data class RateLookup(val rates: RateSnapshot?, val loading: Boolean, val refresh: () -> Unit)

/** Keep the draft independent of the asynchronous result. No response writes to an amount field. */
@Composable
internal fun rateLookup(date: LocalDate, automatic: Boolean): RateLookup {
    val app = LocalContext.current.applicationContext
    val repository = remember(app) { RateRepository.get(app) }
    var rates by remember(date) { mutableStateOf<RateSnapshot?>(null) }
    var loading by remember(date) { mutableStateOf(true) }
    var refresh by remember(date) { mutableStateOf(false) }
    LaunchedEffect(date, automatic, refresh) {
        loading = true
        if (rates == null) rates = repository.snapshot(date, automatic = false)
        if (automatic || refresh) rates = repository.snapshot(date, automatic, force = refresh)
        loading = false
        refresh = false
    }
    return RateLookup(rates, loading) { refresh = true }
}

@Composable
internal fun ReferenceStatus(lookup: RateLookup) {
    val rates = lookup.rates
    val day = rates?.latest
    if (lookup.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (day != null) {
        val stamp = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT)
            .withLocale(appLocale()).withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(rates.fetchedAt))
        Text(stringResource(R.string.rate_snapshot, displayDate(day), stamp),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (!lookup.loading && (day == null || rates.refreshFailed)) {
        Text(stringResource(if (day == null) R.string.rate_missing else R.string.rate_cached),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
    }
    TextButton(onClick = lookup.refresh, enabled = !lookup.loading) {
        Icon(Icons.Rounded.Refresh, null, Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(stringResource(R.string.rate_refresh))
    }
}

@Composable
private fun intervalText(hours: Int) = if (hours == 0) stringResource(R.string.rate_manual_only)
    else stringResource(R.string.rate_frequency, hours)

@Composable
internal fun ExchangeRates(model: KeelViewModel) {
    val context = LocalContext.current
    var open by rememberSaveable(model.sessionKey) { mutableStateOf(false) }
    var interval by remember(model.sessionKey) { mutableIntStateOf(RateRepository.interval(context)) }
    Row(Modifier.fillMaxWidth().clickable { open = true }.padding(horizontal = 14.dp, vertical = 15.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.CurrencyExchange, null, tint = MaterialTheme.colorScheme.secondary,
            modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(12.dp))
        Text(stringResource(R.string.rate_title), Modifier.weight(1f), fontSize = 15.sp, fontWeight = FontWeight.Medium)
        Text(intervalText(interval), Modifier.widthIn(max = 126.dp).padding(start = 5.dp),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Icon(Icons.Rounded.ChevronRight, null, tint = MaterialTheme.colorScheme.outline)
    }
    if (!open) return
    val lookup = rateLookup(model.today, interval > 0)
    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(stringResource(R.string.rate_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.rate_intro))
                ReferenceStatus(lookup)
                HorizontalDivider()
                Text(stringResource(R.string.rate_automatic), style = MaterialTheme.typography.titleSmall)
                Column(Modifier.selectableGroup()) {
                    for (hours in listOf(6, 12, 24, 0)) {
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(
                            selected = interval == hours, role = Role.RadioButton,
                            onClick = {
                                RateRepository.configure(context, hours)
                                model.reconcileRates()
                                interval = hours
                            }), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = interval == hours, onClick = null)
                            Spacer(Modifier.width(12.dp))
                            Text(intervalText(hours))
                        }
                    }
                }
                Text(stringResource(R.string.rate_privacy), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            TextButton(onClick = { open = false }) { Text(stringResource(R.string.add_done)) }
        }
    )
}
