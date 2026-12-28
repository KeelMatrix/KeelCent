package io.github.keelmatrix.keelcent.ui

import android.content.res.Configuration
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.Density
import io.github.keelmatrix.keelcent.Appearance
import io.github.keelmatrix.keelcent.Language
import io.github.keelmatrix.keelcent.R
import io.github.keelmatrix.keelcent.UiPreferences
import io.github.keelmatrix.keelcent.cloud.Right
import io.github.keelmatrix.keelcent.data.*
import java.time.Duration
import java.time.LocalDate
import java.util.Locale
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Exercise real Compose measurement and semantics on a plain activity with no user session. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w320dp-h680dp")
class HostScreenTest {
    private val today = LocalDate.of(2024, 2, 29)
    private val secret = "QA-private-note"
    private val base = Finance.create("QA", MoneyUnit.USD, "Card", -100L)
    private val ledger = base.applyChange(Change.Save(Entry(
        "", Kind.EXPENSE, 123456L, base.categories.first(), base.accounts.single().id,
        null, base.members.single().id, today, LocalName(secret), zone = "UTC", unit = base.unit
    )))

    private fun SemanticsNode.labels(): List<String> = buildList {
        config.getOrNull(SemanticsProperties.Text)?.forEach { add(it.text) }
        config.getOrNull(SemanticsProperties.ContentDescription)?.let { addAll(it) }
        for (child in children) addAll(child.labels())
    }

    private fun SemanticsNode.tab(label: String): SemanticsNode? {
        if (config.getOrNull(SemanticsProperties.Selected) != null && label in labels()) return this
        return children.firstNotNullOfOrNull { it.tab(label) }
    }

    @Test fun englishAndRussianAtNarrowWidth() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        try {
            val activity = controller.get()
            var content by mutableStateOf<@Composable () -> Unit>({})
            lateinit var root: ViewRootForTest
            activity.setContent {
                root = LocalView.current as ViewRootForTest
                content()
            }
            for (locale in listOf(Locale.US, Locale.forLanguageTag("ru-RU"))) for (dark in listOf(false, true)) {
                val localized = activity.createConfigurationContext(Configuration(activity.resources.configuration).apply {
                    setLocale(locale)
                })
                val large = locale.language == "ru"
                fun checkScreen(
                    expected: String, masked: Boolean = false, screen: @Composable () -> Unit
                ) {
                    content = {
                        CompositionLocalProvider(
                            LocalResources provides localized.resources,
                            LocalContext provides localized,
                            LocalConfiguration provides localized.resources.configuration,
                            LocalDensity provides Density(LocalDensity.current.density, if (large) 1.4f else 1f),
                            LocalPrivacyMask provides masked, LocalReportingDay provides today,
                            // Use the synchronous calculation path for this small deterministic fixture.
                            LocalInspectionMode provides true
                        ) {
                            IndigoTheme(dark) {
                                Surface(Modifier.fillMaxSize()) { screen() }
                            }
                        }
                    }
                    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(180))
                    val texts = root.semanticsOwner.unmergedRootSemanticsNode.labels()
                    assertTrue("Missing $expected in $locale", expected in texts)
                    if (masked) assertFalse(texts.any { secret in it || "1234" in it.filter(Char::isDigit) })
                }
                checkScreen("QA") { Home(ledger, today, false, {}, {}, {}, {}, {}) }
                checkScreen(secret) { History(ledger, today, HistoryFilter(), {}, null) }
                checkScreen("••••", true) { History(ledger, today, HistoryFilter(), {}, null) }
                checkScreen(localized.getString(R.string.history_empty)) { History(base, today, HistoryFilter(), {}, null) }
                checkScreen(localized.getString(R.string.add_title)) {
                    AddTransaction(ledger, today, ledger.favorites, {}) {}
                }
                // An owner and a participant can receive the same wallets in different Room row orders.
                val tenge = Account("tenge", LocalName("Tenge"), 0L, unit = MoneyUnit.KZT)
                val owner = base.copy(unit = MoneyUnit.KZT, accounts = listOf(tenge) + base.accounts)
                val participant = owner.copy(accounts = owner.accounts.reversed(), ownerUid = "owner",
                    rights = setOf(Right.VIEW, Right.CREATE), viewerKey = "participant")
                for (profile in listOf(owner, participant)) {
                    checkScreen(localized.getString(R.string.add_account) + " · KZT") {
                        key(profile.viewerKey) { AddTransaction(profile, today, profile.favorites, {}) {} }
                    }
                    val labels = root.semanticsOwner.unmergedRootSemanticsNode.labels()
                    assertTrue("Expected KZT amount and Tenge account", "KZT" in labels && "Tenge" in labels)
                }
                val original = ledger.entries.single().copy(quotes = mapOf(MoneyUnit.KZT to Quote(6000L)))
                for (duplicate in listOf(false, true)) {
                    checkScreen(localized.getString(R.string.add_account) + " · USD") {
                        key(duplicate) {
                            AddTransaction(owner, today, owner.favorites, {}, original, duplicate) {}
                        }
                    }
                }
                checkScreen(localized.getString(R.string.budget_title)) { Budgets(ledger, today, { _, _, _ -> }, {}, {}) }
                checkScreen(localized.getString(R.string.dash_overview)) { Reports(ledger, today) {} }
                for (title in listOf(R.string.dash_split, R.string.dash_trends, R.string.fx_balances,
                    R.string.budgets, R.string.dash_overview)) {
                    val label = localized.getString(title)
                    fun tab() = checkNotNull(root.semanticsOwner.unmergedRootSemanticsNode.tab(label)) {
                        "Missing tab: $label"
                    }
                    assertTrue(tab().config[SemanticsActions.OnClick].action!!.invoke())
                    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))
                    assertTrue(tab().config[SemanticsProperties.Selected])
                }
                checkScreen(localized.getString(R.string.dash_hidden), true) { Reports(ledger, today, masked = true) {} }
                checkScreen(localized.getString(R.string.settings)) {
                    Settings(ledger.copy(ownerUid = "owner", rights = setOf(Right.VIEW)),
                        UiPreferences(Appearance.SYSTEM, Language.SYSTEM, false, ledger.unit)) {}
                }
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
