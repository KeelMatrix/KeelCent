package io.github.keelmatrix.keelcent.data

import kotlinx.coroutines.flow.Flow

interface LedgerRepository {
    val profiles: Flow<List<Profile>>
    suspend fun create(name: String, unit: MoneyUnit, account: String, opening: Long): String
    suspend fun change(expected: Profile, change: Change)
}

sealed interface Change {
    data class Rename(val name: String) : Change
    data class Delete(val deleted: Boolean) : Change
    data class Currency(val unit: MoneyUnit) : Change
    data class Wallet(val id: String?, val name: String, val opening: Long) : Change
    data class ArchiveWallet(val id: String, val archived: Boolean) : Change
    data class Payer(val id: String?, val name: String) : Change
    data class ArchivePayer(val id: String, val archived: Boolean) : Change
    data class Group(val category: Category) : Change
    data class Favorite(val category: Category) : Change
    data class Budget(val category: Category, val amount: Long) : Change
    data class Save(val entry: Entry) : Change
    data class Trash(val entry: Entry, val deleted: Boolean) : Change
}

fun Profile.applyChange(change: Change): Profile {
    require(!deleted || change is Change.Delete && !change.deleted)
    val next = when (change) {
        is Change.Rename -> copy(name = LocalName(change.name.trim()))
        is Change.Delete -> {
            require(change.deleted != deleted)
            copy(deleted = change.deleted)
        }
        is Change.Currency -> {
            require(!currencyLocked)
            copy(unit = change.unit)
        }
        is Change.Wallet -> {
            val label = LocalName(change.name.trim())
            if (change.id == null) copy(accounts = accounts + Account(newId(), label, change.opening))
            else {
                require(activeAccounts.any { it.id == change.id })
                copy(accounts = accounts.map {
                    if (it.id == change.id) it.copy(name = label, opening = change.opening) else it
                })
            }
        }
        is Change.ArchiveWallet -> {
            val item = accounts.single { it.id == change.id }
            require(item.archived != change.archived && (!change.archived || canArchive(item)))
            copy(accounts = accounts.map { if (it == item) it.copy(archived = change.archived) else it })
        }
        is Change.Payer -> {
            val label = LocalName(change.name.trim())
            if (change.id == null) copy(members = members + Member(newId(), label))
            else {
                require(activeMembers.any { it.id == change.id })
                copy(members = members.map { if (it.id == change.id) it.copy(name = label) else it })
            }
        }
        is Change.ArchivePayer -> {
            require(members.any { it.id == change.id && !it.owner && it.archived != change.archived })
            copy(members = members.map { if (it.id == change.id) it.copy(archived = change.archived) else it })
        }
        is Change.Group -> Finance.category(this, change.category)
        is Change.Favorite -> {
            val c = change.category
            require(c in activeCategories)
            copy(favorites = if (c in favorites) favorites - c else favorites + c)
        }
        is Change.Budget -> {
            val c = change.category
            require(c in activeCategories && c.parentId == null && c.kind == Kind.EXPENSE)
            copy(budgets = if (change.amount == 0L) budgets - c else budgets + (c to change.amount))
        }
        is Change.Save -> Finance.save(this, change.entry)
        is Change.Trash -> Finance.trash(this, change.entry, change.deleted)
    }
    return Finance.validate(next.copy(revision = Math.incrementExact(revision)))
}
