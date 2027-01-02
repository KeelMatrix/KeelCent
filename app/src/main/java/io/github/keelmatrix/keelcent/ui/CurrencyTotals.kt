package io.github.keelmatrix.keelcent.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import io.github.keelmatrix.keelcent.R
import io.github.keelmatrix.keelcent.rates.RateRepository
import io.github.keelmatrix.keelcent.rates.forReport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import io.github.keelmatrix.keelcent.data.*

@Composable
internal fun TotalsPicker(profile: Profile, unit: MoneyUnit, separate: Boolean, choose: (MoneyUnit?) -> Unit) {
    val units = remember(profile, unit) {
        buildSet {
            add(profile.unit)
            add(unit)
            profile.accounts.forEach { add(it.unit) }
            profile.entries.forEach { if (it.kind != Kind.TRANSFER) add(it.unit) }
        }
    }
    if (units.size == 1 && !separate) return
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(separate, { choose(null) }, { Text(stringResource(R.string.fx_separate)) })
        units.forEach { code ->
            FilterChip(!separate && unit == code, { choose(code) }, { Text(code.name) })
        }
    }
}

@Composable
internal fun CurrencyFlows(flows: Map<MoneyUnit, CashFlow>, drill: (HistoryFilter) -> Unit) {
    for ((unit, flow) in flows) {
        ReportCard {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { drill(flow.net.filter) },
                verticalAlignment = Alignment.CenterVertically) {
                Text(unit.name, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.width(10.dp))
                Fitted(money(flow.net.known, unit), MaterialTheme.typography.titleLarge,
                    Modifier.weight(1f))
                DrillArrow()
            }
            for ((kind, measure) in listOf(Kind.INCOME to flow.income, Kind.EXPENSE to flow.expenses)) {
                if (measure.count == 0) continue
                Row(Modifier.fillMaxWidth().clickable { drill(measure.filter) }.heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(kind.label(), Modifier.weight(1f))
                    Fitted(money(measure.known, unit), MaterialTheme.typography.titleMedium.copy(color = kind.color()),
                        Modifier.weight(1.5f))
                    DrillArrow()
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

/** A display-only snapshot. Always return to the actual ledger on a change of audience or query. */
@Composable
internal fun Profile.displayRates(unit: MoneyUnit, spans: List<DateSpan>, enabled: Boolean): Profile {
    if (!enabled || LocalPrivacyMask.current || deleted) return this
    val app = LocalContext.current.applicationContext
    var display by remember(this, unit, spans) { mutableStateOf(this) }
    LaunchedEffect(this, unit, spans) {
        val rates = RateRepository.get(app)
        display = withContext(Dispatchers.Default) {
            var online = RateRepository.enabled(app)
            forReport(unit, spans) { day ->
                val table = rates.weekSnapshot(day, online)
                if (table == null || table.refreshFailed) online = false
                table
            }
        }
    }
    return display
}
