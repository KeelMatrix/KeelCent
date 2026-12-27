package io.github.keelmatrix.keelcent.cloud

import io.github.keelmatrix.keelcent.storage.*

/** Wire format 3. Only recurring entries add fields to older row shapes. */
private fun Audit.fields() = mapOf(
    "createdAt" to createdAt, "createdBy" to createdBy, "updatedAt" to updatedAt,
    "updatedBy" to updatedBy, "revision" to revision, "deletedAt" to deletedAt
)

private fun Fields.audit() = Audit(
    getValue("createdAt") as Long, getValue("createdBy") as String,
    getValue("updatedAt") as Long, getValue("updatedBy") as String,
    getValue("revision") as Long, getValue("deletedAt") as Long?
)

internal fun Snapshot.records(includeEntries: Boolean = true): Records {
    val result = linkedMapOf<String, Fields>()
    row.let { item ->
        result.put("profiles_${item.id}", item.audit.fields() + mapOf(
            "id" to item.id,
            "name" to item.name,
            "currency" to item.currency,
            "ownerId" to item.ownerId,
            "scale" to item.scale.toLong()
        ))
    }
    members.forEach { item ->
        result.put("members_${item.id}", item.audit.fields() + mapOf(
            "id" to item.id,
            "profileId" to item.profileId,
            "name" to item.name,
            "nameRu" to item.nameRu,
            "identityId" to item.identityId,
            "archivedAt" to item.archivedAt
        ))
    }
    accounts.forEach { item ->
        result.put("accounts_${item.id}", item.audit.fields() + mapOf(
            "id" to item.id,
            "profileId" to item.profileId,
            "name" to item.name,
            "opening" to item.opening,
            "currency" to item.currency,
            "archivedAt" to item.archivedAt,
            "scale" to item.scale.toLong()
        ))
    }
    categories.forEach { item ->
        result.put("categories_${item.id}", item.audit.fields() + mapOf(
            "id" to item.id,
            "profileId" to item.profileId,
            "name" to item.name,
            "nameRu" to item.nameRu,
            "kind" to item.kind,
            "parentId" to item.parentId,
            "icon" to item.icon,
            "tint" to item.tint,
            "archivedAt" to item.archivedAt
        ))
    }
    if (includeEntries) entries.forEach { item ->
        result.put("entries_${item.id}", item.fields())
    }
    budgets.forEach { item ->
        result.put("budgets_${item.id}", item.audit.fields() + mapOf(
            "id" to item.id,
            "profileId" to item.profileId,
            "categoryId" to item.categoryId,
            "amount" to item.amount,
            "currency" to item.currency,
            "scale" to item.scale.toLong()
        ))
    }
    favorites.forEach { item ->
        result.put("favorites_${item.id}", item.audit.fields() + mapOf(
            "id" to item.id,
            "profileId" to item.profileId,
            "categoryId" to item.categoryId,
            "position" to item.position.toLong()
        ))
    }
    plans.forEach { item ->
        result["plans_${item.id}"] = item.audit.fields() + mapOf(
            "id" to item.id,
            "profileId" to item.profileId,
            "seriesId" to item.seriesId,
            "categoryId" to item.categoryId,
            "amount" to item.amount,
            "currency" to item.currency,
            "scale" to item.scale.toLong(),
            "period" to item.period,
            "startDay" to item.startDay,
            "endDay" to item.endDay,
            "repeating" to item.repeating,
            "rollover" to item.rollover,
            "version" to item.version
        )
    }
    schedules.forEach { item ->
        result["schedules_${item.id}"] = item.audit.fields() + mapOf(
            "id" to item.id,
            "profileId" to item.profileId,
            "kind" to item.kind,
            "amount" to item.amount,
            "currency" to item.currency,
            "scale" to item.scale.toLong(),
            "categoryId" to item.categoryId,
            "accountId" to item.accountId,
            "payerId" to item.payerId,
            "localDay" to item.localDay,
            "nanoOfDay" to item.nanoOfDay,
            "zone" to item.zone,
            "note" to item.note,
            "quotes" to item.quotes,
            "frequency" to item.frequency,
            "interval" to item.interval.toLong(),
            "weekdays" to item.weekdays,
            "monthDays" to item.monthDays,
            "endDay" to item.endDay,
            "countLimit" to item.countLimit?.toLong(),
            "paused" to item.paused,
            "effectiveDay" to item.effectiveDay
        )
    }
    skips.forEach { item ->
        result["skips_${item.id}"] = item.audit.fields() + mapOf(
            "id" to item.id,
            "profileId" to item.profileId,
            "scheduleId" to item.scheduleId,
            "localDay" to item.localDay
        )
    }
    return result
}

private fun Fields.int(key: String) = Math.toIntExact(getValue(key) as Long)

internal fun Fields.entryRow(): EntryRow {
    val r = this
    return EntryRow(
        id = r.getValue("id") as String,
        profileId = r.getValue("profileId") as String,
        kind = r.getValue("kind") as String,
        amount = r.getValue("amount") as Long,
        currency = r.getValue("currency") as String,
        categoryId = r.getValue("categoryId") as String?,
        accountId = r.getValue("accountId") as String,
        toAccountId = r.getValue("toAccountId") as String?,
        payerId = r.getValue("payerId") as String,
        localDay = r.getValue("localDay") as Long,
        nanoOfDay = r.getValue("nanoOfDay") as Long,
        zone = r.getValue("zone") as String,
        note = r.getValue("note") as String,
        scale = r.int("scale"),
        quotes = r.getValue("quotes") as String,
        scheduleId = r["scheduleId"] as String?,
        scheduledDay = r["scheduledDay"] as Long?,
        audit = r.audit()
    )
}

internal fun Records.snapshot(id: String, postings: List<EntryRow>? = null): Snapshot {
    for ((key, fields) in this) {
        require(key.substringAfter('_') == fields["id"])
        require(if (key.startsWith("profiles_")) fields["id"] == id else fields["profileId"] == id)
    }
    fun rows(kind: String) = filterKeys { it.startsWith("${kind}_") }.values
    val profiles = rows("profiles").map { r ->
        ProfileRow(
            id = r.getValue("id") as String,
            name = r.getValue("name") as String,
            currency = r.getValue("currency") as String,
            ownerId = r.getValue("ownerId") as String,
            scale = r.int("scale"),
            audit = r.audit()
        )
    }
    val members = rows("members").map { r ->
        MemberRow(
            id = r.getValue("id") as String,
            profileId = r.getValue("profileId") as String,
            name = r.getValue("name") as String,
            nameRu = r.getValue("nameRu") as String,
            identityId = r.getValue("identityId") as String?,
            archivedAt = r.getValue("archivedAt") as Long?,
            audit = r.audit()
        )
    }
    val accounts = rows("accounts").map { r ->
        AccountRow(
            id = r.getValue("id") as String,
            profileId = r.getValue("profileId") as String,
            name = r.getValue("name") as String,
            opening = r.getValue("opening") as Long,
            currency = r.getValue("currency") as String,
            archivedAt = r.getValue("archivedAt") as Long?,
            scale = r.int("scale"),
            audit = r.audit()
        )
    }
    val categories = rows("categories").map { r ->
        CategoryRow(
            id = r.getValue("id") as String,
            profileId = r.getValue("profileId") as String,
            name = r.getValue("name") as String,
            nameRu = r.getValue("nameRu") as String,
            kind = r.getValue("kind") as String,
            parentId = r.getValue("parentId") as String?,
            icon = r.getValue("icon") as String,
            tint = r.getValue("tint") as String,
            archivedAt = r.getValue("archivedAt") as Long?,
            audit = r.audit()
        )
    }
    val entries = postings ?: rows("entries").map { it.entryRow() }
    val budgets = rows("budgets").map { r ->
        BudgetRow(
            id = r.getValue("id") as String,
            profileId = r.getValue("profileId") as String,
            categoryId = r.getValue("categoryId") as String,
            amount = r.getValue("amount") as Long,
            currency = r.getValue("currency") as String,
            scale = r.int("scale"),
            audit = r.audit()
        )
    }
    val favorites = rows("favorites").map { r ->
        FavoriteRow(
            id = r.getValue("id") as String,
            profileId = r.getValue("profileId") as String,
            categoryId = r.getValue("categoryId") as String,
            position = r.int("position"),
            audit = r.audit()
        )
    }
    val plans = rows("plans").map { r ->
        PlanRow(
            id = r.getValue("id") as String,
            profileId = r.getValue("profileId") as String,
            seriesId = r.getValue("seriesId") as String,
            categoryId = r.getValue("categoryId") as String?,
            amount = r.getValue("amount") as Long,
            currency = r.getValue("currency") as String,
            scale = r.int("scale"),
            period = r.getValue("period") as String,
            startDay = r.getValue("startDay") as Long,
            endDay = r.getValue("endDay") as Long,
            repeating = r.getValue("repeating") as Boolean,
            rollover = r.getValue("rollover") as Boolean,
            version = r.getValue("version") as Long,
            audit = r.audit()
        )
    }
    val schedules = rows("schedules").map { r ->
        ScheduleRow(
            id = r.getValue("id") as String,
            profileId = r.getValue("profileId") as String,
            kind = r.getValue("kind") as String,
            amount = r.getValue("amount") as Long,
            currency = r.getValue("currency") as String,
            scale = r.int("scale"),
            categoryId = r.getValue("categoryId") as String,
            accountId = r.getValue("accountId") as String,
            payerId = r.getValue("payerId") as String,
            localDay = r.getValue("localDay") as Long,
            nanoOfDay = r.getValue("nanoOfDay") as Long,
            zone = r.getValue("zone") as String,
            note = r.getValue("note") as String,
            quotes = r.getValue("quotes") as String,
            frequency = r.getValue("frequency") as String,
            interval = r.int("interval"),
            weekdays = r.getValue("weekdays") as String,
            monthDays = r.getValue("monthDays") as String,
            endDay = r.getValue("endDay") as Long?,
            countLimit = (r["countLimit"] as Long?)?.let(Math::toIntExact),
            paused = r.getValue("paused") as Boolean,
            effectiveDay = r.getValue("effectiveDay") as Long,
            audit = r.audit()
        )
    }
    val skips = rows("skips").map { r ->
        SkipRow(
            id = r.getValue("id") as String,
            profileId = r.getValue("profileId") as String,
            scheduleId = r.getValue("scheduleId") as String,
            localDay = r.getValue("localDay") as Long,
            audit = r.audit()
        )
    }
    val result = Snapshot(profiles.single(), accounts, members, categories, entries, budgets, favorites, plans, schedules, skips)
    require(result.records(includeEntries = postings == null) == this)
    result.domain()
    return result
}

internal fun EntryRow.fields(): Fields = this.audit.fields() + mapOf(
    "id" to this.id,
    "profileId" to this.profileId,
    "kind" to this.kind,
    "amount" to this.amount,
    "currency" to this.currency,
    "categoryId" to this.categoryId,
    "accountId" to this.accountId,
    "toAccountId" to this.toAccountId,
    "payerId" to this.payerId,
    "localDay" to this.localDay,
    "nanoOfDay" to this.nanoOfDay,
    "zone" to this.zone,
    "note" to this.note,
    "scale" to this.scale.toLong(),
    "quotes" to this.quotes
) + if (scheduleId == null) emptyMap() else mapOf("scheduleId" to scheduleId, "scheduledDay" to scheduledDay)
