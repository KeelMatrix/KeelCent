package io.github.keelmatrix.keelcent.ui

import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.keelmatrix.keelcent.MainActivity
import io.github.keelmatrix.keelcent.R
import io.github.keelmatrix.keelcent.data.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDate
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Opt-in rendering and navigation check. No fixture is inserted into Room or linked for sync. */
@RunWith(AndroidJUnit4::class)
class ReportScreenTest {
    private val runner = InstrumentationRegistry.getInstrumentation()
    private val today = LocalDate.of(2024, 2, 29)
    private val context = runner.targetContext
    private lateinit var activity: MainActivity
    private val usd = MoneyUnit.USD

    private fun profile(): Profile {
        val p = Finance.create("Test", usd, "Everyday", 81500)
        val account = p.accounts.first().id
        val payer = p.members.first().copy(name = LocalName("Alex", "Алексей"))
        val other = Member("guest", LocalName("Anna", "Анна"))
        val group = p.categories.filter { it.kind == Kind.EXPENSE }
        val salary = p.categories.first { it.kind == Kind.INCOME }
        fun item(i: Int, category: Category, amount: Long, key: String) = Entry(
            key, category.kind, amount, category, account, null, if (i % 3 == 0) other.id else payer.id,
            today.minusDays(i.toLong()), LocalName(""), zone = "UTC", unit = usd)
        val entries = (0..54).map { i ->
            item(i, group[i % 5], 123L + (i * 1733L % 6700), "sample-$i")
        } + item(25, salary, 245000, "salary") + item(53, salary, 207500, "previous")
        return p.copy(entries = entries.sortedByDescending { it.date }, members = listOf(payer, other),
            accounts = listOf(p.accounts.single().copy(name = LocalName("Everyday", "Карта"))),
            budgets = mapOf(group.first() to 25000L), budgetUnits = mapOf(group.first() to usd),
            creators = entries.associate { it.id to "first" }, creatorLabels = mapOf("first" to "Alex"))
    }

    @Test fun dashboard() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("reportScreens") == "true")
        val p = profile()
        activity = runner.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        try {
            val auto = runner.uiAutomation
            fun find(node: AccessibilityNodeInfo, label: String): AccessibilityNodeInfo? {
                if (node.text?.toString() == label || node.contentDescription?.toString() == label) return node
                for (i in 0 until node.childCount) {
                    val child = node.getChild(i) ?: continue
                    find(child, label)?.let { return it }
                }
                return null
            }
            fun control(label: String): AccessibilityNodeInfo? {
                val root = auto.rootInActiveWindow ?: return null
                if (root.packageName != context.packageName) return null
                return find(root, label)
            }
            fun waitFor(label: String): AccessibilityNodeInfo {
                repeat(35) {
                    control(label)?.let { return it }
                    Thread.sleep(120)
                }
                val flags = listOf("Net cash flow", "Overview", "History", "Breakdown", "Transactions",
                    "Spending over time", "Trends", "Earlier point").filter { control(it) != null }
                error("Missing synthetic control $label, visible sections $flags")
            }
            fun tap(label: String) {
                runner.waitForIdleSync()
                repeat(4) {
                    var node = waitFor(label)
                    while (!node.isClickable) node = checkNotNull(node.parent)
                    if (node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                        runner.waitForIdleSync()
                        Thread.sleep(600)
                        return
                    }
                    Thread.sleep(200)
                }
                error("Could not invoke synthetic control: " + label)
            }
            val ready = mutableStateOf(false)
            val mode = mutableIntStateOf(0)
            val drill = mutableStateOf<HistoryFilter?>(null)
            runner.runOnMainSync {
                activity.setContent {
                    val russian = mode.intValue % 2 == 1
                    val dark = mode.intValue in 1..2
                    val locale = if (russian) Locale.forLanguageTag("ru-RU") else Locale.US
                    val localized = remember(locale) {
                        activity.createConfigurationContext(Configuration(activity.resources.configuration)
                            .apply { setLocale(locale) })
                    }
                    CompositionLocalProvider(
                        LocalContext provides localized, LocalResources provides localized.resources,
                        LocalConfiguration provides localized.resources.configuration, LocalReportingDay provides today
                    ) {
                        key(mode.intValue) {
                            IndigoTheme(dark) {
                                val holder = rememberSaveableStateHolder()
                                Surface(color = MaterialTheme.colorScheme.background) {
                                    Column(Modifier.safeDrawingPadding().fillMaxSize()) {
                                        Box(Modifier.weight(1f)) {
                                            val filter = drill.value
                                            if (filter == null) holder.SaveableStateProvider("reports") {
                                                Reports(p, today) { drill.value = it }
                                            } else History(p, today, filter, {}, { drill.value = null })
                                        }
                                        BottomTabs(if (drill.value == null) Page.REPORTS else Page.HISTORY, {}, {})
                                    }
                                }
                                SideEffect { ready.value = true }
                            }
                        }
                    }
                }
            }
            fun capture(file: String, label: String) {
                waitFor(label)
                runner.waitForIdleSync()
                Thread.sleep(530)
                check(ready.value && control(label) != null)
                if (args.getString("capture") != "true") return
                val view = activity.window.decorView
                val image = Bitmap.createBitmap(540, view.height * 540 / view.width, Bitmap.Config.ARGB_8888)
                val done = CountDownLatch(1)
                var result = -1
                PixelCopy.request(activity.window, image, { result = it; done.countDown() }, Handler(Looper.getMainLooper()))
                check(done.await(4, TimeUnit.SECONDS) && result == PixelCopy.SUCCESS)
                File(context.cacheDir, "report-$file.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
                image.recycle()
            }
            capture("overview", "Net cash flow")
            tap("Breakdown")
            capture("split", "Transactions")
            tap("Transactions")
            check(drill.value?.entries(p)?.size == 29)
            capture("history", "History")
            tap("Back")
            check(drill.value == null) { "The History return control did not clear the drill" }
            capture("returned", "Transactions")
            tap("Trends")
            capture("trend", "Spending over time")
            tap("Earlier point")
            tap("Feb 28, 2024")
            check(drill.value?.entries(p)?.single()?.id == "sample-1")
            waitFor("History")
            tap("Back")
            waitFor("Spending over time")
            tap("Balances")
            capture("balance", "Account balance")
            tap("Budgets")
            capture("budgets", "Selected period")
            tap("Overview")
            tap("Filters")
            tap("Transaction type")
            tap("Expense")
            tap("Apply")
            waitFor("Reset")
            tap("Net cash flow")
            check(drill.value?.entries(p)?.size == 29)
            tap("Back")
            tap("Reset")
            tap("This month")
            tap("Yesterday")
            tap("Net cash flow")
            check(drill.value?.entries(p)?.single()?.id == "sample-1")
            runner.runOnMainSync { drill.value = null }
            runner.runOnMainSync { mode.intValue = 1 }
            capture("ru-dark", "Чистый денежный поток")
            tap("Динамика")
            capture("ru-trend", "Динамика расходов")
            runner.runOnMainSync { mode.intValue = 2 }
            capture("en-dark", "Net cash flow")
            runner.runOnMainSync { mode.intValue = 3 }
            capture("ru-light", "Чистый денежный поток")
        } finally {
            runner.runOnMainSync { activity.finish() }
        }
    }
}
