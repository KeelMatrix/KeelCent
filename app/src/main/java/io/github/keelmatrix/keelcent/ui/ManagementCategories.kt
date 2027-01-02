package io.github.keelmatrix.keelcent.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.keelmatrix.keelcent.KeelViewModel
import io.github.keelmatrix.keelcent.R
import io.github.keelmatrix.keelcent.data.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics

private val iconNames = mapOf(
    Symbol.GROCERIES to R.string.groceries, Symbol.DINING to R.string.dining,
    Symbol.TRANSPORT to R.string.transport, Symbol.HOME to R.string.housing,
    Symbol.SHOPPING to R.string.shopping, Symbol.HEALTH to R.string.health,
    Symbol.FUN to R.string.entertainment, Symbol.TRAVEL to R.string.travel,
    Symbol.SALARY to R.string.salary, Symbol.OTHER_INCOME to R.string.other_income
)

private val colourNames = mapOf(
    Symbol.GROCERIES to R.string.mg_green, Symbol.DINING to R.string.mg_orange,
    Symbol.TRANSPORT to R.string.mg_blue, Symbol.HOME to R.string.mg_indigo,
    Symbol.SHOPPING to R.string.mg_rose, Symbol.HEALTH to R.string.mg_red,
    Symbol.FUN to R.string.mg_violet, Symbol.TRAVEL to R.string.mg_teal,
    Symbol.SALARY to R.string.mg_emerald
)

@Composable
internal fun ManageCategories(model: KeelViewModel) {
    val profile = model.active
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    ManagementHint(stringResource(R.string.mg_manage_categories))
    ManagementAction(R.string.mg_new_category, Icons.Rounded.Add, !model.busy) { editing = "" }
    val tree = remember(profile.categories) { profile.activeCategories.groupBy { it.parentId } }
    for (kind in listOf(Kind.EXPENSE, Kind.INCOME)) {
        ManagementSection(if (kind == Kind.EXPENSE) R.string.expenses else R.string.income)
        tree[null].orEmpty().filter { it.kind == kind }.forEach { parent ->
            CategoryRow(model, parent) { editing = parent.id }
            tree[parent.id].orEmpty().forEach { child ->
                CategoryRow(model, child) { editing = child.id }
            }
        }
    }

    val archived = profile.categories.filter { it.archived }
    if (archived.isNotEmpty()) ManagementSection(R.string.mg_archived)
    archived.forEach { item ->
        val parent = profile.root(item)
        val subtitle = if (item.parentId == null) item.kind.label() else parent.label()
        ArchivedRecord(item.label(), model.busy || item.parentId != null && parent.archived,
            if (item.parentId != null && parent.archived) stringResource(R.string.mg_parent_archived) else subtitle
        ) { model.category(item.copy(archived = false)) }
    }

    editing?.let { id ->
        val item = profile.activeCategories.find { it.id == id }
        if (id.isNotEmpty() && staleEditor(item) { editing = null }) return@let
        CategoryEditor(model, item) { editing = null }
    }
}

@Composable
private fun CategoryRow(model: KeelViewModel, category: Category, edit: () -> Unit) {
    val starred = category in model.active.favorites
    val label = category.label()
    Row(Modifier.fillMaxWidth().padding(start = if (category.parentId == null) 0.dp else 28.dp)
        .heightIn(min = 56.dp).clickable(onClick = edit), verticalAlignment = Alignment.CenterVertically) {
        CategoryBadge(category, if (category.parentId == null) 34.dp else 28.dp)
        Spacer(Modifier.width(12.dp))
        Text(label, Modifier.weight(1f))
        IconButton(onClick = { model.favorite(category) }, enabled = !model.busy) {
            Icon(if (starred) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                stringResource(if (starred) R.string.mg_favorite_remove else R.string.mg_favorite_add, label),
                tint = if (starred) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.outline)
        }
    }
}

@Composable
internal fun CategoryEditor(
    model: KeelViewModel, original: Category?, fixedKind: Kind? = null,
    onCreated: ((Category) -> Unit)? = null, close: () -> Unit
) {
    val profile = model.active
    val initial = original?.label().orEmpty()
    var name by rememberSaveable { mutableStateOf(initial) }
    var kind by rememberSaveable { mutableStateOf(original?.kind ?: fixedKind ?: Kind.EXPENSE) }
    var parent by rememberSaveable { mutableStateOf(original?.parentId.orEmpty()) }
    var icon by rememberSaveable { mutableStateOf(original?.icon ?: Symbol.SHOPPING) }
    var tint by rememberSaveable { mutableStateOf(original?.tint ?: Symbol.HOME) }
    val parentId = parent.ifEmpty { null }
    val duplicate = profile.categories.any {
        it.id != original?.id && it.kind == kind && it.parentId == parentId && it.name.matchesInput(name)
    }
    val parents = profile.activeCategories.filter { it.kind == kind && it.parentId == null }
    val labels = mutableMapOf("" to stringResource(R.string.mg_top_level))
    parents.forEach { labels[it.id] = it.label() }
    // A remote archive can remove the chosen parent while a new child is being drafted.
    if (parent !in labels) {
        staleEditor(null, close)
        return
    }
    val draft = Category(
        id = original?.id.orEmpty(), kind = kind,
        name = if (original != null && name.trim() == initial) original.name else LocalName(name.trim()),
        icon = icon, tint = tint, parentId = parentId
    )
    AlertDialog(
        onDismissRequest = close,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CategoryBadge(draft)
                Spacer(Modifier.width(10.dp))
                Text(stringResource(if (original == null) R.string.mg_new_category else R.string.mg_edit_category),
                    style = MaterialTheme.typography.titleLarge)
            }
        },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                ManagementName(name, R.string.title_name, duplicate) { name = it }
                if (original == null) {
                    if (fixedKind == null) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (option in listOf(Kind.EXPENSE, Kind.INCOME)) {
                            FilterChip(
                                selected = kind == option,
                                onClick = {
                                    if (kind != option) {
                                        kind = option
                                        parent = ""
                                    }
                                },
                                label = { Text(option.label()) }
                            )
                        }
                    }
                    ManagementPicker(R.string.mg_parent, labels, parent) { parent = it }
                } else {
                    val scope = if (parentId == null) stringResource(R.string.mg_top_level) else labels.getValue(parent)
                    Text(kind.label() + " · " + scope, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp))
                    ManagementHint(stringResource(R.string.mg_classification))
                }
                ManagementSection(R.string.mg_icon)
                Palette(iconNames, icon, draft, true) { icon = it }
                ManagementSection(R.string.mg_colour)
                Palette(colourNames, if (tint == Symbol.OTHER_INCOME) Symbol.SALARY else tint, draft, false) { tint = it }
                if (original != null) {
                    Spacer(Modifier.height(12.dp))
                    when {
                        parentId == null && parents.size <= 1 ->
                            ManagementHint(stringResource(R.string.mg_last_category))
                        profile.blocksBudgetArchive(original, model.today) ->
                            ManagementHint(stringResource(R.string.mg_budget_protect))
                        else -> {
                            val warning = stringResource(R.string.mg_archive_category) +
                                if (profile.activeCategories.any { it.parentId == original.id })
                                    " " + stringResource(R.string.mg_archive_children) else ""
                            ArchiveAction(initial, warning, !model.busy) {
                                model.category(original.copy(archived = true))
                                close()
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank() && !duplicate && !model.busy, onClick = {
                model.change(Change.Group(draft), profile) {
                    if (onCreated != null) model.active.activeCategories.singleOrNull {
                        it.kind == kind && it.parentId == parentId && it.name == draft.name
                    }?.let(onCreated)
                    close()
                }
            }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = close) { Text(stringResource(R.string.cancel)) } }
    )
}

@Composable
private fun Palette(
    options: Map<Symbol, Int>, selected: Symbol, draft: Category,
    icons: Boolean, choose: (Symbol) -> Unit
) {
    FlowRow(Modifier.fillMaxWidth()) {
        options.forEach { (choice, label) ->
            val description = stringResource(label)
            val checked = choice == selected
            val border = if (checked) Modifier.border(2.dp, MaterialTheme.colorScheme.secondary, CircleShape)
                else Modifier
            Box(
                Modifier.size(48.dp).clip(CircleShape)
                    .selectable(checked, role = Role.RadioButton, onClick = { choose(choice) })
                    .semantics { contentDescription = description },
                contentAlignment = Alignment.Center
            ) {
                Box(Modifier.size(42.dp).then(border), contentAlignment = Alignment.Center) {
                    if (icons) {
                        Icon(choice.icon(), null, tint = draft.color())
                    } else {
                        Box(Modifier.size(30.dp).background(choice.color(), CircleShape))
                    }
                }
            }
        }
    }
}
