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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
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
    Panel.CURRENCY -> R.string.currency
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
fun Settings(profile: Profile, preferences: UiPreferences, open: (Panel) -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
        Text(stringResource(R.string.settings), style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.padding(vertical = 15.dp))
        Section(R.string.profile) {
            Setting(Panel.PROFILES, Icons.Rounded.Groups, profile.name.localized(), open)
            Setting(Panel.ACCOUNTS, Icons.Rounded.AccountBalanceWallet, profile.accounts.size.toString(), open)
            Setting(Panel.CATEGORIES, Icons.Rounded.Widgets, "", open)
            Setting(Panel.BUDGETS, Icons.Rounded.DonutLarge, "", open)
            Setting(Panel.CURRENCY, Icons.Rounded.CurrencyExchange, profile.unit.name, open)
        }
        Section(R.string.preferences) {
            Setting(Panel.APPEARANCE, Icons.Rounded.Contrast, stringResource(preferences.appearance.title), open)
            Setting(Panel.LANGUAGE, Icons.Rounded.Translate, stringResource(preferences.language.title), open)
        }
        Caption(R.string.sample_data, R.string.sample_explanation)
        Caption(R.string.future, R.string.planned)
        Text(stringResource(R.string.app_name) + "  ·  " + BuildConfig.VERSION_NAME, style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 24.dp))
    }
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
        Text(stringResource(panel.title), Modifier.weight(1f), fontSize = 15.sp, fontWeight = FontWeight.Medium)
        if (value.isNotEmpty()) {
            Text(value, Modifier.widthIn(max = 126.dp).padding(start = 5.dp), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(Icons.Rounded.ChevronRight, null, tint = MaterialTheme.colorScheme.outline)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Manage(panel: Panel, model: KeelViewModel, close: () -> Unit, onProfile: (Int) -> Unit) {
    val profile = model.active
    val prefs = model.preferences
    var edit by remember { mutableStateOf<Editor?>(null) }
    ModalBottomSheet(onDismissRequest = close, containerColor = MaterialTheme.colorScheme.surface,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp).padding(bottom = 22.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(panel.title), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                IconButton(onClick = close) { Icon(Icons.Rounded.Close, stringResource(R.string.close)) }
            }
            when (panel) {
                Panel.PROFILES -> {
                    model.profiles.forEach { item ->
                        Option(item.name.localized(), item.id == profile.id,
                            subtitle = item.members.map { it.name.localized() }.joinToString(", ")) { onProfile(item.id) }
                    }
                    val name = profile.name.localized()
                    Action(R.string.edit_profile, Icons.Rounded.Edit) {
                        edit = Editor(R.string.edit_profile, name = name) { text, _ -> model.rename(text) }
                    }
                    Action(R.string.new_profile, Icons.Rounded.Add) {
                        edit = Editor(R.string.new_profile) { text, _ -> model.create(text); onProfile(model.selected) }
                    }
                }
                Panel.ACCOUNTS -> {
                    Text(money(profile.balance, profile.unit), style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.secondary, modifier = Modifier.padding(bottom = 12.dp))
                    profile.accounts.forEach { account ->
                        val name = account.name.localized()
                        Row(Modifier.fillMaxWidth().clickable {
                            edit = Editor(R.string.rename_account, name = name) { text, _ ->
                                model.account(account.id, text, 0)
                            }
                        }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(name, style = MaterialTheme.typography.bodyLarge)
                                Text(money(profile.accountBalance(account.id), profile.unit),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Icon(Icons.Rounded.Edit, stringResource(R.string.rename_account),
                                tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(20.dp))
                        }
                    }
                    Action(R.string.new_account, Icons.Rounded.Add) {
                        edit = Editor(R.string.new_account, unit = profile.unit) { name, amount ->
                            model.account(null, name, amount)
                        }
                    }
                }
                Panel.CATEGORIES -> {
                    Text(stringResource(R.string.favorite_hint), style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 8.dp))
                    Category.entries.filter { it != Category.TRANSFER }.forEach { category ->
                        val star = category in prefs.favorites
                        Row(Modifier.fillMaxWidth().clickable {
                            model.prefer(prefs.copy(favorites = if (star) prefs.favorites - category else prefs.favorites + category))
                        }.heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                            CategoryBadge(category, 34.dp)
                            Spacer(Modifier.width(12.dp))
                            Text(category.label(), Modifier.weight(1f))
                            Icon(if (star) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                                if (star) stringResource(R.string.favorite) else null,
                                tint = if (star) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.outline)
                        }
                    }
                }
                Panel.CURRENCY -> {
                    MoneyUnit.entries.forEach { unit ->
                        val label = stringResource(if (unit == MoneyUnit.USD) R.string.currency_usd else R.string.currency_kzt)
                        Option("${unit.name} · $label", profile.unit == unit) { model.currency(unit); close() }
                    }
                    Text(stringResource(R.string.currency_hint), style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 12.dp))
                }
                Panel.APPEARANCE -> Appearance.entries.forEach { mode ->
                    Option(stringResource(mode.title), mode == prefs.appearance) {
                        model.prefer(prefs.copy(appearance = mode)); close()
                    }
                }
                Panel.LANGUAGE -> Language.entries.forEach { language ->
                    Option(stringResource(language.title), language == prefs.language,
                        when (language) {
                            Language.SYSTEM -> null
                            Language.ENGLISH -> if (appLocale().language == "en") null else "English"
                            Language.RUSSIAN -> if (appLocale().language == "ru") null else "Русский"
                        }) {
                        model.prefer(prefs.copy(language = language)); close()
                    }
                }
                Panel.BUDGETS -> Unit
            }
        }
    }
    edit?.let { editor -> EditDialog(editor) { edit = null } }
}

@Composable
private fun Action(label: Int, icon: ImageVector, click: () -> Unit) {
    TextButton(onClick = click, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.secondary)) {
        Icon(icon, null, Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(stringResource(label))
    }
}

@Composable
private fun Option(text: String, selected: Boolean, subtitle: String? = null, click: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).clickable(onClick = click).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(text, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        RadioButton(selected, onClick = null)
    }
}

private class Editor(val title: Int, val name: String = "", val unit: MoneyUnit? = null, val save: (String, Long) -> Unit)

@Composable
private fun EditDialog(editor: Editor, close: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(editor.name) }
    var raw by rememberSaveable { mutableStateOf("") }
    val opening = if (raw.isBlank()) 0L else parseMinorUnits(raw)
    AlertDialog(onDismissRequest = close, title = { Text(stringResource(editor.title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it.take(36) },
                    singleLine = true, label = { Text(stringResource(R.string.title_name)) })
                editor.unit?.let { unit ->
                    OutlinedTextField(value = raw, onValueChange = { raw = it.take(12) }, singleLine = true,
                        isError = opening == null, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        label = { Text(stringResource(R.string.opening)) }, suffix = { Text(unit.name) })
                }
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank() && opening != null,
                onClick = { editor.save(name.trim(), requireNotNull(opening)); close() }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = close) { Text(stringResource(R.string.cancel)) } }
    )
}
