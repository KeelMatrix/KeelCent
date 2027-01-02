package io.github.keelmatrix.keelcent.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.keelmatrix.keelcent.R
import io.github.keelmatrix.keelcent.rates.RateRepository
import androidx.compose.ui.platform.LocalContext
import io.github.keelmatrix.keelcent.data.*
import java.io.Serializable
import java.time.LocalDate

/** One conversion can serve several roles. Each distinct currency needs its own explicit amount. */
internal fun conversionTargets(
    unit: MoneyUnit, kind: Kind, source: MoneyUnit?, destination: MoneyUnit?,
    reporting: MoneyUnit, budget: MoneyUnit?, historical: Set<MoneyUnit>,
    budgetTargets: Set<MoneyUnit> = emptySet()
): Map<MoneyUnit, List<Int>> {
    val roles = linkedMapOf<MoneyUnit, MutableList<Int>>()
    fun add(target: MoneyUnit?, title: Int) {
        if (target != null && target != unit) roles.getOrPut(target) { mutableListOf() }.add(title)
    }
    if (kind == Kind.TRANSFER) {
        add(source, R.string.fx_sent)
        add(destination, R.string.fx_received)
    } else {
        add(source, R.string.add_account)
        add(reporting, R.string.fx_reporting)
        if (kind == Kind.EXPENSE) {
            add(budget, R.string.fx_budget)
            budgetTargets.filter { it != budget }.forEach { add(it, R.string.fx_budget) }
        }
    }
    for (target in historical) if (target !in roles) add(target, R.string.fx_historical)
    return roles
}

internal fun Entry.targets(profile: Profile) = conversionTargets(
    unit, kind, profile.accounts.first { it.id == accountId }.unit,
    profile.accounts.find { it.id == toAccountId }?.unit, profile.unit,
    null, quotes.keys, if (kind == Kind.EXPENSE) profile.budgetTargets(category, date) else emptySet()
)

internal data class QuoteInput(
    val text: String = "", val byRate: Boolean = false, val effectiveDate: LocalDate? = null
) : Serializable {
    fun resolve(amount: Long, original: MoneyUnit, target: MoneyUnit): Quote? {
        if (amount <= 0 || target == original) return null
        if (!byRate) return target.parse(text)?.takeIf { it > 0 }?.let { Quote(it) }
        val quote = Quote.fromRate(amount, original, target, text) ?: return null
        return if (effectiveDate == null) quote else quote.copy(source = Quote.FRANKFURTER, effectiveDate = effectiveDate)
    }
}

/** Duplicate creates a new financial event. Never copy historical rates into its draft. */
internal data class ConversionDraft(
    val inputs: Map<MoneyUnit, QuoteInput> = emptyMap(),
    val cleared: Boolean = false
) : Serializable {
    companion object {
        fun forEdit(initial: Entry?, duplicate: Boolean): ConversionDraft {
            if (initial == null || initial.quotes.isEmpty()) return ConversionDraft()
            if (duplicate) return ConversionDraft(cleared = true)
            return ConversionDraft(initial.quotes.mapValues { (unit, quote) ->
                QuoteInput(quote.rate ?: unit.decimal(quote.amount), quote.rate != null, quote.effectiveDate)
            })
        }
    }

    fun reset(): ConversionDraft = ConversionDraft(cleared = cleared || inputs.isNotEmpty())

    fun withoutEstimates(): ConversionDraft {
        val keep = inputs.filterValues { it.effectiveDate == null }
        return ConversionDraft(keep, cleared || inputs.size != keep.size)
    }

    fun quotes(amount: Long, unit: MoneyUnit): Map<MoneyUnit, Quote> = inputs.mapValues { (target, input) ->
        requireNotNull(input.resolve(amount, unit, target))
    }
}

@Composable
internal fun ConversionButton(
    amount: Long, unit: MoneyUnit, targets: Set<MoneyUnit>, draft: ConversionDraft,
    lookup: RateLookup?, automatic: Boolean, onClick: () -> Unit
) {
    val locale = appLocale()
    val missing = targets.filterNot { it in draft.inputs }
    val label = when {
        amount <= 0 -> stringResource(R.string.fx_enter_amount)
        missing.isNotEmpty() && lookup?.rates == null ->
            stringResource(if (automatic) R.string.fx_automatic else R.string.fx_needed, missing.joinToString { it.name })
        missing.isNotEmpty() -> missing.joinToString("   ") { target ->
            val suggestion = lookup?.rates?.quote(amount, unit, target)
            if (suggestion != null) "≈ " + formatMoney(suggestion.amount, target, locale)
            else target.name + " …"
        }
        else -> draft.quotes(amount, unit).entries.joinToString("   ") { (target, quote) ->
            (if (quote.estimated) "≈ " else "") + formatMoney(quote.amount, target, locale)
        }
    }
    Surface(
        onClick = onClick, enabled = amount > 0, modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface
    ) {
        Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Rounded.CurrencyExchange, null, tint = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.size(20.dp))
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.secondary)
                if (draft.cleared) Text(stringResource(R.string.fx_reset), style = MaterialTheme.typography.bodySmall)
            }
            Icon(Icons.Rounded.ChevronRight, stringResource(R.string.fx_edit),
                tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun ConversionDialog(
    amount: Long, unit: MoneyUnit, targets: Map<MoneyUnit, List<Int>>, initial: ConversionDraft,
    saving: Boolean, dismiss: () -> Unit, lookup: RateLookup?, template: Boolean, automatic: Boolean, accept: (ConversionDraft) -> Unit
) {
    var draft by rememberSaveable { mutableStateOf(initial) }
    val unresolved = targets.keys.any { draft.inputs[it]?.text.isNullOrBlank() }
    val invalid = draft.inputs.any { (target, input) ->
        input.text.isNotBlank() && input.resolve(amount, unit, target) == null
    }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.fx_title, money(amount, unit))) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.fx_explain), style = MaterialTheme.typography.bodyMedium)
                if (lookup != null) ReferenceStatus(lookup)
                for ((target, roles) in targets) {
                    val input = draft.inputs[target] ?: QuoteInput()
                    val labels = roles.map { stringResource(it) }.joinToString(" · ")
                    key(target) {
                        val suggestion = lookup?.rates?.quote(amount, unit, target)
                        QuoteField(amount, unit, target, labels, input, suggestion, lookup) {
                            draft = ConversionDraft(draft.inputs + (target to it))
                        }
                    }
                }
                if (unresolved) Text(stringResource(when {
                    !automatic -> R.string.fx_incomplete
                    RateRepository.enabled(LocalContext.current) -> R.string.fx_historical_hint
                    else -> R.string.fx_optional
                }),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
            }
        },
        confirmButton = {
            TextButton(enabled = !invalid, onClick = {
                accept(ConversionDraft(draft.inputs.filterValues { it.text.isNotBlank() }))
            }) {
                Text(stringResource(when {
                    !saving -> R.string.add_done
                    template -> R.string.rec_continue
                    unresolved -> R.string.fx_save_pending
                    else -> R.string.save
                }))
            }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.add_cancel)) } }
    )
}

@Composable
private fun QuoteField(
    amount: Long, unit: MoneyUnit, target: MoneyUnit, label: String,
    input: QuoteInput, suggestion: Quote?, lookup: RateLookup?, update: (QuoteInput) -> Unit
) {
    val quote = input.resolve(amount, unit, target)
    val error = input.text.isNotBlank() && quote == null
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
        TextButton(onClick = { update(QuoteInput(byRate = !input.byRate)) }) {
            Text(stringResource(if (input.byRate) R.string.fx_use_amount else R.string.fx_use_rate))
        }
    }
    OutlinedTextField(
        value = input.text, onValueChange = {
            if (it.length <= 50) update(input.copy(text = it, effectiveDate = null))
        },
        singleLine = true, isError = error, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        label = { Text(if (input.byRate) stringResource(R.string.fx_per_unit, unit.name)
            else stringResource(R.string.fx_converted)) },
        suffix = { Text(target.name) },
        supportingText = when {
            error -> { { Text(stringResource(R.string.fx_invalid, target.name)) } }
            input.byRate && quote != null -> { { Text(money(quote.amount, target)) } }
            else -> null
        }
    )
    if (quote != null) {
        Text(quote.originLabel(), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    } else if (input.text.isBlank() && lookup != null) {
        if (suggestion?.effectiveDate != null) {
            OutlinedButton(onClick = {
                update(QuoteInput(requireNotNull(suggestion.rate), true, suggestion.effectiveDate))
            }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.rate_apply, money(suggestion.amount, target),
                    displayDate(suggestion.effectiveDate)))
            }
        } else if (!lookup.loading && lookup.rates?.latest != null) {
            Text(stringResource(R.string.rate_no_pair, target.name), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun Quote.originLabel() = when {
    effectiveDate != null -> stringResource(R.string.rate_saved_estimate, displayDate(effectiveDate))
    rate != null -> stringResource(R.string.rate_entered)
    else -> stringResource(R.string.rate_settlement)
}
