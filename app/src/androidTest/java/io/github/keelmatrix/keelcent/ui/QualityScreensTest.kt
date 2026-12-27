package io.github.keelmatrix.keelcent.ui

import android.app.Instrumentation
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.view.FrameMetrics
import android.view.PixelCopy
import android.view.Window
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.MonitoringInstrumentation
import androidx.test.runner.intercepting.InterceptingActivityFactory
import io.github.keelmatrix.keelcent.*
import io.github.keelmatrix.keelcent.R
import io.github.keelmatrix.keelcent.cloud.Right
import io.github.keelmatrix.keelcent.data.*
import java.io.File
import java.time.LocalDate
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Opt-in, synthetic rendering only. No account, database, saved filters or production ViewModel. */
@RunWith(AndroidJUnit4::class)
class QualityScreensTest {
    private val runner = InstrumentationRegistry.getInstrumentation() as MonitoringInstrumentation
    private val context = runner.targetContext
    private val args = InstrumentationRegistry.getArguments()
    private val today = LocalDate.of(2024, 2, 29)
    private lateinit var activity: ComponentActivity
    private enum class Screen { HOME, HISTORY, EMPTY, ENTRY, EDIT, BUDGETS, SETTINGS }

    @Suppress("DEPRECATION") // Substitute the activity before its onCreate opens the ledger.
    private fun host(): ComponentActivity {
        runner.interceptActivityUsing(object : InterceptingActivityFactory {
            override fun shouldIntercept(loader: ClassLoader, name: String, intent: Intent) =
                name == MainActivity::class.java.name
            override fun create(loader: ClassLoader, name: String, intent: Intent) = ComponentActivity()
        })
        return try {
            val intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            (runner.startActivitySync(intent) as ComponentActivity).also {
                check(it.javaClass == ComponentActivity::class.java)
            }
        } finally {
            runner.useDefaultInterceptingActivityFactory()
        }
    }

    private fun fixture(rows: Int): Profile {
        val p = Finance.create("Travel and household expenses", MoneyUnit.USD, "Everyday card", 250_000)
        val entries = List(rows) { i ->
            Entry("sample-$i", Kind.EXPENSE, if (i == 0) 98_765_432_109_876L else 100L + i % 3000,
                p.categories[i % 6], p.accounts.single().id, null, p.members.single().id,
                today.minusDays(i / 12L), LocalName("Sample $i", "Пример $i"),
                zone = "UTC", unit = p.unit)
        }
        return p.copy(entries = entries, budgets = mapOf(p.categories[1] to 250_000L),
            budgetUnits = mapOf(p.categories[1] to p.unit))
    }

    @Test fun majorScreens() {
        assumeTrue(args.getString("qualityScreens") == "true")
        require(context.packageName in setOf("io.github.keelmatrix.keelcent.debug", "io.github.keelmatrix.keelcent.debug2"))
        val rows = (args.getString("rows")?.toInt() ?: 5000).also { require(it in 100..100_000) }
        val ledger = fixture(rows)
        val empty = ledger.copy(entries = emptyList())
        val reader = ledger.copy(ownerUid = "owner", rights = setOf(Right.VIEW))
        var screen by mutableStateOf(Screen.HOME)
        var masked by mutableStateOf(false)
        var narrow by mutableStateOf(false)
        var submitted by mutableStateOf<Entry?>(null)
        activity = host()
        try {
            runner.runOnMainSync {
                activity.enableEdgeToEdge()
                activity.setContent {
                    val locale = if (narrow) Locale.forLanguageTag("ru-RU") else Locale.US
                    val localized = remember(locale) {
                        activity.createConfigurationContext(Configuration(activity.resources.configuration).apply {
                            setLocale(locale)
                        })
                    }
                    CompositionLocalProvider(
                        LocalContext provides localized, LocalResources provides localized.resources,
                        LocalConfiguration provides localized.resources.configuration,
                        LocalDensity provides Density(LocalDensity.current.density, if (narrow) 1.4f else 1f),
                        LocalReportingDay provides today, LocalPrivacyMask provides masked
                    ) {
                        IndigoTheme(narrow) {
                            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                                Box(Modifier.safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
                                    val width = if (narrow) Modifier.width(320.dp) else Modifier.fillMaxWidth()
                                    Column(width.fillMaxHeight()) {
                                        key(screen, narrow) {
                                            Box(Modifier.weight(1f)) {
                                                when (screen) {
                                                    Screen.HOME -> Home(ledger, today, masked, { masked = !masked },
                                                        {}, {}, { screen = Screen.HISTORY }, {})
                                                    Screen.HISTORY, Screen.EMPTY -> History(
                                                        if (screen == Screen.EMPTY) empty else ledger,
                                                        today, HistoryFilter(), {}, null, onExport = {})
                                                    Screen.ENTRY, Screen.EDIT -> AddTransaction(ledger, today,
                                                        ledger.favorites, {}, initial = if (screen == Screen.EDIT)
                                                            ledger.entries.first() else null) { submitted = it }
                                                    Screen.BUDGETS -> Budgets(ledger, today, { _, _, _ -> }, {}, {})
                                                    Screen.SETTINGS -> Settings(reader,
                                                        UiPreferences(Appearance.DARK, Language.RUSSIAN, false, ledger.unit),
                                                        onFiles = {}) {}
                                                }
                                            }
                                            if (screen != Screen.ENTRY && screen != Screen.EDIT) {
                                                BottomTabs(when (screen) {
                                                    Screen.HISTORY, Screen.EMPTY -> Page.HISTORY
                                                    Screen.SETTINGS -> Page.SETTINGS
                                                    else -> Page.HOME
                                                }, {}, if (screen == Screen.SETTINGS) null else ({ screen = Screen.ENTRY }))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            val english = Locale.US
            val russian = Locale.forLanguageTag("ru-RU")
            fun label(id: Int, locale: Locale = english) = activity.createConfigurationContext(
                Configuration(activity.resources.configuration).apply { setLocale(locale) }
            ).getString(id)
            fun show(next: Screen, small: Boolean = false, hidden: Boolean = false) {
                runner.runOnMainSync { narrow = small; masked = hidden; screen = next }
            }
            val hide = label(R.string.hide_balance)
            capture("home", hide)
            tap(hide)
            capture("masked", label(R.string.show_balance))
            check(find(formatMoney(ledger.balances.getValue(ledger.unit), ledger.unit, english)) == null)
            show(Screen.HISTORY, hidden = true)
            capture("private-history", "••••")
            check(find("Sample 0") == null)
            show(Screen.HISTORY)
            capture("history", "Sample 0")
            measureScroll(rows)
            show(Screen.EMPTY)
            capture("empty", label(R.string.history_empty))
            tap(label(R.string.new_transaction))
            capture("entry", label(R.string.add_title))
            tap("5")
            val save = context.createConfigurationContext(Configuration(context.resources.configuration).apply {
                setLocale(english)
            }).getString(R.string.add_save_amount, formatMoney(500, ledger.unit, english))
            tap(save)
            check(submitted?.amount == 500L && submitted?.kind == Kind.EXPENSE)
            show(Screen.EDIT, small = true)
            capture("edit-ru", label(R.string.tx_edit_title, russian))
            show(Screen.BUDGETS, small = true)
            capture("budget-ru", label(R.string.bp_versions, russian))
            tap(label(R.string.bp_versions, russian))
            capture("limits-ru", label(R.string.bp_original, russian) + " · " + label(R.string.bp_month, russian))
            show(Screen.SETTINGS, small = true)
            capture("settings-ru", label(R.string.settings, russian))
            check(find(label(R.string.categories, russian)) == null)
            check(find(label(R.string.new_transaction, russian)) == null)
            show(Screen.HOME, small = true)
            capture("home-ru", label(R.string.hide_balance, russian))
            marker("screens=11 enLight ruDark320dpFont140 masked restricted keypad")
        } finally {
            runner.runOnMainSync { activity.finish() }
        }
    }

    private fun marker(message: String) {
        runner.sendStatus(0, Bundle().apply {
            putString(Instrumentation.REPORT_KEY_STREAMRESULT, "\nM9_UI $message\n")
        })
    }

    private fun find(label: String? = null): AccessibilityNodeInfo? {
        val root = runner.uiAutomation.rootInActiveWindow ?: return null
        if (root.packageName != context.packageName) return null
        fun visit(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (label == null) {
                if (node.isScrollable && node.actionList.contains(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD))
                    return node
            } else if (node.text?.toString()?.lineSequence()?.any { it == label } == true ||
                node.contentDescription?.toString() == label) return node
            for (i in 0 until node.childCount) visit(node.getChild(i) ?: continue)?.let { return it }
            return null
        }
        return visit(root)
    }

    private fun waitFor(label: String? = null): AccessibilityNodeInfo {
        repeat(60) { retry ->
            // UiAutomation can keep the previous Compose tree after a fast screen change.
            if (retry > 0 && retry % 5 == 0 && android.os.Build.VERSION.SDK_INT >= 34)
                runner.uiAutomation.clearCache()
            find(label)?.let { return it }
            Thread.sleep(100)
        }
        error("Missing synthetic control $label")
    }

    private fun tap(label: String) {
        var node = waitFor(label)
        while (!node.isClickable) node = checkNotNull(node.parent)
        check(node.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        runner.waitForIdleSync()
        Thread.sleep(280)
    }

    private fun capture(name: String, label: String) {
        waitFor(label)
        runner.waitForIdleSync()
        Thread.sleep(350)
        // A persistent tab label can match both screens. Refresh before negative assertions too.
        if (android.os.Build.VERSION.SDK_INT >= 34) runner.uiAutomation.clearCache()
        waitFor(label)
        if (args.getString("capture") != "true") return
        val view = activity.window.decorView
        val image = Bitmap.createBitmap(540, view.height * 540 / view.width, Bitmap.Config.ARGB_8888)
        val done = CountDownLatch(1)
        var result = -1
        PixelCopy.request(activity.window, image, { result = it; done.countDown() }, Handler(Looper.getMainLooper()))
        check(done.await(4, TimeUnit.SECONDS) && result == PixelCopy.SUCCESS)
        File(context.cacheDir, "quality-$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        image.recycle()
    }

    private fun measureScroll(rows: Int) {
        val frames = ConcurrentLinkedQueue<Long>()
        val dropped = AtomicInteger()
        val worker = HandlerThread("synthetic-frames").apply { start() }
        val listener = Window.OnFrameMetricsAvailableListener { _, frame, lost ->
            dropped.addAndGet(lost)
            frames.add(frame.getMetric(FrameMetrics.TOTAL_DURATION))
        }
        val start = SystemClock.elapsedRealtime()
        runner.runOnMainSync { activity.window.addOnFrameMetricsAvailableListener(listener, Handler(worker.looper)) }
        try {
            repeat(5) {
                // A horizontal filter strip also exposes ACTION_SCROLL_FORWARD. Exercise the
                // actual ledger viewport with a vertical drag instead of relying on node order.
                check(runner.uiAutomation.rootInActiveWindow?.packageName == context.packageName)
                val view = activity.window.decorView
                val down = SystemClock.uptimeMillis()
                for (i in 0..12) {
                    val action = when (i) {
                        0 -> android.view.MotionEvent.ACTION_DOWN
                        12 -> android.view.MotionEvent.ACTION_UP
                        else -> android.view.MotionEvent.ACTION_MOVE
                    }
                    val event = android.view.MotionEvent.obtain(down, SystemClock.uptimeMillis(), action,
                        view.width * .5f, view.height * (.76f - i * .033f), 0)
                    event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
                    try { runner.sendPointerSync(event) } finally { event.recycle() }
                    Thread.sleep(20)
                }
                Thread.sleep(430)
            }
            runner.waitForIdleSync()
            check(find("Sample 0")?.isVisibleToUser != true)
        } finally {
            runner.runOnMainSync { activity.window.removeOnFrameMetricsAvailableListener(listener) }
            worker.quitSafely()
            worker.join(2000)
        }
        val ms = frames.filter { it > 0 }.map { it / 1_000_000.0 }.sorted()
        check(ms.isNotEmpty())
        val runtime = Runtime.getRuntime()
        val used = (runtime.totalMemory() - runtime.freeMemory()) / 1024 / 1024
        marker(String.format(Locale.ROOT,
            "rows=%d actions=5 elapsedMs=%d frames=%d p50Ms=%.2f p95Ms=%.2f over16ms=%d missedSamples=%d javaHeapMiB=%d",
            rows, SystemClock.elapsedRealtime() - start, ms.size, ms[ms.size / 2], ms[ms.size * 95 / 100],
            ms.count { it > 16.67 }, dropped.get(), used))
    }
}
