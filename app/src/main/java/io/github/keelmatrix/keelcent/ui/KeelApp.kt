package io.github.keelmatrix.keelcent.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.keelmatrix.keelcent.R
import io.github.keelmatrix.keelcent.data.*
import java.time.LocalDate
import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.foundation.selection.selectable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.semantics.Role
import io.github.keelmatrix.keelcent.KeelViewModel
import io.github.keelmatrix.keelcent.cloud.Right
import kotlinx.coroutines.launch

internal val LocalPrivacyMask = compositionLocalOf { false }

enum class Page(val title: Int, val icon: ImageVector) {
    HOME(R.string.home, Icons.Rounded.Home),
    HISTORY(R.string.history, Icons.AutoMirrored.Rounded.ReceiptLong),
    REPORTS(R.string.reports, Icons.Rounded.PieChart),
    SETTINGS(R.string.settings, Icons.Rounded.Settings)
}

enum class Panel { PROFILES, ACCOUNTS, PAYERS, CATEGORIES, BUDGETS, RECURRING, CURRENCY, TRASH, LANGUAGE, APPEARANCE }

// Never compose an amount-bearing editor, change history or conflict diff behind the prompt.
// These screens require explicit disclosure. A fresh expense can still be entered while masked.
internal fun Panel.showsFinancialDetails() = when (this) {
    Panel.ACCOUNTS, Panel.BUDGETS, Panel.RECURRING, Panel.TRASH -> true
    Panel.PROFILES, Panel.PAYERS, Panel.CATEGORIES, Panel.CURRENCY, Panel.LANGUAGE, Panel.APPEARANCE -> false
}

@Composable
internal fun RevealAmounts(model: KeelViewModel, dismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.files_masked)) },
        text = { Text(stringResource(R.string.reveal_details)) },
        confirmButton = {
            TextButton(onClick = { model.prefer(model.preferences.copy(masked = false)) }) {
                Text(stringResource(R.string.dash_reveal))
            }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.cancel)) } }
    )
}

@Composable
fun KeelApp(model: KeelViewModel) {
    // Sync and conflict review are reachable even when the last active profile is in Trash.
    CompositionLocalProvider(
        LocalPrivacyMask provides model.preferences.masked, LocalReportingDay provides model.today
    ) { AppContent(model) }
}

@Composable
private fun AppContent(model: KeelViewModel) {
    val current = model.current
    model.files?.let { files -> key(files) { FileCenter(model, files) } }
    if (model.error) AlertDialog(
        onDismissRequest = model::dismissError,
        title = { Text(stringResource(R.string.write_error)) },
        text = { Text(stringResource(R.string.check_details)) },
        confirmButton = { TextButton(onClick = model::dismissError) { Text(stringResource(R.string.close)) } }
    )
    if (model.loading || model.failed || current == null) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Box(Modifier.safeDrawingPadding(), contentAlignment = Alignment.Center) {
                when {
                    model.loading -> CircularProgressIndicator()
                    model.failed -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(stringResource(R.string.open_error), Modifier.padding(20.dp))
                        Button(onClick = model::reload) { Text(stringResource(R.string.retry_load)) }
                    }
                    else -> Onboarding(model) { CloudPanel(model, hideEmail = true) }
                }
            }
        }
    } else key(current.viewerKey, current.id, current.rights) {
        Workspace(model, current)
    }
}

@Composable
private fun Workspace(model: KeelViewModel, profile: Profile) {
    val today = model.today
    var tab by rememberSaveable { mutableStateOf(Page.HOME) }
    var panel by rememberSaveable { mutableStateOf<Panel?>(null) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var drill by rememberSaveable { mutableStateOf<HistoryFilter?>(null) }
    var sharedQuery by rememberSaveable { mutableStateOf<ReportQuery?>(null) }
    var selection by rememberSaveable { mutableStateOf(model.totalsPreference()) }
    val chartUnit = MoneyUnit.entries.find { it.name == selection } ?: profile.unit
    val separate = selection == "native"
    fun showTotals(next: MoneyUnit?) {
        val value = next?.name ?: "native"
        selection = value
        model.rememberTotals(value)
    }
    val active = sharedQuery
    val historyQuery = remember(active, today, profile) {
        when {
            active == null -> HistoryFilter()
            active.preset == PeriodPreset.ALL -> active.filter.withoutDates()
            active.preset == PeriodPreset.CUSTOM -> active.filter
            else -> active.span(profile, today).applyTo(active.filter)
        }
    }
    var entryId by rememberSaveable { mutableStateOf<String?>(null) }
    var initialId by rememberSaveable { mutableStateOf<String?>(null) }
    var duplicate by rememberSaveable { mutableStateOf(false) }
    val state = rememberSaveableStateHolder()
    val snack = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val success = stringResource(if (initialId != null && !duplicate) R.string.changed_entry else R.string.saved)
    fun startEntry(initial: Entry? = null, copy: Boolean = false) {
        initialId = initial?.id
        duplicate = copy
        entryId = null
        adding = true
    }

    fun navigate(page: Page) {
        if (page == Page.REPORTS && sharedQuery == null) sharedQuery = ReportQuery()
        tab = page
        panel = null
        drill = null
        entryId = null
        adding = false
    }

    fun back() {
        when {
            entryId != null -> entryId = null
            adding -> adding = false
            drill != null -> drill = null
            panel != null -> panel = null
            else -> tab = Page.HOME
        }
    }

    BackHandler(adding || panel != null || drill != null || tab != Page.HOME || entryId != null) { back() }
    val masked = LocalPrivacyMask.current
    val visiblePanel = panel?.takeUnless { masked && it.showsFinancialDetails() }
    if (panel != visiblePanel) RevealAmounts(model) { panel = null }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(
            WindowInsetsSides.Top + WindowInsetsSides.Horizontal)), contentAlignment = Alignment.TopCenter) {
            Scaffold(
                modifier = Modifier.widthIn(max = 720.dp).fillMaxSize(),
                contentWindowInsets = WindowInsets(0),
                snackbarHost = { SnackbarHost(snack) },
                bottomBar = {
                    if (!adding) BottomTabs(
                        current = if (drill != null) Page.HISTORY else tab,
                        onTab = ::navigate, onAdd = if (Right.CREATE in profile.rights) ({ startEntry() }) else null
                    )
                }
            ) { padding ->
                Box(Modifier.padding(padding).consumeWindowInsets(padding).fillMaxSize()) {
                    when {
                        adding -> Box(Modifier.navigationBarsPadding()) {
                            val initial = profile.entries.find { it.id == initialId }
                            if (initialId != null && initial == null) {
                                LaunchedEffect(initialId) { adding = false }
                            } else key(profile.id, initialId, duplicate) {
                                AddTransaction(profile, today, profile.favorites, ::back, initial, duplicate, model = model) { entry ->
                                    model.save(entry) {
                                        if (initial == null) {
                                            state.removeState("HOME-${profile.id}")
                                            navigate(Page.HOME)
                                        } else adding = false
                                        scope.launch { snack.showSnackbar(success, duration = SnackbarDuration.Short) }
                                    }
                                }
                            }
                        }
                        drill != null -> {
                            val scopeFilter = checkNotNull(drill)
                            val report = panel == null && (tab == Page.REPORTS || tab == Page.HOME)
                            val span = remember(profile, scopeFilter, today) {
                                ReportQuery(scopeFilter, PeriodPreset.CUSTOM).span(profile, today)
                            }
                            val display = profile.displayRates(chartUnit, listOf(span),
                                report && !separate && !masked && scopeFilter.originalUnit == null)
                            History(display, today, scopeFilter, { entryId = it.id }, ::back,
                                displayUnit = if (report) chartUnit else null,
                                onExport = { model.openFiles(it) }) { drill = it }
                        }
                        visiblePanel == Panel.TRASH -> Trash(model, profile, { model.trash(it, false) }, ::back)
                        visiblePanel == Panel.RECURRING -> Recurring(model, profile, ::back)
                        visiblePanel == Panel.BUDGETS -> Budgets(profile, today, model::setBudget, {
                            drill = it
                        }, ::back, onPlan = { model.change(Change.Plan(it), profile) })
                        else -> state.SaveableStateProvider("${tab.name}-${profile.id}") {
                            when (tab) {
                                Page.HOME -> Home(
                                    profile, today, model.preferences.masked,
                                    unit = chartUnit, separate = separate, choose = ::showTotals,
                                    onMask = { model.prefer(model.preferences.copy(masked = !model.preferences.masked)) },
                                    onPanel = { panel = it }, onEntry = { entryId = it.id },
                                    onHistory = {
                                        sharedQuery = null
                                        state.removeState("HISTORY-${profile.id}")
                                        navigate(Page.HISTORY)
                                    },
                                    onFilter = { drill = it },
                                    onRecurring = { panel = Panel.RECURRING },
                                    cloudAction = { CloudPanel(model, compact = true) }
                                )
                                Page.HISTORY -> History(profile, today, historyQuery, { entryId = it.id }, null,
                                    onExport = { model.openFiles(it) }) {
                                    val base = (sharedQuery ?: ReportQuery(preset = PeriodPreset.ALL))
                                    sharedQuery = base.copy(filter = historyQuery).edited(it)
                                }
                                Page.REPORTS -> Reports(profile, today, sharedQuery, { sharedQuery = it },
                                    model.preferences.masked,
                                    unmask = { model.prefer(model.preferences.copy(masked = false)) },
                                    unit = chartUnit, setUnit = ::showTotals, separate = separate, choose = ::showTotals,
                                    onExport = { model.openFiles(it) },
                                    onBudgets = { panel = Panel.BUDGETS }) { drill = it }
                                Page.SETTINGS -> Settings(profile, model.preferences,
                                    cloud = { CloudPanel(model) }, rates = { ExchangeRates(model) },
                                    onFiles = { model.openFiles() }) { panel = it }
                            }
                        }
                    }
                    if (!adding && drill == null) {
                        visiblePanel?.takeUnless { it == Panel.BUDGETS || it == Panel.TRASH || it == Panel.RECURRING }?.let { current ->
                            Manage(current, model, close = { panel = null }, onProfile = {
                                model.select(it)
                                navigate(Page.HOME)
                            })
                        }
                    }
                    entryId?.let { id ->
                        val entry = profile.entries.find { it.id == id }
                        if (entry == null) {
                            LaunchedEffect(id) { entryId = null }
                        } else if (masked) {
                            RevealAmounts(model) { entryId = null }
                        } else {
                            EntryDetails(model, profile, entry, { startEntry(entry) }, { startEntry(entry, true) }, {
                                model.trash(entry, true)
                                entryId = null
                            }) { entryId = null }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun BottomTabs(current: Page, onTab: (Page) -> Unit, onAdd: (() -> Unit)?) {
    Surface(color = MaterialTheme.colorScheme.surface) {
        Column {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
            val iconsOnly = androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.25f
            Row(Modifier.fillMaxWidth().navigationBarsPadding().heightIn(min = if (iconsOnly) 64.dp else 74.dp).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Page.entries.forEach { page ->
                    if (page == Page.REPORTS && onAdd != null) {
                        Box(Modifier.width(64.dp), contentAlignment = Alignment.Center) {
                            FloatingActionButton(
                                onClick = onAdd, shape = CircleShape, containerColor = Indigo,
                                contentColor = Color.White,
                                elevation = FloatingActionButtonDefaults.elevation(defaultElevation = 3.dp)
                            ) {
                                Icon(Icons.Rounded.Add, stringResource(R.string.new_transaction), Modifier.size(31.dp))
                            }
                        }
                    }
                    val selected = current == page
                    val tint = if (selected) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant
                    Column(Modifier.weight(1f).clip(RoundedCornerShape(16.dp))
                        .selectable(selected, onClick = { onTab(page) }, role = Role.Tab)
                        .padding(horizontal = 2.dp, vertical = if (iconsOnly) 10.dp else 7.dp),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.size(50.dp, 30.dp).background(
                            if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent, CircleShape),
                            contentAlignment = Alignment.Center) {
                            Icon(page.icon, if (iconsOnly) stringResource(page.title) else null,
                                Modifier.size(23.dp), tint = tint)
                        }
                        if (!iconsOnly) {
                            Spacer(Modifier.height(3.dp))
                            Fitted(stringResource(page.title), MaterialTheme.typography.labelMedium.copy(
                                fontSize = 12.sp, color = tint, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                            ), min = 9)
                        }
                    }
                }
            }
        }
    }
}
