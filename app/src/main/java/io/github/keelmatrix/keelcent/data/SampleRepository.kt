package io.github.keelmatrix.keelcent.data

import java.time.LocalDate
import java.time.YearMonth

/** Keep amounts in one stable unit even when the display preference changes. */
class SampleRepository(today: LocalDate, storeInTiyn: Boolean = false) {
    var profiles: List<Profile> = listOf(
        sample(
            today, 1, LocalName("Household", "Семья"), MoneyUnit.USD,
            LocalName("Alex", "Алексей"), LocalName("Mia", "Мия"), LocalName("Leo", "Лев")
        ),
        sample(
            today, 2, LocalName("Almaty home", "Дом в Алматы"), MoneyUnit.KZT,
            LocalName("Ayan", "Аян"), LocalName("Dana", "Дана")
        ),
        sample(today, 3, LocalName("Personal", "Личные"), MoneyUnit.USD, LocalName("Me", "Я"))
    )
        private set

    val initialUnits = profiles.associate { it.id to it.unit }

    init {
        if (storeInTiyn) profiles = profiles.map { it.displayedIn(MoneyUnit.KZT) }
    }

    fun update(profile: Profile) {
        val index = profiles.indexOfFirst { it.id == profile.id }
        val next = profile.validated()
        profiles = if (index < 0) {
            profiles + next
        } else {
            require(next.unit == profiles[index].unit)
            profiles.toMutableList().apply { set(index, next) }
        }
    }
}

private fun sample(
    today: LocalDate,
    id: Int,
    name: LocalName,
    unit: MoneyUnit,
    vararg people: LocalName
): Profile {
    val almaty = unit == MoneyUnit.KZT
    val personal = people.size == 1
    val members = people.mapIndexed { index, person -> Member(index + 1, person) }

    // Adjust cost of living and household size when generating the three independent samples.
    fun price(cents: Int): Long = when {
        almaty -> cents * 200L
        personal -> cents * 3L / 5
        else -> cents.toLong()
    }

    val accounts = listOf(
        Account(1, if (almaty) LocalName("Kaspi Gold") else LocalName("Daily card", "Основная карта"), price(151845)),
        Account(2, LocalName("Savings", "Сбережения"), price(195000)),
        Account(3, LocalName("Cash", "Наличные"), price(14720))
    )
    val budgets = linkedMapOf(
        Category.GROCERIES to price(55000),
        Category.DINING to price(26000),
        Category.TRANSPORT to price(18000),
        Category.HOME to price(220000),
        Category.SHOPPING to price(34000),
        Category.HEALTH to price(18000),
        Category.FUN to price(15500),
        Category.TRAVEL to price(29000)
    )

    val entries = mutableListOf<Entry>()
    for (monthsAgo in 3L downTo 0L) {
        val month = YearMonth.from(today).minusMonths(monthsAgo)

        fun add(
            day: Int,
            category: Category,
            cents: Int,
            en: String,
            ru: String,
            payer: Int = 1,
            account: Int = 1,
            destination: Int? = null
        ) {
            if (day > month.lengthOfMonth()) return
            val date = month.atDay(day)
            if (date > today) return
            // Keep recurring bills fixed while varying discretionary spending between months.
            val variable = category.kind == Kind.EXPENSE && category != Category.HOME
            val adjusted = if (variable && (monthsAgo > 0 || almaty || personal)) {
                val percent = 78 + (day * 13 + month.monthValue * 17 + id * 7) % 51
                cents * percent / 100
            } else cents
            entries += Entry(
                id = entries.size + 1L,
                kind = category.kind,
                amount = price(adjusted),
                category = category,
                accountId = account,
                toAccountId = destination,
                memberId = members[(payer - 1) % members.size].id,
                date = date,
                note = LocalName(en, ru)
            )
        }

        add(1, Category.SALARY, 340000, "Payroll", "Зарплата")
        add(1, Category.HOME, 156000, "Apartment rent", "Аренда квартиры")
        add(1, Category.GROCERIES, 12640, "Weekly groceries", "Продукты на неделю", 2)
        add(2, Category.TRANSPORT, 2550, "Metro pass", "Проездной на метро", 3)
        add(3, Category.HEALTH, 1920, "Pharmacy", "Аптека", 2)
        add(4, Category.DINING, 4350, "Pizza delivery", "Доставка пиццы")
        add(5, Category.TRANSFER, 10000, "ATM withdrawal", "Снятие наличных", destination = 3)
        add(6, Category.SHOPPING, 7840, "Running shoes", "Кроссовки", 3)
        add(7, Category.GROCERIES, 8935, "Farmers’ market", "Фермерский рынок")
        add(8, Category.FUN, 3100, "Movie tickets", "Билеты в кино", 2)
        add(9, Category.DINING, 875, "Coffee & croissant", "Кофе и круассан", account = 3)
        add(10, Category.TRANSPORT, 5360, "Fuel", "Заправка")
        add(11, Category.HOME, 13628, "Water & electricity", "Вода и электричество", 2)
        add(12, Category.HEALTH, 8500, "Dental checkup", "Осмотр у стоматолога")
        add(13, Category.DINING, 1520, "Lunch with friends", "Обед с друзьями", 3, 3)
        add(14, Category.GROCERIES, 8645, "Fruit & vegetables", "Фрукты и овощи", 2)
        add(15, Category.SALARY, 215000, "Payroll", "Зарплата", 2)
        add(16, Category.SHOPPING, 6900, "Sportswear", "Спортивная одежда", 2)
        add(17, Category.TRAVEL, 12300, "Train tickets", "Билеты на поезд")
        add(18, Category.SHOPPING, 2440, "Bookshop", "Книжный магазин", 3)
        add(19, Category.DINING, 1250, "Bakery", "Пекарня", 2, 3)
        add(20, Category.HOME, 5999, "Home internet", "Домашний интернет")
        add(21, Category.OTHER_INCOME, 33000, "Design project", "Дизайн-проект", 3)
        add(22, Category.FUN, 2800, "Museum tickets", "Билеты в музей", 2)
        add(23, Category.TRANSPORT, 1530, "Taxi ride", "Такси", 3)
        add(24, Category.DINING, 925, "Corner café", "Кофейня у дома", 2, 3)
        add(24, Category.TRANSFER, 25000, "Travel savings", "На путешествие", destination = 2)
        if (almaty) {
            add(25, Category.GROCERIES, 8640, "Green Bazaar", "Зелёный базар", 2)
        } else {
            add(25, Category.GROCERIES, 8640, "Fresh Market", "Свежие продукты", 2)
        }
        add(26, Category.DINING, 5580, "Dinner downtown", "Ужин в центре")
        add(27, Category.SHOPPING, 7250, "Headphones", "Наушники", 3)
        add(28, Category.GROCERIES, 5875, "Supermarket", "Супермаркет")
        add(29, Category.TRANSPORT, 3275, "Fuel", "Заправка", 2)
        add(30, Category.FUN, 1499, "Streaming subscription", "Подписка на фильмы")
        add(31, Category.DINING, 1800, "Brunch", "Поздний завтрак", 2)
    }
    return Profile(id, name, unit, accounts, members, budgets, entries).validated()
}
