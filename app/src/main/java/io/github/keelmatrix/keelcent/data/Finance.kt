package io.github.keelmatrix.keelcent.data

import java.time.ZoneId
import kotlin.math.abs

/** Identify the two records without including personal labels in errors or diagnostics. */
internal class DuplicateLedgerName(val firstId: String, val secondId: String) : IllegalArgumentException()

object Finance {
    fun create(name: String, unit: MoneyUnit, account: String, opening: Long, accountUnit: MoneyUnit = unit): Profile {
        fun starter(icon: Symbol, en: String, ru: String, kind: Kind = Kind.EXPENSE) =
            Category(newId(), kind, LocalName(en, ru), icon, icon)
        val categories = listOf(
            starter(Symbol.GROCERIES, "Groceries", "Продукты"),
            starter(Symbol.DINING, "Dining out", "Кафе и рестораны"),
            starter(Symbol.TRANSPORT, "Transport", "Транспорт"),
            starter(Symbol.HOME, "Housing", "Жильё"),
            starter(Symbol.SHOPPING, "Shopping", "Покупки"),
            starter(Symbol.HEALTH, "Health", "Здоровье"),
            starter(Symbol.FUN, "Entertainment", "Развлечения"),
            starter(Symbol.TRAVEL, "Travel", "Путешествия"),
            starter(Symbol.SALARY, "Salary", "Зарплата", Kind.INCOME),
            starter(Symbol.OTHER_INCOME, "Other income", "Прочие доходы", Kind.INCOME)
        )
        return validate(Profile(newId(), LocalName(name.trim()), unit,
            listOf(Account(newId(), LocalName(account.trim()), opening, unit = accountUnit)),
            listOf(Member(newId(), LocalName("Me", "Я"), owner = true)),
            emptyMap(), emptyList(), categories, categories.take(5) + categories[8]))
    }

    private inline fun <T> names(items: List<T>, id: (T) -> String, label: (T) -> LocalName) {
        val used = mutableMapOf<String, String>()
        for (item in items) {
            val name = label(item)
            for (value in setOf(name.en.lowercase(), name.ru.lowercase())) {
                require(value.isNotBlank() && value == value.trim() && value.length <= 36)
                val first = used.put(value, id(item))
                if (first != null) throw DuplicateLedgerName(first, id(item))
            }
        }
    }

    fun validate(profile: Profile): Profile = profile.apply {
        require(id.isNotBlank() && revision > 0)
        names(listOf(this), Profile::id, Profile::name)
        names(accounts, Account::id, Account::name)
        names(members, Member::id, Member::name)
        require(activeAccounts.isNotEmpty() && activeMembers.count { it.owner } == 1)
        val wallets = accounts.map { it.id }.toSet()
        val people = members.map { it.id }.toSet()
        val groups = categories.associateBy { it.id }
        require(wallets.size == accounts.size && people.size == members.size && groups.size == categories.size)
        require(wallets.none(String::isBlank) && people.none(String::isBlank) && groups.keys.none(String::isBlank))
        categories.groupBy { it.kind to it.parentId }.values.forEach { names(it, Category::id, Category::name) }
        categories.forEach { c ->
            require(c.kind != Kind.TRANSFER && c.id != Category.TRANSFER.id)
            c.parentId?.let { parent ->
                val top = requireNotNull(groups[parent])
                require(top.parentId == null && c.kind == top.kind)
            }
        }
        require(activeCategories.any { it.kind == Kind.EXPENSE } && activeCategories.any { it.kind == Kind.INCOME })
        require(favorites.distinct().size == favorites.size && favorites.all { groups[it.id] == it })
        validatePlans()
        validateSchedules()
        require(budgetUnits.keys == budgets.keys)
        val limits = mutableMapOf<MoneyUnit, Long>()
        budgets.forEach { (c, amount) ->
            require(c.kind == Kind.EXPENSE && c.parentId == null && groups[c.id] == c)
            val target = budgetUnits.getValue(c)
            require(amount in 1..target.maximum)
            limits[target] = Math.addExact(limits[target] ?: 0, amount)
        }
        // Bound every currency separately, including archived accounts and restorable entries.
        val gross = mutableMapOf<MoneyUnit, Long>()
        fun count(currency: MoneyUnit, minor: Long) {
            gross[currency] = Math.addExact(gross[currency] ?: 0L, minor)
        }
        accounts.forEach {
            require(it.opening in -it.unit.maximum..it.unit.maximum)
            count(it.unit, abs(it.opening))
        }
        val ids = HashSet<String>()
        val zones = HashSet<String>()
        for (item in entries.asSequence() + trash.asSequence()) {
            require(item.id.isNotBlank() && ids.add(item.id) && item.revision > 0)
            require(item.amount in 1..item.unit.maximum && item.memberId in people && item.accountId in wallets)
            require(item.note.en.length <= 500 && item.note.ru == item.note.en)
            require(item.date.year in 1900..9999)
            if (zones.add(item.zone)) ZoneId.of(item.zone)
            if (item.kind == Kind.TRANSFER) {
                require(item.category == Category.TRANSFER && item.toAccountId != null)
                require(item.toAccountId != item.accountId && item.toAccountId in wallets)
            } else {
                require(item.category == groups[item.category.id] && item.category.kind == item.kind)
                require(item.toAccountId == null)
            }
            count(item.unit, item.amount)
            for ((target, quote) in item.quotes) {
                require(target != item.unit && quote.amount in 1..target.maximum)
                quote.effectiveDate?.let { require(!it.isAfter(item.date) && !it.isBefore(item.date.minusDays(7))) }
                quote.rate?.let {
                    require(Quote.fromRate(item.amount, item.unit, target, it) ==
                        quote.copy(source = null, effectiveDate = null))
                }
                count(target, quote.amount)
            }
        }
    }

    /**
     * A validated entry contributes at most once to each code + scale, even for a
     * transfer. Count openings and Trash too. For an edit, counting the old and
     * new version is conservative. When the bound cannot prove safety, the store
     * loads all rows for the exact checked calculation in validate().
     */
    internal fun boundedPosting(draft: Entry, existing: Long): Boolean {
        fun safe(unit: MoneyUnit) = existing < Long.MAX_VALUE / unit.maximum
        return safe(draft.unit) && draft.quotes.keys.all(::safe)
    }

    fun save(p: Profile, draft: Entry): Profile {
        val old = if (draft.id.isEmpty()) null else requireNotNull(p.entries.find { it.id == draft.id })
        require(draft.revision == (old?.revision ?: 0L))
        require(draft.accountId == old?.accountId || p.activeAccounts.any { it.id == draft.accountId })
        require(draft.toAccountId == null || draft.toAccountId == old?.toAccountId ||
            p.activeAccounts.any { it.id == draft.toAccountId })
        require(draft.memberId == old?.memberId || p.activeMembers.any { it.id == draft.memberId })
        require(draft.category == old?.category || draft.category == Category.TRANSFER ||
            draft.category in p.activeCategories)
        val saved = draft.copy(id = old?.id ?: newId(), revision = Math.incrementExact(draft.revision),
            scheduleId = old?.scheduleId, scheduledDate = old?.scheduledDate)
        return validate(p.copy(entries = (p.entries.filterNot { it.id == saved.id } + saved).sortedWith(newestFirst)))
    }

    fun trash(p: Profile, entry: Entry, deleted: Boolean): Profile {
        require(entry in if (deleted) p.entries else p.trash)
        val changed = entry.copy(revision = Math.incrementExact(entry.revision))
        return validate(if (deleted) p.copy(entries = p.entries - entry, trash = listOf(changed) + p.trash)
            else p.copy(entries = (p.entries + changed).sortedWith(newestFirst), trash = p.trash - entry))
    }

    fun category(p: Profile, value: Category, today: java.time.LocalDate = java.time.LocalDate.now()): Profile {
        if (value.archived) require(!p.blocksBudgetArchive(value, today))
        val old = p.categories.find { it.id == value.id }
        if (old == null) require(value.id.isEmpty())
        else require(value.parentId == old.parentId && value.kind == old.kind)
        if (value.parentId != null && !value.archived) require(p.activeCategories.any { it.id == value.parentId })
        val c = if (old == null) value.copy(id = newId()) else value
        fun update(it: Category) = if (it.id == c.id) c else it
        fun entry(it: Entry) = it.copy(category = update(it.category))
        return validate(p.copy(
            categories = if (old == null) p.categories + c else p.categories.map(::update),
            budgets = p.budgets.mapKeys { update(it.key) },
            budgetUnits = p.budgetUnits.mapKeys { update(it.key) },
            favorites = p.favorites.map(::update),
            schedules = p.schedules.map { it.copy(template = entry(it.template)) },
            entries = p.entries.map(::entry), trash = p.trash.map(::entry)
        ))
    }
}
