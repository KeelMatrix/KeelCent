package io.github.keelmatrix.keelcent.ui

import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.MonitoringInstrumentation
import androidx.test.runner.intercepting.InterceptingActivityFactory
import io.github.keelmatrix.keelcent.MainActivity
import io.github.keelmatrix.keelcent.data.*
import io.github.keelmatrix.keelcent.portability.*
import io.github.keelmatrix.keelcent.storage.KeelDatabase
import io.github.keelmatrix.keelcent.storage.LedgerStore
import java.io.File
import java.time.LocalDate
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Opt in with fileScreens=true. Only capture the synthetic window if capture=true. */
@RunWith(AndroidJUnit4::class)
class FileScreenTest {
    private val runner = InstrumentationRegistry.getInstrumentation() as MonitoringInstrumentation
    private val context = runner.targetContext
    private val args = InstrumentationRegistry.getArguments()

    // Substitute an empty host before onCreate so the regular app and its database never start.
    @Suppress("DEPRECATION") // Intercept before onCreate so no user ledger is opened.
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

    /** Only the random fixture name may be selected. Never walk the tree of the user's files. */
    internal fun withLocalDocument(fixture: String, write: Boolean, use: (Uri) -> Unit) {
        require(fixture.matches(Regex("M8-[a-f0-9]{16}")))
        val name = "$fixture.json"
        val initial = DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Documents/$fixture")
        val intent = if (write) createFileIntent(name, null) else
            androidx.activity.result.contract.ActivityResultContracts.OpenDocument().createIntent(
                context, arrayOf("application/json", "text/plain", "application/octet-stream"))
        intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI, initial)
        intent.putExtra(Intent.EXTRA_LOCAL_ONLY, true)
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        val activity = host()
        try {
            val returned = CountDownLatch(1)
            var picked: Uri? = null
            val launcher = activity.activityResultRegistry.register(UUID.randomUUID().toString(),
                androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()) {
                if (it.resultCode == android.app.Activity.RESULT_OK) picked = it.data?.data
                returned.countDown()
            }
            runner.runOnMainSync { launcher.launch(intent) }
            val auto = runner.uiAutomation
            val deadline = android.os.SystemClock.elapsedRealtime() + 45_000
            var clicked = false
            // Use an empty test folder without searching unrelated documents.
            while (!returned.await(250, TimeUnit.MILLISECONDS) && android.os.SystemClock.elapsedRealtime() < deadline) {
                if (clicked) continue
                val root = auto.rootInActiveWindow ?: continue
                if (root.packageName?.toString() !in setOf("com.android.documentsui", "com.google.android.documentsui")) continue
                val file = root.findAccessibilityNodeInfosByText(fixture).firstOrNull {
                    if (write) it.isEditable && it.text?.toString() in setOf(name, fixture)
                    else it.text?.toString() == name && !it.isEditable
                } ?: continue
                if (write) {
                    val button = root.findAccessibilityNodeInfosByViewId("android:id/button1").firstOrNull {
                        it.isEnabled && it.text?.toString()?.lowercase() in setOf("save", "сохранить")
                    } ?: continue
                    clicked = button.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                } else {
                    // DocumentsUI can wrap a title in several non-clickable layouts.
                    val row = generateSequence(file) { it.parent }
                        .takeWhile { it.viewIdResourceName?.endsWith(":id/dir_list") != true }
                        .firstOrNull { it.isClickable && it.isEnabled } ?: continue
                    clicked = row.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                }
            }
            runner.runOnMainSync { launcher.unregister() }
            val uri = checkNotNull(picked) { "No local test document returned" }
            require(uri.scheme == "content" && uri.authority in setOf(
                "com.android.externalstorage.documents", "com.android.providers.downloads.documents"))
            val resolver = context.contentResolver
            val matches = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null, null, null)?.use {
                it.moveToFirst() && it.getString(0) == name && (!write || !it.isNull(1) && it.getLong(1) == 0L)
            }
            require(matches == true) { "Unexpected fixture name or size" }
            // The activity owns the temporary URI grant for this operation.
            use(uri)
        } finally {
            runner.runOnMainSync { activity.finish() }
        }
    }

    /** Launch only system activities with generated data. Never query recent files or choose a recipient. */
    @Test fun systemDocuments() {
        assumeTrue(args.getString("systemDocuments") == "true")
        require(context.packageName.endsWith(".debug") || context.packageName.endsWith(".debug2"))
        val activity = host()
        val auto = runner.uiAutomation
        val directory = File(context.cacheDir, "invitation-qr").apply { mkdirs() }
        val fixture = File.createTempFile("qa-", ".json", directory)
        fun launch(intent: Intent, chooser: Boolean) {
            val returned = CountDownLatch(1)
            val result = java.util.concurrent.atomic.AtomicInteger(1)
            val launcher = activity.activityResultRegistry.register(UUID.randomUUID().toString(),
                androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()) {
                result.set(it.resultCode)
                returned.countDown()
            }
            runner.runOnMainSync { launcher.launch(intent) }
            fun systemWindow(): Boolean {
                val name = auto.rootInActiveWindow?.packageName?.toString() ?: return false
                return if (chooser) name in setOf("android", "com.android.intentresolver", "com.google.android.intentresolver")
                else name in setOf("com.android.documentsui", "com.google.android.documentsui")
            }
            check((1..75).any { Thread.sleep(100); systemWindow() }) { "System document or chooser window missing" }
            Thread.sleep(500)
            // The first Back can dismiss the filename keyboard.
            for (attempt in 1..3) {
                if (returned.count == 0L || !systemWindow()) break
                check(auto.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK))
                if (returned.await(1200, TimeUnit.MILLISECONDS)) break
            }
            check(returned.await(5, TimeUnit.SECONDS) && result.get() == android.app.Activity.RESULT_CANCELED)
            runner.runOnMainSync { launcher.unregister() }
        }
        try {
            fixture.writeText("{}")
            val uri = FileProvider.getUriForFile(context, context.packageName + ".invitation-files", fixture)
            launch(createFileIntent(backupName(), null), false)
            launch(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
                .createIntent(context, arrayOf("application/json")), false)
            launch(shareFileIntent(uri, null), true)
        } finally {
            fixture.delete()
            runner.runOnMainSync { activity.finish() }
        }
    }

    @Test fun fileScreens() {
        assumeTrue(args.getString("fileScreens") == "true")
        require(context.packageName in setOf("io.github.keelmatrix.keelcent.debug", "io.github.keelmatrix.keelcent.debug2"))
        val name = "m8-ui-${UUID.randomUUID()}.db"
        require(!context.getDatabasePath(name).exists())
        val dir = File(context.cacheDir, "invitation-qr")
        check(dir.isDirectory || dir.mkdirs())
        val file = File.createTempFile("m8-ui-", ".json", dir)
        val uri = FileProvider.getUriForFile(context, context.packageName + ".invitation-files", file)
        val db = KeelDatabase.open(context, name)
        val scope = MainScope()
        val activity = host()
        try {
            val ledger = LedgerStore(db)
            val p = runBlocking(Dispatchers.IO) {
                ledger.create("Travel", MoneyUnit.USD, "Card", 40000)
                for (kind in listOf(Kind.EXPENSE, Kind.INCOME)) {
                    val profile = ledger.profiles.first().single()
                    val category = profile.categories.first { it.kind == kind }
                    ledger.change(profile, Change.Save(Entry("", kind, 1250, category,
                        profile.accounts.single().id, null, profile.members.single().id,
                        LocalDate.of(2024, 2, 29), LocalName(if (kind == Kind.INCOME) "=1+2"
                            else "Обед, \"чай\"; кофе\nвторая строка"), unit = MoneyUnit.USD)))
                }
                ledger.profiles.first().single()
            }
            // Optional synthetic interoperability fixtures. No profile or file from the user workspace.
            if (args.getString("capture") == "true") {
                for (format in listOf(ExportFormat.CSV_COMMA, ExportFormat.CSV_SEMICOLON)) {
                    File(context.cacheDir, "files-${format.name}.csv").outputStream().use {
                        TransactionExport.write(it, p, HistoryFilter(), format)
                    }
                }
            }
            val files = DataFiles(p, HistoryFilter(kind = Kind.EXPENSE), scope, DocumentIO(context.contentResolver,
                context.cacheDir), PortableStore(db, null, p, { true }), RestoreStore(db, null),
                active = { true }, selected = {}, names = { listOf("Travel") })
            val russian = mutableStateOf(false)
            runner.runOnMainSync {
                activity.enableEdgeToEdge()
                files.refresh()
                activity.setContent {
                    val dark = russian.value
                    val localized = remember(dark) {
                        activity.createConfigurationContext(Configuration(activity.resources.configuration).apply {
                            setLocale(if (dark) Locale.forLanguageTag("ru-RU") else Locale.US)
                        })
                    }
                    CompositionLocalProvider(LocalContext provides localized, LocalResources provides localized.resources,
                        LocalConfiguration provides localized.resources.configuration) {
                        IndigoTheme(dark) {
                            FileContent(files, p, false, close = { files.open(FilePage.MENU) },
                                save = { files.chooseDestination { intent ->
                                    check(intent.action == Intent.ACTION_CREATE_DOCUMENT)
                                    activity.window.decorView.post { files.save(uri) }
                                } },
                                open = { files.read(uri, false, "Copy") }, share = {})
                        }
                    }
                }
            }
            waitFor("Device-only profile")
            waitFor("Transactions · 1")
            tap("JSON")
            check(files.format == ExportFormat.JSON)
            capture(activity, "export", "Export transactions")
            tap("Choose location and save")
            waitFor("File saved")
            val selected = org.json.JSONObject(file.readText()).getJSONArray("transactions")
            check(selected.length() == 1 && selected.getJSONObject(0).getString("type") == "EXPENSE")
            tap("Done")
            waitFor("Data and backup")
            runner.runOnMainSync { russian.value = true }
            tap("Создать резервную копию")
            waitFor("Локальный профиль")
            capture(activity, "backup", "Операции · 2")
            tap("Выбрать место и сохранить")
            waitFor("Файл сохранён")
            check(files.page == FilePage.SAVED && file.length() > 0)
            tap("Готово")
            tap("Восстановить из копии")
            tap("Выбрать файл копии")
            waitFor("Проверенная копия")
            check(files.page == FilePage.PREVIEW && files.name == "Travel (2)")
            capture(activity, "restore", "Travel · USD")
            tap("Восстановить в новый профиль")
            waitFor("Создать отдельный локальный профиль?")
            check(runBlocking(Dispatchers.IO) { ledger.profiles.first().size } == 1)
            tap("Восстановить в новый профиль")
            waitFor("Локальный профиль восстановлен. Данные не загружены.")
            check(files.page == FilePage.RESTORED)
            val copies = runBlocking(Dispatchers.IO) { ledger.profiles.first() }
            check(copies.size == 2 && copies.single { it.id != p.id }.entries.size == 2)
        } finally {
            runner.runOnMainSync { activity.finish(); scope.cancel() }
            db.close()
            context.deleteDatabase(name)
            file.delete()
        }
    }

    private fun waitFor(label: String): AccessibilityNodeInfo {
        fun find(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (node.text?.toString() == label || node.contentDescription?.toString() == label) return node
            for (i in 0 until node.childCount) find(node.getChild(i) ?: continue)?.let { return it }
            return null
        }
        repeat(50) {
            val root = runner.uiAutomation.rootInActiveWindow
            if (root != null && root.packageName == context.packageName) find(root)?.let { return it }
            Thread.sleep(120)
        }
        error("Missing synthetic file control $label")
    }

    private fun tap(label: String) {
        var node = waitFor(label)
        while (!node.isClickable) node = checkNotNull(node.parent)
        check(node.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        runner.waitForIdleSync()
        Thread.sleep(360)
    }

    private fun capture(activity: ComponentActivity, name: String, label: String) {
        waitFor(label)
        if (args.getString("capture") != "true") return
        runner.waitForIdleSync()
        Thread.sleep(440)
        waitFor(label)
        val view = activity.window.decorView
        val bitmap = Bitmap.createBitmap(540, view.height * 540 / view.width, Bitmap.Config.ARGB_8888)
        val done = CountDownLatch(1)
        var result = -1
        PixelCopy.request(activity.window, bitmap, { result = it; done.countDown() }, Handler(Looper.getMainLooper()))
        check(done.await(4, TimeUnit.SECONDS) && result == PixelCopy.SUCCESS)
        File(context.cacheDir, "files-$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }
}
