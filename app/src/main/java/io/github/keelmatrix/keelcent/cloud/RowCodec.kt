package io.github.keelmatrix.keelcent.cloud

import io.github.keelmatrix.keelcent.storage.*

/** Wire format 1. Keep numeric values as integers through the Android Firestore SDK. */
private fun Audit.fields() = mapOf(
    "createdAt" to createdAt, "createdBy" to createdBy, "updatedAt" to updatedAt,
    "updatedBy" to updatedBy, "revision" to revision, "deletedAt" to deletedAt
)

private fun Fields.audit() = Audit(
    getValue("createdAt") as Long, getValue("createdBy") as String,
    getValue("updatedAt") as Long, getValue("updatedBy") as String,
    getValue("revision") as Long, getValue("deletedAt") as Long?
)

internal fun Snapshot.records(): Records {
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
    entries.forEach { item ->
        result.put("entries_${item.id}", item.audit.fields() + mapOf(
            "id" to item.id,
            "profileId" to item.profileId,
            "kind" to item.kind,
            "amount" to item.amount,
            "currency" to item.currency,
            "categoryId" to item.categoryId,
            "accountId" to item.accountId,
            "toAccountId" to item.toAccountId,
            "payerId" to item.payerId,
            "localDay" to item.localDay,
            "nanoOfDay" to item.nanoOfDay,
            "zone" to item.zone,
            "note" to item.note,
            "scale" to item.scale.toLong(),
            "quotes" to item.quotes
        ))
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
    return result
}

private fun Fields.int(key: String) = Math.toIntExact(getValue(key) as Long)

internal fun Records.snapshot(id: String): Snapshot {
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
    val entries = rows("entries").map { r ->
        EntryRow(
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
            audit = r.audit()
        )
    }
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
    val result = Snapshot(profiles.single(), accounts, members, categories, entries, budgets, favorites)
    require(result.records() == this)
    result.domain()
    return result
}
