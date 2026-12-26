package io.github.keelmatrix.keelcent.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import io.github.keelmatrix.keelcent.Appearance
import io.github.keelmatrix.keelcent.Language
import io.github.keelmatrix.keelcent.UiPreferences
import io.github.keelmatrix.keelcent.data.*
import java.time.LocalDate
import java.time.LocalTime

private val day = LocalDate.of(2026, 10, 25)

// Two independent preview households with locally priced purchases. No sample code runs at launch.
private fun previewLedger(russian: Boolean): Profile {
    val unit = if (russian) MoneyUnit.KZT else MoneyUnit.USD
    fun text(en: String, ru: String) = if (russian) ru else en
    fun amount(dollars: String, tenge: String) = requireNotNull(unit.parse(text(dollars, tenge)))
    val initial = Finance.create(text("Household", "Дом в Алматы"), unit,
        text("Daily card", "Основная карта"), amount("1230.21", "480640"))
    val savings = Account("savings", LocalName(text("Savings", "Сбережения")), amount("6350", "1710250"), unit = unit)
    val partner = Member("partner", LocalName(text("Mia", "Дана")))
    val owner = initial.members.single().copy(name = LocalName(text("Alex", "Аян")))
    fun category(symbol: Symbol) = if (symbol == Symbol.TRANSFER) Category.TRANSFER
        else initial.categories.first { it.icon == symbol }
    var ledger = initial.copy(
        accounts = initial.accounts + savings,
        members = listOf(owner, partner),
        budgets = mapOf(
            category(Symbol.HOME) to amount("1850", "280000"),
            category(Symbol.GROCERIES) to amount("650", "125000"),
            category(Symbol.DINING) to amount("420", "70000"),
            category(Symbol.TRANSPORT) to amount("300", "45000"),
            category(Symbol.SHOPPING) to amount("380", "62000"),
        )
    )
    ledger = ledger.copy(budgetUnits = ledger.budgets.keys.associateWith { unit })
    fun record(days: Long, symbol: Symbol, value: Long, note: String = "", payer: Member = owner) {
        val c = category(symbol)
        ledger = Finance.save(ledger, Entry(
            id = "", kind = c.kind, unit = unit, amount = value, category = c, accountId = initial.accounts.single().id,
            toAccountId = savings.id.takeIf { c.kind == Kind.TRANSFER }, memberId = payer.id,
            date = day.minusDays(days), note = LocalName(note), time = LocalTime.of(12, 30),
            zone = text("America/New_York", "Asia/Almaty")
        ))
    }
    record(0, Symbol.GROCERIES, amount("86.40", "19180"), text("Fresh Market", "Зелёный базар"), partner)
    record(1, Symbol.TRANSFER, amount("250", "50000"), text("Travel savings", "На путешествие"))
    record(1, Symbol.DINING, amount("9.25", "1820"), text("Corner café", "Кофейня у дома"), partner)
    record(2, Symbol.TRANSPORT, amount("15.30", "2430"), text("Taxi ride", "Такси"))
    record(3, Symbol.FUN, amount("28", "11000"), text("Museum tickets", "Билеты в музей"), partner)
    record(5, Symbol.DINING, amount("174.90", "22190"), text("Birthday dinner", "День рождения"))
    record(8, Symbol.GROCERIES, amount("135.68", "37060"), text("Weekly groceries", "Продукты на неделю"))
    record(11, Symbol.SHOPPING, amount("178.50", "46200"), text("Winter jacket", "Куртка"), partner)
    record(18, Symbol.GROCERIES, amount("122.05", "31880"), text("Farmers’ market", "Ярмарка"))
    record(22, Symbol.HOME, amount("1720", "243000"), text("Rent", "Аренда"))
    record(24, Symbol.SALARY, amount("4850", "862000"))
    record(30, Symbol.GROCERIES, amount("420.60", "81350"), payer = partner)
    record(37, Symbol.SHOPPING, amount("330", "54500"))
    record(41, Symbol.DINING, amount("185.90", "32000"))
    record(52, Symbol.HOME, amount("1720", "243000"))
    record(54, Symbol.SALARY, amount("4850", "862000"))
    return ledger
}

@Composable
private fun Phone(tab: Page?, dark: Boolean, content: @Composable (Profile) -> Unit) {
    IndigoTheme(dark) {
        Surface(color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize()) {
                val russian = appLocale().language == "ru"
                Box(Modifier.weight(1f)) { content(remember(russian) { previewLedger(russian) }) }
                if (tab != null) BottomTabs(tab, {}, {})
            }
        }
    }
}

@Preview(widthDp = 384, heightDp = 774, locale = "en")
@Composable
fun HomeLight() = Phone(Page.HOME, false) {
    Home(it, day, false, {}, {}, {}, {}, {})
}

@Preview(widthDp = 360, heightDp = 740, locale = "ru")
@Composable
fun HomeDark() = Phone(Page.HOME, true) {
    Home(it, day, false, {}, {}, {}, {}, {})
}

@Preview(widthDp = 360, heightDp = 740, locale = "ru")
@Composable
fun AddLight() = Phone(null, false) {
    AddTransaction(it, day, it.favorites, {}) {}
}

@Preview(widthDp = 384, heightDp = 774, locale = "en")
@Composable
fun AddDark() = Phone(null, true) {
    AddTransaction(it, day, it.favorites, {}) {}
}

@Preview(widthDp = 384, heightDp = 774, locale = "ru")
@Composable
fun ReportsLight() = Phone(Page.REPORTS, false) {
    Reports(it, day) { }
}

@Preview(widthDp = 384, heightDp = 774, locale = "en")
@Composable
fun HistoryDark() = Phone(Page.HISTORY, true) {
    History(it, day, HistoryFilter(), {}, null)
}

@Preview(widthDp = 360, heightDp = 740, locale = "ru")
@Composable
fun SettingsDark() = Phone(Page.SETTINGS, true) {
    Settings(it, UiPreferences(Appearance.DARK, Language.RUSSIAN, false, MoneyUnit.USD)) {}
}

@Preview(widthDp = 360, heightDp = 740, locale = "ru")
@Composable
fun BudgetsLight() = Phone(Page.SETTINGS, false) {
    Budgets(it, day, { _, _, _ -> }, {}, {})
}

@Preview(widthDp = 360, heightDp = 740, locale = "ru")
@Composable
fun AddSingle() = IndigoTheme(false) {
    Surface(color = MaterialTheme.colorScheme.background) {
        val profile = remember { Finance.create("Личные", MoneyUnit.JPY, "Карта", 0) }
        AddTransaction(profile, day, profile.favorites, {}) {}
    }
}

@Preview(widthDp = 384, heightDp = 774, locale = "en")
@Composable
fun EditExpense() = Phone(null, false) {
    AddTransaction(it, day, it.favorites, {}, initial = it.entries.first()) {}
}

private fun Profile.travel(): Profile {
    val wallet = Account("yen", LocalName("JPY"), 12500, unit = MoneyUnit.JPY)
    val original = entries.first { it.kind == Kind.EXPENSE }
    val foreign = original.copy(id = "", amount = 1255, unit = MoneyUnit.EUR, accountId = wallet.id,
        revision = 0, note = LocalName("Café"))
    return Finance.save(copy(accounts = accounts + wallet), foreign)
}

@Preview(widthDp = 360, heightDp = 740, locale = "ru")
@Composable
fun ForeignExpense() = Phone(null, true) {
    val profile = remember(it) { it.travel() }
    AddTransaction(profile, day, profile.favorites, {},
        initial = profile.entries.first { row -> row.unit == MoneyUnit.EUR }) {}
}

@Preview(widthDp = 360, heightDp = 740, locale = "en")
@Composable
fun MultiHome() = Phone(Page.HOME, false) {
    Home(remember(it) { it.travel() }, day, false, {}, {}, {}, {}, {})
}

@Preview(widthDp = 360, heightDp = 740, locale = "ru")
@Composable
fun MultiReport() = Phone(Page.REPORTS, true) {
    Reports(remember(it) { it.travel() }, day) {}
}
