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
import io.github.keelmatrix.keelcent.cloud.Right
import io.github.keelmatrix.keelcent.data.*
import androidx.compose.ui.window.Dialog
import java.io.Serializable

/** Match the original editable fields, even after rotation. Unrelated remote edits remain safe. */
@Composable
internal fun staleEditor(target: Serializable?, dismiss: () -> Unit): Boolean {
    val original by rememberSaveable { mutableStateOf(target) }
    if (target != null && target == original) return false
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.mg_stale_title)) },
        text = { Text(stringResource(R.string.mg_stale_body)) },
        confirmButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.close)) } }
    )
    return true
}

@Composable
internal fun ManageProfiles(model: KeelViewModel, onProfile: (String) -> Unit, close: () -> Unit) {
    val profile = model.active
    var creating by rememberSaveable { mutableStateOf(false) }
    val canRename = Right.SETTINGS in profile.rights
    val owner = profile.ownerUid == null
    var renaming by rememberSaveable(canRename) { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    model.profiles.filterNot { it.deleted }.forEach { item ->
        ManagementOption(item.name.localized(), item.id == profile.id,
            subtitle = item.unit.name + " · " + item.activeMembers.map { it.name.localized() }.joinToString(", ")
        ) { onProfile(item.id) }
    }
    HorizontalDivider()
    ManagementAction(R.string.new_profile, Icons.Rounded.Add) { creating = true }
    if (canRename) ManagementAction(R.string.edit_profile, Icons.Rounded.Edit) { renaming = true }
    if (owner) ManagementAction(R.string.mg_delete_profile, Icons.Rounded.DeleteOutline, !model.busy, true) { deleting = true }
    DeletedProfiles(model)

    if (creating) {
        Dialog(onDismissRequest = { creating = false }) {
            Surface(shape = RoundedCornerShape(24.dp)) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.mg_new_profile_dialog), Modifier.weight(1f),
                            style = MaterialTheme.typography.titleLarge)
                        IconButton(onClick = { creating = false }) {
                            Icon(Icons.Rounded.Close, stringResource(R.string.close))
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    ProfileForm(model) { close() }
                }
            }
        }
    }
    if (canRename && renaming && !staleEditor(profile.name) { renaming = false }) {
        RecordEditor(
            title = R.string.edit_profile, label = R.string.mg_profile_name,
            initialName = profile.name.localized(), busy = model.busy,
            duplicate = { name -> model.profiles.any { it.id != profile.id && it.name.matchesInput(name) } },
            close = { renaming = false }, save = { name, _ -> model.rename(name) }
        )
    }
    if (owner && deleting && !staleEditor(profile.revision) { deleting = false }) {
        ManagementConfirm(
            stringResource(R.string.mg_delete_title, profile.name.localized()),
            stringResource(R.string.mg_delete_hint), R.string.mg_delete_profile, { deleting = false }
        ) {
            close()
            model.deleteProfile(profile, true)
        }
    }
}

@Composable
internal fun DeletedProfiles(model: KeelViewModel) {
    val deleted = model.profiles.filter { it.deleted && it.ownerUid == null }
    if (deleted.isEmpty()) return
    ManagementSection(R.string.mg_deleted_profiles)
    deleted.forEach { item ->
        ArchivedRecord(item.name.localized(), model.busy, item.unit.name) {
            model.deleteProfile(item, false)
        }
    }
}

@Composable
internal fun accountSummary(profile: Profile, account: Account): String {
    if (LocalPrivacyMask.current) return "••••"
    val value = (if (profile.estimated(account.id)) "≈ " else "") + money(profile.accountBalance(account.id), account.unit)
    return if (profile.pending(account.id) == 0) value
        else stringResource(R.string.fx_partial, value)
}

@Composable
internal fun ManageAccounts(model: KeelViewModel) {
    val profile = model.active
    val canEdit = Right.ACCOUNTS in profile.rights
    var editing by rememberSaveable(canEdit) { mutableStateOf<String?>(null) }
    for ((unit, amount) in profile.balances) {
        Text((if (profile.estimated(unit)) "≈ " else "") + money(amount, unit), style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.secondary)
        if (profile.pending(unit) > 0) ManagementHint(stringResource(R.string.fx_incomplete_balance))
    }
    if (canEdit) ManagementAction(R.string.new_account, Icons.Rounded.Add, !model.busy) { editing = "" }
    profile.activeAccounts.forEach { account ->
        EditableRecord(account.name.localized(), accountSummary(profile, account), canEdit) { editing = account.id }
    }
    val archived = profile.accounts.filter { it.archived }
    if (archived.isNotEmpty()) ManagementSection(R.string.mg_archived)
    archived.forEach { account ->
        ArchivedRecord(account.name.localized(), model.busy, accountSummary(profile, account), canEdit) {
            model.archiveAccount(account.id, false)
        }
    }
    if (canEdit) editing?.let { id ->
        val item = profile.activeAccounts.find { it.id == id }
        val target = item?.let { Triple(it.name, it.opening, it.unit) }
        if (id.isNotEmpty() && staleEditor(target) { editing = null }) return@let
        var accountUnit by rememberSaveable(id) { mutableStateOf(item?.unit ?: profile.unit) }
        RecordEditor(
            title = if (item == null) R.string.new_account else R.string.mg_edit_account,
            label = R.string.mg_account_name, initialName = item?.name?.localized().orEmpty(),
            duplicate = { name -> profile.accounts.any { it.id != id && it.name.matchesInput(name) } },
            unit = accountUnit, initialOpening = item?.opening, busy = model.busy,
            chooseUnit = { accountUnit = it },
            close = { editing = null },
            save = { name, opening -> model.account(item?.id, name, opening, accountUnit) }
        ) {
            if (item != null) {
                if (profile.canArchive(item)) {
                    ArchiveAction(item.name.localized(), stringResource(R.string.mg_archive_account), !model.busy) {
                        editing = null
                        model.archiveAccount(item.id, true)
                    }
                } else {
                    ManagementHint(stringResource(R.string.mg_last_account))
                }
            }
        }
    }
}

@Composable
internal fun ManagePayers(model: KeelViewModel) {
    val profile = model.active
    val canEdit = Right.SETTINGS in profile.rights
    var editing by rememberSaveable(canEdit) { mutableStateOf<String?>(null) }
    ManagementHint(stringResource(R.string.mg_people_hint))
    if (canEdit) ManagementAction(R.string.mg_add_payer, Icons.Rounded.PersonAdd, !model.busy) { editing = "" }
    profile.activeMembers.forEach { member ->
        EditableRecord(member.name.localized(), if (member.owner) stringResource(R.string.mg_owner) else null, canEdit,
            leading = { MemberAvatar(member) }
        ) { editing = member.id }
    }
    val archived = profile.members.filter { it.archived }
    if (archived.isNotEmpty()) ManagementSection(R.string.mg_archived)
    archived.forEach { member ->
        ArchivedRecord(member.name.localized(), model.busy, canRestore = canEdit) { model.archiveMember(member.id, false) }
    }
    if (canEdit) editing?.let { id ->
        val item = profile.activeMembers.find { it.id == id }
        if (id.isNotEmpty() && staleEditor(item?.name) { editing = null }) return@let
        RecordEditor(
            title = if (item == null) R.string.mg_add_payer else R.string.mg_edit_payer,
            label = R.string.mg_payer_name, initialName = item?.name?.localized().orEmpty(),
            duplicate = { name -> profile.members.any { it.id != id && it.name.matchesInput(name) } },
            busy = model.busy, close = { editing = null },
            save = { name, _ -> model.member(item?.id, name) }
        ) {
            if (item != null && !item.owner) {
                ArchiveAction(item.name.localized(), stringResource(R.string.mg_archive_payer), !model.busy) {
                    editing = null
                    model.archiveMember(item.id, true)
                }
            }
        }
    }
}

@Composable
private fun EditableRecord(
    name: String, subtitle: String?, canEdit: Boolean, leading: (@Composable () -> Unit)? = null, edit: () -> Unit
) {
    val action = if (canEdit) Modifier.clickable(onClick = edit) else Modifier
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).then(action).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (leading != null) {
            leading()
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) ManagementHint(subtitle)
        }
        if (canEdit) Icon(Icons.Rounded.Edit, null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(20.dp))
    }
}

@Composable
internal fun ArchivedRecord(
    name: String, busy: Boolean, subtitle: String? = null, canRestore: Boolean = true, restore: () -> Unit
) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(name)
            if (subtitle != null) ManagementHint(subtitle)
        }
        if (canRestore) TextButton(onClick = restore, enabled = !busy,
            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.secondary)) {
            Text(stringResource(R.string.mg_restore))
        }
    }
}

@Composable
internal fun ArchiveAction(name: String, explanation: String, enabled: Boolean, archive: () -> Unit) {
    var confirming by rememberSaveable { mutableStateOf(false) }
    ManagementAction(R.string.mg_archive, Icons.Rounded.Archive, enabled) { confirming = true }
    if (confirming) {
        ManagementConfirm(
            stringResource(R.string.mg_archive_title, name), explanation, R.string.mg_archive,
            close = { confirming = false }
        ) {
            confirming = false
            archive()
        }
    }
}

@Composable
internal fun RecordEditor(
    title: Int,
    label: Int,
    initialName: String,
    duplicate: (String) -> Boolean,
    unit: MoneyUnit? = null,
    initialOpening: Long? = null,
    chooseUnit: (MoneyUnit) -> Unit = {},
    busy: Boolean,
    close: () -> Unit,
    save: (String, Long) -> Unit,
    archive: @Composable () -> Unit = {}
) {
    val comma = appLocale().language == "ru"
    var name by rememberSaveable { mutableStateOf(initialName) }
    var raw by rememberSaveable(unit) {
        val amount = initialOpening?.let { unit?.decimal(it) }.orEmpty()
        mutableStateOf(if (comma) amount.replace('.', ',') else amount)
    }
    var correcting by rememberSaveable { mutableStateOf(false) }
    val opening = if (unit == null || raw.isBlank()) 0L else unit.parse(raw, signed = true)
    val used = duplicate(name)
    fun submit() {
        if (!busy && opening != null) {
            save(name.trim(), opening)
            close()
        }
    }

    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ManagementName(name, label, used) { name = it }
                if (unit != null) {
                    CurrencyPicker(R.string.fx_account_unit, unit, initialOpening == null, chooseUnit)
                    if (initialOpening != null) ManagementHint(stringResource(R.string.fx_account_fixed))
                    OpeningField(unit, raw, opening == null) { raw = it }
                }
                archive()
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank() && !used && opening != null && !busy, onClick = {
                if (initialOpening != null && opening != initialOpening) correcting = true else submit()
            }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = close) { Text(stringResource(R.string.cancel)) } }
    )
    if (correcting && initialOpening != null && unit != null && opening != null) {
        ManagementConfirm(
            stringResource(R.string.mg_confirm_opening),
            stringResource(R.string.mg_opening_change, money(initialOpening, unit), money(opening, unit)),
            R.string.mg_correct, close = { correcting = false }, accept = ::submit
        )
    }
}
