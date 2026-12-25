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
import java.time.YearMonth
import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.foundation.selection.selectable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.semantics.Role
import io.github.keelmatrix.keelcent.KeelViewModel
import kotlinx.coroutines.launch

enum class Page(val title: Int, val icon: ImageVector) {
    HOME(R.string.home, Icons.Rounded.Home),
    HISTORY(R.string.history, Icons.AutoMirrored.Rounded.ReceiptLong),
    REPORTS(R.string.reports, Icons.Rounded.PieChart),
    SETTINGS(R.string.settings, Icons.Rounded.Settings)
}

enum class Panel { PROFILES, ACCOUNTS, CATEGORIES, BUDGETS, CURRENCY, LANGUAGE, APPEARANCE }

@Composable
fun KeelApp(model: KeelViewModel) {
    val profile = model.active
    val today = model.today
    var tab by rememberSaveable { mutableStateOf(Page.HOME) }
    var panel by rememberSaveable { mutableStateOf<Panel?>(null) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var drill by rememberSaveable { mutableStateOf<HistoryFilter?>(null) }
    var entryId by rememberSaveable { mutableStateOf<Long?>(null) }
    val state = rememberSaveableStateHolder()
    val snack = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val success = stringResource(R.string.saved)

    fun navigate(page: Page) {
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
                        onTab = ::navigate, onAdd = { adding = true }
                    )
                }
            ) { padding ->
                Box(Modifier.padding(padding).consumeWindowInsets(padding).fillMaxSize()) {
                    when {
                        adding -> Box(Modifier.navigationBarsPadding()) {
                            AddTransaction(profile, today, model.preferences.favorites, ::back) {
                                model.add(it)
                                navigate(Page.HOME)
                                state.removeState("HOME-${profile.id}")
                                scope.launch { snack.showSnackbar(success, duration = SnackbarDuration.Short) }
                            }
                        }
                        drill != null -> History(profile, today, drill!!, { entryId = it.id }, ::back)
                        panel == Panel.BUDGETS -> Budgets(profile, today, model::setBudget, {
                            drill = HistoryFilter(YearMonth.from(today), Kind.EXPENSE, it)
                        }, ::back)
                        else -> state.SaveableStateProvider("${tab.name}-${profile.id}") {
                            when (tab) {
                                Page.HOME -> Home(
                                    profile, today, model.preferences.masked,
                                    onMask = { model.prefer(model.preferences.copy(masked = !model.preferences.masked)) },
                                    onPanel = { panel = it }, onEntry = { entryId = it.id },
                                    onHistory = {
                                        state.removeState("HISTORY-${profile.id}")
                                        navigate(Page.HISTORY)
                                    },
                                    onFilter = { drill = it }
                                )
                                Page.HISTORY -> History(profile, today, HistoryFilter(), { entryId = it.id }, null)
                                Page.REPORTS -> Reports(profile, today) { month, kind, category, member ->
                                    drill = HistoryFilter(month, kind, category, member)
                                }
                                Page.SETTINGS -> Settings(profile, model.preferences) { panel = it }
                            }
                        }
                    }
                    if (!adding && drill == null) {
                        panel?.takeUnless { it == Panel.BUDGETS }?.let { current ->
                            Manage(current, model, close = { panel = null }, onProfile = {
                                model.select(it)
                                navigate(Page.HOME)
                            })
                        }
                    }
                    entryId?.let { id ->
                        profile.entries.find { it.id == id }?.let { EntryDetails(profile, it) { entryId = null } }
                    }
                }
            }
        }
    }
}

@Composable
internal fun BottomTabs(current: Page, onTab: (Page) -> Unit, onAdd: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surface) {
        Column {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
            Row(Modifier.fillMaxWidth().navigationBarsPadding().heightIn(min = 74.dp).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Page.entries.forEach { page ->
                    if (page == Page.REPORTS) {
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
                        .padding(vertical = 7.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.size(50.dp, 30.dp).background(
                            if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent, CircleShape),
                            contentAlignment = Alignment.Center) {
                            Icon(page.icon, null, Modifier.size(23.dp), tint = tint)
                        }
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
