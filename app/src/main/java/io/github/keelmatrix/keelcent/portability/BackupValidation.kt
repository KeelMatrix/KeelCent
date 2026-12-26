package io.github.keelmatrix.keelcent.portability

import io.github.keelmatrix.keelcent.cloud.Fields
import io.github.keelmatrix.keelcent.cloud.fields
import io.github.keelmatrix.keelcent.data.*
import io.github.keelmatrix.keelcent.storage.*
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

private const val MAX_TIMESTAMP = 253402300799999L
internal val backupId = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")

/** The journal contains the same typed fields as an entry, without grants or receipt wrappers. */
internal fun Fields.entry(): EntryRow {
    val audit = Audit(getValue("createdAt") as Long, getValue("createdBy") as String,
        getValue("updatedAt") as Long, getValue("updatedBy") as String, getValue("revision") as Long,
        getValue("deletedAt") as Long?)
    val row = EntryRow(
        getValue("id") as String, getValue("profileId") as String, getValue("kind") as String,
        getValue("amount") as Long, getValue("currency") as String, getValue("categoryId") as String?,
        getValue("accountId") as String, getValue("toAccountId") as String?, getValue("payerId") as String,
        getValue("localDay") as Long, getValue("nanoOfDay") as Long, getValue("zone") as String,
        getValue("note") as String, audit, Math.toIntExact(getValue("scale") as Long),
        getValue("quotes") as String, get("scheduleId") as String?, get("scheduledDay") as Long?
    )
    require(row.fields() == this)
    return row
}

private fun Audit.validate(deletable: Boolean = false) {
    require(revision in 1 until Long.MAX_VALUE && createdBy.isNotBlank() && updatedBy.isNotBlank())
    require(createdAt in 0..MAX_TIMESTAMP && updatedAt in 0..MAX_TIMESTAMP)
    require(deletedAt == null || deletable && deletedAt in 0..MAX_TIMESTAMP)
}

/** Validate the full domain once. Independently validate old journal states against indexed references. */
internal class BackupValidation(data: Snapshot) {
    private val profile = data.row.id
    private val entries = data.entries.associateBy { it.id }
    private val accounts = data.accounts.mapTo(hashSetOf()) { it.id }
    private val payers = data.members.mapTo(hashSetOf()) { it.id }
    private val categories = data.categories.associateBy { it.id }
    private val events = hashSetOf<String>()

    init {
        val ids = hashSetOf<String>()
        fun row(id: String, parent: String, audit: Audit, deletable: Boolean = false) {
            require(backupId.matches(id) && ids.add(id) && parent == profile)
            audit.validate(deletable)
        }
        fun archive(at: Long?) = require(at == null || at in 0..MAX_TIMESTAMP)
        row(profile, profile, data.row.audit)
        val identities = hashSetOf<String>()
        data.members.forEach {
            row(it.id, it.profileId, it.audit)
            archive(it.archivedAt)
            it.identityId?.let { id -> require(id.isNotBlank() && identities.add(id)) }
        }
        require(data.row.ownerId in identities)
        data.accounts.forEach {
            row(it.id, it.profileId, it.audit)
            archive(it.archivedAt)
        }
        data.categories.forEach {
            row(it.id, it.profileId, it.audit)
            archive(it.archivedAt)
        }
        val baseline = hashSetOf<String>()
        data.budgets.forEach {
            row(it.id, it.profileId, it.audit, true)
            require(baseline.add(it.categoryId))
            val category = categories.getValue(it.categoryId)
            require(category.kind == Kind.EXPENSE.name && category.parentId == null)
            require(it.amount in 1..MoneyUnit.valueOf(it.currency, it.scale).maximum)
        }
        val favorites = hashSetOf<String>()
        data.favorites.forEach {
            row(it.id, it.profileId, it.audit, true)
            require(it.position >= 0 && it.categoryId in categories && favorites.add(it.categoryId))
        }
        data.plans.forEach {
            row(it.id, it.profileId, it.audit)
            require(backupId.matches(it.seriesId))
        }
        data.skips.forEach { row(it.id, it.profileId, it.audit) }
        data.schedules.forEach {
            row(it.id, it.profileId, it.audit, true)
            require(Quote.encode(Quote.decode(it.quotes)) == it.quotes)
            for (days in listOf(it.weekdays, it.monthDays)) if (days.isNotEmpty()) {
                require(days.split(',').map(String::toInt).toSortedSet().joinToString(",") == days)
            }
        }
        data.entries.forEach {
            row(it.id, it.profileId, it.audit, true)
            if (it.quotes.isNotEmpty()) require(Quote.encode(Quote.decode(it.quotes)) == it.quotes)
        }
        // Includes archived and trashed rows, checked sums, schedules, deterministic IDs and plan versions.
        data.domain()
    }

    fun event(event: LedgerEvent, before: EntryRow?, after: EntryRow) {
        require(event.profileId == profile && event.eventId.isNotBlank() && events.add(event.eventId))
        require(event.at in 0..MAX_TIMESTAMP && event.label.length <= 512 && event.actor.isNotBlank())
        val current = entries.getValue(event.entryId)
        if (before != null) {
            require(before.audit.revision < after.audit.revision)
            validateHistory(before, current)
        }
        validateHistory(after, current)
    }

    private fun validateHistory(row: EntryRow, current: EntryRow) {
        require(row.id == current.id && row.profileId == profile)
        require(row.scheduleId == current.scheduleId && row.scheduledDay == current.scheduledDay)
        row.audit.validate(true)
        require(row.accountId in accounts && row.payerId in payers && row.note.length <= 500)
        if (row.kind == Kind.TRANSFER.name) {
            require(row.categoryId == null && row.toAccountId in accounts && row.accountId != row.toAccountId)
        } else {
            require(categories.getValue(requireNotNull(row.categoryId)).kind == row.kind)
            require(row.toAccountId == null)
        }
        val date = LocalDate.ofEpochDay(row.localDay)
        require(date.year in 1900..9999)
        LocalTime.ofNanoOfDay(row.nanoOfDay)
        ZoneId.of(row.zone)
        val unit = MoneyUnit.valueOf(row.currency, row.scale)
        require(row.amount in 1..unit.maximum)
        if (row.quotes.isEmpty()) return
        val quotes = Quote.decode(row.quotes)
        require(Quote.encode(quotes) == row.quotes)
        for ((target, quote) in quotes) {
            require(target != unit && quote.amount in 1..target.maximum)
            quote.effectiveDate?.let { require(it in date.minusDays(7)..date) }
            quote.rate?.let {
                require(Quote.fromRate(row.amount, unit, target, it) == quote.copy(source = null, effectiveDate = null))
            }
        }
    }
}
