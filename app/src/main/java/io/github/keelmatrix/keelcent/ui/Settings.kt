package io.github.keelmatrix.keelcent.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.keelmatrix.keelcent.R
import io.github.keelmatrix.keelcent.cloud.Right
import io.github.keelmatrix.keelcent.data.*
import io.github.keelmatrix.keelcent.Appearance
import io.github.keelmatrix.keelcent.KeelViewModel
import io.github.keelmatrix.keelcent.Language
import io.github.keelmatrix.keelcent.UiPreferences
import io.github.keelmatrix.keelcent.BuildConfig

private val Panel.title get() = when (this) {
    Panel.PROFILES -> R.string.profiles
    Panel.ACCOUNTS -> R.string.accounts
    Panel.CATEGORIES -> R.string.categories
    Panel.BUDGETS -> R.string.budgets
    Panel.RECURRING -> R.string.rec_title
    Panel.CURRENCY -> R.string.mg_currency
    Panel.PAYERS -> R.string.mg_local_people
    Panel.TRASH -> R.string.mg_trash
    Panel.LANGUAGE -> R.string.language
    Panel.APPEARANCE -> R.string.appearance
}

private val Appearance.title get() = when (this) {
    Appearance.SYSTEM -> R.string.system_mode
    Appearance.LIGHT -> R.string.light_mode
    Appearance.DARK -> R.string.dark_mode
}

private val Language.title get() = when (this) {
    Language.SYSTEM -> R.string.system_mode
    Language.ENGLISH -> R.string.lang_en
    Language.RUSSIAN -> R.string.lang_ru
}

@Composable
fun Settings(
    profile: Profile,
    preferences: UiPreferences,
    cloud: @Composable () -> Unit = {},
    rates: @Composable () -> Unit = {},
    onFiles: (() -> Unit)? = null,
    open: (Panel) -> Unit
) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
        Text(stringResource(R.string.settings), style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.padding(vertical = 15.dp))
        cloud()
        Section(R.string.profile) {
            Setting(Panel.PROFILES, Icons.Rounded.Groups, profile.name.localized(), open)
            Setting(Panel.ACCOUNTS, Icons.Rounded.AccountBalanceWallet, profile.activeAccounts.size.toString(), open)
            Setting(Panel.PAYERS, Icons.Rounded.Group, profile.activeMembers.size.toString(), open)
            if (Right.CATEGORIES in profile.rights) Setting(Panel.CATEGORIES, Icons.Rounded.Widgets, "", open)
            Setting(Panel.BUDGETS, Icons.Rounded.DonutLarge, "", open)
            Setting(Panel.RECURRING, Icons.Rounded.Repeat, "", open)
            Setting(Panel.CURRENCY, Icons.Rounded.CurrencyExchange, profile.unit.name, open)
            Setting(Panel.TRASH, Icons.Rounded.DeleteOutline, profile.trash.size.toString(), open)
        }
        if (onFiles != null) {
            Spacer(Modifier.height(14.dp))
            Surface(onClick = onFiles, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(horizontal = 14.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.FolderOpen, null, tint = MaterialTheme.colorScheme.secondary)
                    Spacer(Modifier.width(12.dp))
                    Text(stringResource(R.string.files_section), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                    Icon(Icons.Rounded.ChevronRight, null, tint = MaterialTheme.colorScheme.outline)
                }
            }
        }
        Section(R.string.preferences) {
            rates()
            Setting(Panel.APPEARANCE, Icons.Rounded.Contrast, stringResource(preferences.appearance.title), open)
            Setting(Panel.LANGUAGE, Icons.Rounded.Translate, stringResource(preferences.language.title), open)
        }
        Caption(R.string.mg_offline, R.string.mg_offline_hint)
        var notices by rememberSaveable { mutableStateOf(false) }
        TextButton(onClick = { notices = true }) { Text(stringResource(R.string.third_party)) }
        if (notices) DependencyNotices { notices = false }

        Text(stringResource(R.string.app_name) + "  ·  " + BuildConfig.VERSION_NAME, style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 24.dp))
    }
}

@Composable
private fun DependencyNotices(close: () -> Unit) {
    val assets = androidx.compose.ui.platform.LocalContext.current.assets
    val pages by produceState<List<String>?>(null, assets) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            try {
                assets.open("THIRD_PARTY_NOTICES.txt").bufferedReader().useLines { lines ->
                    lines.chunked(24).map { it.joinToString("\n") }.toList()
                }
            } catch (_: java.io.IOException) {
                emptyList()
            }
        }
    }
    AlertDialog(onDismissRequest = close, title = { Text(stringResource(R.string.third_party)) },
        text = {
            val text = pages
            if (text == null) LinearProgressIndicator()
            else if (text.isEmpty()) Text(stringResource(R.string.notices_failed))
            else androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 480.dp)) {
                items(text.size) { Text(text[it], style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text(stringResource(R.string.files_done)) } })
}

@Composable
private fun Caption(title: Int, text: Int) {
    Spacer(Modifier.height(20.dp))
    Text(stringResource(title), style = MaterialTheme.typography.labelLarge)
    Spacer(Modifier.height(4.dp))
    Text(stringResource(text), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Section(title: Int, content: @Composable ColumnScope.() -> Unit) {
    Text(stringResource(title), color = MaterialTheme.colorScheme.secondary,
        style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 12.dp, bottom = 8.dp))
    Surface(shape = RoundedCornerShape(18.dp)) {
        Column(content = content)
    }
}

@Composable
private fun Setting(panel: Panel, icon: ImageVector, value: String, onClick: (Panel) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onClick(panel) }.padding(horizontal = 14.dp, vertical = 15.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(stringResource(panel.title), fontSize = 15.sp, fontWeight = FontWeight.Medium)
            if (value.isNotEmpty()) Text(value, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Icon(Icons.Rounded.ChevronRight, null, tint = MaterialTheme.colorScheme.outline)
    }
}


@Composable
fun Manage(panel: Panel, model: KeelViewModel, close: () -> Unit, onProfile: (String) -> Unit) {
    ManagementSheet(panel, close) {
        when (panel) {
            Panel.PROFILES -> ManageProfiles(model, onProfile, close)
            Panel.ACCOUNTS -> ManageAccounts(model)
            Panel.CATEGORIES -> if (Right.CATEGORIES in model.active.rights) ManageCategories(model)
                else ManagementHint(stringResource(R.string.co_unavailable))
            Panel.PAYERS -> ManagePayers(model)
            Panel.CURRENCY -> ManageCurrency(model)
            Panel.APPEARANCE, Panel.LANGUAGE -> ManagePreferences(panel, model, close)
            Panel.BUDGETS, Panel.TRASH, Panel.RECURRING -> Unit
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ManagementSheet(panel: Panel, close: () -> Unit, content: @Composable () -> Unit) {
    ModalBottomSheet(onDismissRequest = close, containerColor = MaterialTheme.colorScheme.surface,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 22.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(panel.title), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                IconButton(onClick = close) { Icon(Icons.Rounded.Close, stringResource(R.string.close)) }
            }
            Column(Modifier.verticalScroll(rememberScrollState())) { content() }
        }
    }
}

@Composable
internal fun ManagePreferences(panel: Panel, model: KeelViewModel, close: () -> Unit) {
    val prefs = model.preferences
    if (panel == Panel.APPEARANCE) {
        Appearance.entries.forEach { mode ->
            ManagementOption(stringResource(mode.title), mode == prefs.appearance) {
                model.prefer(prefs.copy(appearance = mode))
                close()
            }
        }
    } else if (panel == Panel.LANGUAGE) {
        Language.entries.forEach { language ->
            ManagementOption(stringResource(language.title), language == prefs.language,
                when (language) {
                    Language.SYSTEM -> null
                    Language.ENGLISH -> if (appLocale().language == "en") null else "English"
                    Language.RUSSIAN -> if (appLocale().language == "ru") null else "Русский"
                }) {
                close()
                model.prefer(prefs.copy(language = language))
            }
        }
    }
}

@Composable
internal fun ManagementAction(label: Int, icon: ImageVector, enabled: Boolean = true, destructive: Boolean = false, click: () -> Unit) {
    val tint = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary
    TextButton(onClick = click, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp),
        colors = ButtonDefaults.textButtonColors(contentColor = tint)) {
        Icon(icon, null, Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(stringResource(label))
    }
}

@Composable
internal fun ManagementOption(text: String, selected: Boolean, subtitle: String? = null, click: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp)
        .selectable(selected, role = Role.RadioButton, onClick = click).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(text, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
            if (subtitle != null) ManagementHint(subtitle)
        }
        RadioButton(selected, onClick = null)
    }
}

@Composable
internal fun ManagementHint(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun ManagementSection(title: Int) {
    Text(stringResource(title), style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.secondary, modifier = Modifier.padding(top = 16.dp, bottom = 8.dp))
}

@Composable
internal fun ManagementConfirm(title: String, explanation: String, confirm: Int, close: () -> Unit, accept: () -> Unit) {
    AlertDialog(
        onDismissRequest = close,
        title = { Text(title) },
        text = { Text(explanation, Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = {
            TextButton(onClick = accept) { Text(stringResource(confirm), color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = close) { Text(stringResource(R.string.cancel)) } }
    )
}
