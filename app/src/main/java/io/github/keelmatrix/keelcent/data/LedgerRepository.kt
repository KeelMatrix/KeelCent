package io.github.keelmatrix.keelcent.data

import kotlinx.coroutines.flow.Flow

interface LedgerRepository {
    val profiles: Flow<List<Profile>>
    suspend fun create(name: String, unit: MoneyUnit, account: String, opening: Long, accountUnit: MoneyUnit = unit): String
    suspend fun change(expected: Profile, change: Change)
}

sealed interface Change {
    data class Rename(val name: String) : Change
    data class Delete(val deleted: Boolean) : Change
    data class Currency(val unit: MoneyUnit) : Change
    data class Wallet(val id: String?, val name: String, val opening: Long, val unit: MoneyUnit) : Change
    data class ArchiveWallet(val id: String, val archived: Boolean) : Change
    data class Payer(val id: String?, val name: String) : Change
    data class ArchivePayer(val id: String, val archived: Boolean) : Change
    data class Group(val category: Category) : Change
    data class Favorite(val category: Category) : Change
    data class Budget(val category: Category, val amount: Long, val unit: MoneyUnit) : Change
    data class Plan(val plan: BudgetPlan) : Change
    data class Schedule(val schedule: io.github.keelmatrix.keelcent.data.Schedule) : Change
    data class Skip(val scheduleId: String, val date: java.time.LocalDate) : Change
    data class Post(val scheduleId: String, val date: java.time.LocalDate) : Change
    data class Save(val entry: Entry) : Change
    data class Trash(val entry: Entry, val deleted: Boolean) : Change
}

fun Profile.applyChange(change: Change, now: java.time.Instant = java.time.Instant.now()): Profile {
    require(!deleted || change is Change.Delete && !change.deleted)
    val next = when (change) {
        is Change.Rename -> copy(name = LocalName(change.name.trim()))
        is Change.Delete -> {
            require(change.deleted != deleted)
            copy(deleted = change.deleted)
        }
        is Change.Currency -> copy(unit = change.unit)
        is Change.Wallet -> {
            val label = LocalName(change.name.trim())
            if (change.id == null) copy(accounts = accounts + Account(newId(), label, change.opening, unit = change.unit))
            else {
                require(activeAccounts.any { it.id == change.id && it.unit == change.unit })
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
        is Change.Group -> Finance.category(this, change.category, now.atZone(java.time.ZoneId.systemDefault()).toLocalDate())
        is Change.Favorite -> {
            val c = change.category
            require(c in activeCategories)
            copy(favorites = if (c in favorites) favorites - c else favorites + c)
        }
        is Change.Budget -> {
            val c = change.category
            require(c in activeCategories && c.parentId == null && c.kind == Kind.EXPENSE)
            if (change.amount == 0L) copy(budgets = budgets - c, budgetUnits = budgetUnits - c)
            else copy(budgets = budgets + (c to change.amount), budgetUnits = budgetUnits + (c to change.unit))
        }
        is Change.Plan -> savePlan(change.plan)
        is Change.Schedule, is Change.Skip, is Change.Post -> applySchedule(change, now)
        is Change.Save -> Finance.save(this, change.entry)
        is Change.Trash -> Finance.trash(this, change.entry, change.deleted)
    }
    return Finance.validate(next.copy(revision = Math.incrementExact(revision)))
}
