package io.github.keelmatrix.keelcent.data

import io.github.keelmatrix.keelcent.cloud.Right
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.util.UUID

enum class Frequency { DAILY, WEEKLY, MONTHLY, YEARLY }

/**
 * The template is a draft. Its date anchors the cadence, independent of the first eligible
 * date after an edit or resume. Weekdays use ISO numbering, 1 (Monday) through 7 (Sunday).
 */
data class Schedule(
    val id: String,
    val template: Entry,
    val frequency: Frequency,
    val interval: Int = 1,
    val weekdays: Set<Int> = emptySet(),
    val monthDays: Set<Int> = emptySet(),
    val end: LocalDate? = null,
    val count: Int? = null,
    val paused: Boolean = false,
    val deleted: Boolean = false,
    val effective: LocalDate = template.date,
    val revision: Long = 1
) {
    init {
        require(interval > 0 && revision > 0 && (count == null || count > 0))
        require(end == null || count == null)
        require(template.date.year in 1900..9999 && effective.year in 1900..9999)
        require(end == null || end >= template.date && end.year <= 9999)
        require(weekdays.isEmpty() || frequency == Frequency.WEEKLY && weekdays.all { it in 1..7 })
        require(monthDays.isEmpty() || frequency == Frequency.MONTHLY && monthDays.all { it in 1..31 })
        require(template.kind != Kind.TRANSFER && template.toAccountId == null)
        require(template.id.isEmpty() && template.revision == 0L)
        require(template.scheduleId == null && template.scheduledDate == null)
        ZoneId.of(template.zone)
    }

    /** ISO weeks start on Monday. Oversized month days clamp and collapse into one calendar slot.
     * Always calculate from the original anchor so February does not permanently shift March.
     */
    fun dates(from: LocalDate = effective, through: LocalDate = lastDay): Sequence<LocalDate> = sequence {
        if (paused || deleted) return@sequence
        val start = template.date
        val first = maxOf(start, effective, from)
        val last = minOf(through, end ?: lastDay, lastDay)
        if (first > last) return@sequence
        val anchor = when (frequency) {
            Frequency.DAILY -> start
            Frequency.WEEKLY -> start.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            Frequency.MONTHLY -> start.withDayOfMonth(1)
            Frequency.YEARLY -> start.withDayOfYear(1)
        }
        val period = when (frequency) {
            Frequency.DAILY -> ChronoUnit.DAYS
            Frequency.WEEKLY -> ChronoUnit.WEEKS
            Frequency.MONTHLY -> ChronoUnit.MONTHS
            Frequency.YEARLY -> ChronoUnit.YEARS
        }
        // Count limits include skipped, paused and deleted slots. An unlimited series may
        // jump directly to the requested period without walking every prior calendar day.
        val firstBlock = if (count == null) period.between(anchor, first) / interval else 0L
        val lastBlock = period.between(anchor, last) / interval
        val weekly = weekdays.ifEmpty { setOf(start.dayOfWeek.value) }.sorted()
        val monthly = monthDays.ifEmpty { setOf(start.dayOfMonth) }.sorted()
        var ordinal = 0
        for (block in firstBlock..lastBlock) {
            val offset = block * interval
            val base = anchor.plus(offset, period)
            val candidates = when (frequency) {
                Frequency.DAILY -> listOf(base)
                Frequency.WEEKLY -> weekly.map { base.plusDays(it - 1L) }
                Frequency.MONTHLY -> monthly.map { base.withDayOfMonth(minOf(it, base.lengthOfMonth())) }.distinct()
                Frequency.YEARLY -> listOf(start.plusYears(offset))
            }
            for (date in candidates) {
                if (date < start) continue
                if (date > last || count != null && ordinal >= count) return@sequence
                ordinal++
                if (date >= first) yield(date)
            }
        }
    }

    fun next(onOrAfter: LocalDate = effective): LocalDate? = dates(onOrAfter).firstOrNull()
    fun includes(date: LocalDate): Boolean = dates(date, date).any()

    // Java time moves a gap forward by its duration and uses the earlier offset in an overlap.
    private fun wallClock(date: LocalDate) = date.atTime(template.time).atZone(ZoneId.of(template.zone))
    fun instant(date: LocalDate): Instant = wallClock(date).toInstant()

    /** Keep the nominal day as identity even in zones that have skipped a whole local date. */
    fun posting(date: LocalDate): Entry {
        require(id.isNotEmpty())
        val actual = wallClock(date)
        return template.copy(
            id = occurrenceId(id, date), scheduleId = id, scheduledDate = date, revision = 1L,
            date = actual.toLocalDate(), time = actual.toLocalTime(),
            quotes = template.quotes.filterValues { !it.estimated }
        )
    }

    /** Apply an edit/resumption from the next eligible instant, retaining the anchor cadence. */
    fun fromNow(now: Instant): Schedule {
        val today = now.atZone(ZoneId.of(template.zone)).toLocalDate()
        val floor = if (instant(today) < now) today.plusDays(1) else today
        return copy(effective = maxOf(template.date, floor))
    }
}

private val lastDay: LocalDate = LocalDate.of(9999, 12, 31)

data class Skip(val id: String, val scheduleId: String, val date: LocalDate)

/** Stable across app processes, users and devices. Scope does not depend on the template revision. */
fun occurrenceId(scheduleId: String, date: LocalDate): String =
    UUID.nameUUIDFromBytes("keelcent/occurrence/$scheduleId/$date".toByteArray(Charsets.UTF_8)).toString()

fun Schedule.availableIn(profile: Profile): Boolean =
    profile.activeAccounts.any { it.id == template.accountId } &&
        profile.activeMembers.any { it.id == template.memberId } &&
        profile.activeCategories.any { it.id == template.category.id && it.kind == template.kind }

private fun Profile.usedDates(): Map<String, Set<LocalDate>> {
    val result = mutableMapOf<String, MutableSet<LocalDate>>()
    for (entry in entries.asSequence() + trash.asSequence()) {
        val id = entry.scheduleId ?: continue
        result.getOrPut(id) { mutableSetOf() }.add(checkNotNull(entry.scheduledDate))
    }
    for (skip in skips) result.getOrPut(skip.scheduleId) { mutableSetOf() }.add(skip.date)
    return result
}

private data class Slot(val schedule: Schedule, val date: LocalDate, val at: Instant)

private fun Profile.slots(now: Instant, limit: Int?, dueOnly: Boolean): List<Slot> {
    if (deleted || Right.VIEW !in rights || schedules.isEmpty()) return emptyList()
    val used = usedDates()
    val slots = schedules.flatMap { schedule ->
        if (!schedule.availableIn(this)) return@flatMap emptyList()
        val done = used[schedule.id].orEmpty()
        val today = now.atZone(ZoneId.of(schedule.template.zone)).toLocalDate()
        val candidates = schedule.dates(through = if (dueOnly) today else lastDay)
            .filterNot { it in done }
            .map { Slot(schedule, it, schedule.instant(it)) }
            .takeWhile { !dueOnly || it.at <= now }
        if (limit == null) candidates.toList() else candidates.take(limit).toList()
    }.sortedWith(compareBy<Slot> { it.at }.thenBy { it.schedule.id }.thenBy { it.date })
    return if (limit == null) slots else slots.take(limit)
}

/** The preview includes overdue items awaiting reconciliation and never enters financial totals. */
fun Profile.upcoming(now: Instant, limit: Int = 12): List<Entry> {
    require(limit >= 0)
    return slots(now, limit, dueOnly = false).map { it.schedule.posting(it.date) }
}

fun Profile.due(now: Instant, limit: Int? = null): List<Change.Post> {
    require(limit == null || limit >= 0)
    if (ownerUid != null && !rights.containsAll(listOf(Right.VIEW, Right.RECURRING, Right.CREATE))) return emptyList()
    return slots(now, limit, dueOnly = true).map { Change.Post(it.schedule.id, it.date) }
}

fun Profile.validateSchedules() {
    val ids = schedules.mapTo(mutableSetOf()) { it.id }
    require(ids.size == schedules.size && ids.none { it.isBlank() })
    for (schedule in schedules) {
        val draft = schedule.template
        require(draft.amount in 1..draft.unit.maximum)
        require(draft.note.en.length <= 500 && draft.note.en == draft.note.ru)
        require(accounts.any { it.id == draft.accountId } && members.any { it.id == draft.memberId })
        require(categories.any { it.id == draft.category.id && it.kind == draft.kind })
        for ((unit, value) in draft.quotes) {
            require(!value.estimated && value.effectiveDate == null)
            require(unit != draft.unit && value.amount in 1..unit.maximum)
            value.rate?.let { require(Quote.fromRate(draft.amount, draft.unit, unit, it) == value) }
        }
    }
    val skipped = mutableSetOf<String>()
    for (skip in skips) {
        require(skip.date.year in 1900..9999 && skip.scheduleId in ids)
        require(skip.id == occurrenceId(skip.scheduleId, skip.date) && skipped.add(skip.id))
    }
    for (item in entries.asSequence() + trash.asSequence()) {
        require(item.id !in skipped)
        val series = item.scheduleId
        if (series == null) require(item.scheduledDate == null)
        else {
            val date = requireNotNull(item.scheduledDate)
            require(series in ids && date.year in 1900..9999 && item.id == occurrenceId(series, date))
            // A later template change, cancellation or independent entry edit never invalidates history.
        }
    }
}

/** The outer repository transaction checks permissions, validates the profile and bumps its revision. */
fun Profile.applySchedule(change: Change, now: Instant = Instant.now()): Profile {
    if (change is Change.Schedule) {
        val value = change.schedule
        val old = if (value.id.isEmpty()) null else schedules.single { it.id == value.id }
        val template = value.template.copy(
            category = categories.single { it.id == value.template.category.id },
            quotes = value.template.quotes.filterValues { !it.estimated }
        )
        val draft = value.copy(template = template)
        if (old == null) {
            require(!draft.deleted && draft.availableIn(this))
            return copy(schedules = schedules + draft.copy(id = newId(), effective = template.date, revision = 1))
        }
        require(!old.deleted && old.revision == draft.revision)
        val next = if (draft.deleted || draft.paused) draft.copy(effective = old.effective) else {
            require(draft.availableIn(this))
            draft.fromNow(now)
        }
        return copy(schedules = schedules.map {
            if (it == old) next.copy(revision = Math.incrementExact(old.revision)) else it
        })
    }
    val (scheduleId, date) = when (change) {
        is Change.Post -> change.scheduleId to change.date
        is Change.Skip -> change.scheduleId to change.date
        else -> throw IllegalArgumentException("Expected a schedule action")
    }
    val schedule = schedules.single { it.id == scheduleId }
    require(schedule.includes(date))
    val key = occurrenceId(scheduleId, date)
    require(skips.none { it.id == key } && entries.none { it.id == key } && trash.none { it.id == key })
    if (change is Change.Skip) return copy(skips = skips + Skip(key, scheduleId, date))
    require(schedule.availableIn(this) && schedule.instant(date) <= now)
    val entry = schedule.posting(date).copy(category = categories.single { it.id == schedule.template.category.id })
    return copy(entries = (entries + entry).sortedWith(newestFirst))
}
