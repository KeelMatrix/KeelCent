package io.github.keelmatrix.keelcent.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import io.github.keelmatrix.keelcent.Appearance
import io.github.keelmatrix.keelcent.Language
import io.github.keelmatrix.keelcent.UiPreferences
import io.github.keelmatrix.keelcent.data.*
import java.time.LocalDate

private val day = LocalDate.of(2026, 10, 25)

@Composable
private fun Phone(tab: Page?, dark: Boolean, content: @Composable (Profile) -> Unit) {
    IndigoTheme(dark) {
        Surface(color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f)) { content(SampleRepository(day).profiles.first()) }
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
    Home(it.displayedIn(MoneyUnit.KZT), day, false, {}, {}, {}, {}, {})
}

@Preview(widthDp = 360, heightDp = 740, locale = "ru")
@Composable
fun AddLight() = Phone(null, false) {
    AddTransaction(it, day, listOf(Category.GROCERIES, Category.DINING, Category.TRANSPORT, Category.SHOPPING), {}, {})
}

@Preview(widthDp = 384, heightDp = 774, locale = "en")
@Composable
fun AddDark() = Phone(null, true) {
    AddTransaction(it, day, listOf(Category.GROCERIES, Category.DINING, Category.TRANSPORT, Category.SHOPPING), {}, {})
}

@Preview(widthDp = 384, heightDp = 774, locale = "ru")
@Composable
fun ReportsLight() = Phone(Page.REPORTS, false) {
    Reports(it, day) { _, _, _, _ -> }
}

@Preview(widthDp = 384, heightDp = 774, locale = "en")
@Composable
fun HistoryDark() = Phone(Page.HISTORY, true) {
    History(it, day, HistoryFilter(), {}, null)
}

@Preview(widthDp = 360, heightDp = 740, locale = "ru")
@Composable
fun SettingsDark() = Phone(Page.SETTINGS, true) {
    Settings(it, UiPreferences(Appearance.DARK, Language.RUSSIAN, emptyList(), false)) {}
}

@Preview(widthDp = 360, heightDp = 740, locale = "ru")
@Composable
fun BudgetsLight() = Phone(Page.SETTINGS, false) {
    Budgets(it.displayedIn(MoneyUnit.KZT), day, { _, _ -> }, {}, {})
}
