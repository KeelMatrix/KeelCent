package io.github.keelmatrix.keelcent.ui

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.keelmatrix.keelcent.KeelViewModel
import io.github.keelmatrix.keelcent.R
import io.github.keelmatrix.keelcent.cloud.CloudStatus
import io.github.keelmatrix.keelcent.cloud.Conflict
import io.github.keelmatrix.keelcent.cloud.Right
import io.github.keelmatrix.keelcent.data.*
import java.text.DateFormat
import java.util.Date

// A paused or failed sync can retain conflict snapshots after Room has withdrawn a grant.
internal fun Conflict.visibleIn(profiles: List<Profile>): Boolean = profiles.any {
    it.id == profileId && (it.ownerUid != null) == shared && Right.VIEW in it.rights
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CloudPanel(model: KeelViewModel, compact: Boolean = false, hideEmail: Boolean = false) {
    val status = model.cloud
    val email = status.email
    val activity = LocalActivity.current
    if (compact && (email == null || !status.enabled)) return
    if (!compact) ManagementSection(R.string.cl_title)
    if (!status.enabled) {
        ManagementHint(stringResource(R.string.cl_unavailable))
        PrivacyPolicyLink()
        return
    }
    if (!compact && status.loginFailed) {
        Text(stringResource(if (status.noAccount) R.string.cl_account_needed else R.string.cl_login_error), color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(bottom = 8.dp))
    }
    if (email == null) {
        OutlinedButton(
            onClick = { activity?.let(model::signIn) },
            enabled = !status.signingIn && activity != null,
            shape = RoundedCornerShape(24.dp),
            border = BorderStroke(1.dp, Color(0xFF747775)),
            colors = ButtonDefaults.outlinedButtonColors(containerColor = Color.White, contentColor = Color(0xFF1F1F1F)),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Image(painterResource(com.google.android.gms.base.R.drawable.googleg_standard_color_18), null,
                modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
            Text(stringResource(if (status.signingIn) R.string.cl_signing_in else R.string.cl_google))
        }
        ManagementHint(stringResource(R.string.cl_local_notice), Modifier.padding(top = 8.dp))
        PrivacyPolicyLink()
        return
    }

    // Never retain a user reference, a confirmation, or profile contents across a session switch.
    key(email) {
        var open by remember { mutableStateOf(false) }
        val profile = model.current
        val summary = when {
            (status.storedConflicts > 0 || status.conflicts.isNotEmpty()) -> R.string.cl_conflict
            status.retryAt != null -> R.string.cl_quota
            status.paused -> R.string.cl_paused
            status.offline -> R.string.cl_offline
            status.failed -> R.string.cl_failed
            status.waitingForSource -> R.string.cl_waiting_upload
            status.download != null -> R.string.cl_download
            status.syncing -> R.string.cl_syncing
            status.pending > 0 -> R.string.cl_pending
            profile != null && profile.id !in status.linked -> R.string.cl_local_profile
            status.lastSuccess == null -> R.string.cl_waiting
            else -> R.string.cl_synced
        }
        if (compact) {
            IconButton(onClick = { open = true }) {
                val attention = (status.storedConflicts > 0 || status.conflicts.isNotEmpty()) || status.failed
                val symbol = when {
                    attention -> Icons.Rounded.SyncProblem
                    status.retryAt != null || status.waitingForSource -> Icons.Rounded.Schedule
                    status.paused || status.offline -> Icons.Rounded.CloudOff
                    status.download != null || status.syncing || status.pending > 0 -> Icons.Rounded.Sync
                    profile != null && profile.id !in status.linked -> Icons.Rounded.CloudQueue
                    else -> Icons.Rounded.CloudDone
                }
                Icon(symbol, stringResource(R.string.cl_title) + " · " + stringResource(summary),
                    tint = if (attention) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary)
            }
        } else Surface(onClick = { open = true }, shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface) {
            Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(if (status.paused || status.offline) Icons.Rounded.CloudOff else Icons.Rounded.Cloud,
                    null, tint = MaterialTheme.colorScheme.secondary)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(if (hideEmail) stringResource(R.string.cl_signed_in) else email,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                    Text(stringResource(summary), style = MaterialTheme.typography.bodyMedium,
                        color = if ((status.storedConflicts > 0 || status.conflicts.isNotEmpty()) || status.failed) MaterialTheme.colorScheme.error
                            else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Icon(Icons.Rounded.ChevronRight, stringResource(R.string.cl_title))
            }
        }
        if (!compact) CollaborationAction(model)
        if (open) {
            ModalBottomSheet(onDismissRequest = { open = false },
                containerColor = MaterialTheme.colorScheme.surface,
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 20.dp)
                    .verticalScroll(rememberScrollState())) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.cl_title), Modifier.weight(1f),
                            style = MaterialTheme.typography.titleLarge)
                        IconButton(onClick = { open = false }) {
                            Icon(Icons.Rounded.Close, stringResource(R.string.close))
                        }
                    }
                    Text(email, fontWeight = FontWeight.SemiBold)
                    if (status.admin) ManagementHint(stringResource(R.string.cl_admin))
                    if (compact) CollaborationAction(model)
                    if (profile != null && status.retryAt == null) {
                        Association(model, profile, status, email)
                    }
                    DeviceProfileClaim(model, email)
                    SyncActions(model, status)
                    for (conflict in status.conflicts) {
                        if (conflict.visibleIn(model.profiles)) key(conflict.profileId) {
                            ConflictAction(conflict, !model.busy && !status.syncing && status.retryAt == null, model)
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    HorizontalDivider()
                    ManagementAction(R.string.cl_switch, Icons.Rounded.SwitchAccount,
                        activity != null && !status.signingIn && !model.busy) {
                        open = false
                        activity?.let(model::signIn)
                    }
                    ManagementAction(R.string.cl_sign_out, Icons.AutoMirrored.Rounded.Logout, !model.busy && !status.signingIn) {
                        open = false
                        model.signOut()
                    }
                    ManagementHint(stringResource(R.string.cl_sign_out_hint))
                }
            }
        }
    }
    if (!compact) PrivacyPolicyLink()
}

@Composable
private fun PrivacyPolicyLink() {
    var open by rememberSaveable { mutableStateOf(false) }
    TextButton(onClick = { open = true }, modifier = Modifier.heightIn(min = 48.dp)) {
        Text(stringResource(R.string.privacy_policy))
    }
    if (open) AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(stringResource(R.string.privacy_policy)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PrivacySection(R.string.privacy_device, R.string.privacy_device_details)
                PrivacySection(R.string.privacy_google, R.string.privacy_google_details)
                PrivacySection(R.string.privacy_cloud, R.string.privacy_cloud_details)
                PrivacySection(R.string.privacy_sharing, R.string.privacy_sharing_details)
                PrivacySection(R.string.privacy_rates, R.string.privacy_rates_details)
                PrivacySection(R.string.privacy_files, R.string.privacy_files_details)
                PrivacySection(R.string.privacy_retention, R.string.privacy_retention_details)
                PrivacySection(R.string.privacy_contact, R.string.privacy_contact_details)
            }
        },
        confirmButton = { TextButton(onClick = { open = false }) { Text(stringResource(R.string.close)) } }
    )
}

@Composable
private fun PrivacySection(title: Int, body: Int) {
    Text(stringResource(title), modifier = Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)
    Text(stringResource(body), style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun DeviceProfileClaim(model: KeelViewModel, email: String) {
    var choosing by remember { mutableStateOf(false) }
    val enabled = !model.busy && !model.cloud.signingIn
    ManagementAction(R.string.cl_move, Icons.Rounded.PhoneAndroid, enabled) { choosing = true }
    if (!choosing) return

    // Read the signed-out ledger only at the user's request. Never save this dialog across sessions.
    val devices: List<Profile>? by model.deviceProfiles.collectAsState(initial = null)
    val profiles = devices?.filterNot { it.deleted }
    var selected by remember { mutableStateOf<Pair<String, Long>?>(null) }
    val target = profiles?.find { it.id == selected?.first && it.revision == selected?.second }
    val cancel = { choosing = false }
    AlertDialog(
        onDismissRequest = cancel,
        title = { Text(stringResource(if (target == null) R.string.cl_choose_device else R.string.cl_move)) },
        text = {
            if (target != null) {
                Text(stringResource(R.string.cl_move_body, target.name.localized(), email),
                    Modifier.verticalScroll(rememberScrollState()))
            } else if (profiles == null) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            } else if (profiles.isEmpty()) {
                Text(stringResource(R.string.cl_no_devices))
            } else {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    for (profile in profiles) {
                        TextButton(
                            onClick = { selected = profile.id to profile.revision },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        ) {
                            Text(profile.name.localized(), Modifier.weight(1f))
                            Spacer(Modifier.width(8.dp))
                            Text(profile.unit.name)
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (target != null) {
                TextButton(enabled = enabled, onClick = {
                    choosing = false
                    model.claim(target)
                }) { Text(stringResource(R.string.cl_confirm_move)) }
            }
        },
        dismissButton = {
            TextButton(onClick = cancel) { Text(stringResource(R.string.cancel)) }
        }
    )
}

@Composable
private fun Association(model: KeelViewModel, profile: Profile, status: CloudStatus, email: String) {
    ManagementSection(R.string.profile)
    val name = profile.name.localized()
    Text(name, fontWeight = FontWeight.SemiBold)
    if (profile.id in status.linked) {
        ManagementHint(stringResource(R.string.cl_linked))
    } else if (!status.canCreate && !status.admin) {
        ManagementHint(stringResource(R.string.cl_admin_only))
    } else {
        var confirming by remember(profile.id, profile.revision) { mutableStateOf(false) }
        ManagementHint(stringResource(R.string.cl_local_profile))
        ManagementAction(R.string.cl_link, Icons.Rounded.CloudUpload, !model.busy && !status.syncing) {
            confirming = true
        }
        if (confirming) AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(stringResource(R.string.cl_link_title, name)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(stringResource(R.string.cl_link_body, name, email))
                    if (profile.entries.size + profile.trash.size >= 7_500) {
                        Text(stringResource(R.string.cl_large_upload), Modifier.padding(top = 8.dp),
                            color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { confirming = false; model.link(profile) },
                    enabled = !model.busy && !status.syncing) { Text(stringResource(R.string.cl_confirm_upload)) }
            },
            dismissButton = {
                TextButton(onClick = { confirming = false }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }
}

@Composable
private fun SyncActions(model: KeelViewModel, status: CloudStatus) {
    ManagementSection(R.string.cl_sync)
    val locale = appLocale()
    val last = status.lastSuccess?.let {
        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, locale).format(Date(it))
    } ?: stringResource(R.string.cl_never)
    ManagementHint(stringResource(R.string.cl_last, last))
    ManagementHint(stringResource(R.string.cl_counts, status.pending, maxOf(status.storedConflicts, status.conflicts.size)))
    status.retryAt?.let { at ->
        val date = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, locale).format(Date(at))
        Text(stringResource(R.string.cl_quota), color = MaterialTheme.colorScheme.secondary,
            style = MaterialTheme.typography.titleSmall)
        ManagementHint(stringResource(R.string.cl_quota_hint))
        if (!status.paused) ManagementHint(stringResource(R.string.cl_quota_retry, date))
    }
    if (status.waitingForSource) ManagementHint(stringResource(R.string.cl_waiting_hint))
    status.download?.let { progress ->
        Text(stringResource(R.string.cl_download), style = MaterialTheme.typography.titleSmall)
        if (!LocalPrivacyMask.current) {
            val total = progress.total
            ManagementHint(if (total == null) stringResource(R.string.cl_download_rows, progress.rows)
                else stringResource(R.string.cl_download_total, progress.rows, total))
            if (total != null && total > 0 && !progress.rowsDone) {
                LinearProgressIndicator(progress = { progress.rows.toFloat() / total },
                    modifier = Modifier.fillMaxWidth())
            }
            ManagementHint(stringResource(R.string.cl_download_history, progress.events))
        }
        ManagementHint(stringResource(R.string.cl_download_hint))
    }
    if (status.offline) ManagementHint(stringResource(R.string.cl_offline))
    if (status.failed) Text(stringResource(R.string.cl_failed_hint), color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodyMedium)
    val autoLabel = stringResource(R.string.cl_auto)
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(autoLabel, Modifier.weight(1f))
        Switch(checked = !status.paused, onCheckedChange = { model.pauseSync(!it) },
            modifier = Modifier.semantics { contentDescription = autoLabel })
    }
    if (status.paused) ManagementHint(stringResource(R.string.cl_paused_hint))
    if (status.syncing) {
        if (status.download?.let { !it.rowsDone && it.total != null && !LocalPrivacyMask.current } != true)
            LinearProgressIndicator(Modifier.fillMaxWidth())
        ManagementAction(R.string.cl_stop, Icons.Rounded.Pause, true) { model.pauseSync(true) }
    } else if (status.retryAt != null) {
        ManagementAction(R.string.cl_quota_check, Icons.Rounded.Sync, !model.busy && !status.offline) {
            model.retryCapacity()
        }
    } else {
        ManagementAction(if (status.download == null) R.string.cl_now else R.string.cl_continue,
            Icons.Rounded.Sync, !model.busy) { model.manualSync() }
    }
}

@Composable
private fun ConflictAction(conflict: Conflict, enabled: Boolean, model: KeelViewModel) {
    var reviewing by remember(conflict.local, conflict.remote) { mutableStateOf(false) }
    var choice by remember(conflict.local, conflict.remote) { mutableStateOf<Boolean?>(null) }
    OutlinedButton(onClick = { reviewing = true }, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.cl_review, conflict.local.name.localized()))
    }
    if (reviewing && LocalPrivacyMask.current) {
        RevealAmounts(model) { reviewing = false }
        return
    }
    if (reviewing && conflict.renameRequired) {
        AlertDialog(
            onDismissRequest = { reviewing = false },
            title = { Text(stringResource(R.string.cl_name_collision)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    ManagementHint(stringResource(R.string.cl_rename_hint))
                    Differences(conflict)
                }
            },
            confirmButton = {
                TextButton(onClick = { reviewing = false }) { Text(stringResource(R.string.close)) }
            }
        )
        return
    }
    if (reviewing) AlertDialog(
        onDismissRequest = { reviewing = false },
        title = { Text(stringResource(R.string.cl_choose)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ManagementHint(stringResource(R.string.cl_merge))
                ManagementHint(stringResource(if (conflict.shared) R.string.cl_shared_history else R.string.cl_recovery))
                if (conflict.committedSlot) ManagementHint(stringResource(R.string.cl_committed_slot))
                else Version(conflict.local, R.string.cl_device, choice == true) { choice = true }
                Version(conflict.remote, R.string.cl_server, choice == false) { choice = false }
                Differences(conflict)
            }
        },
        confirmButton = {
            TextButton(enabled = enabled && choice != null, onClick = {
                choice?.let { model.resolve(conflict, it) }
                reviewing = false
            }) {
                Text(stringResource(when (choice) {
                    true -> R.string.cl_keep_local
                    false -> R.string.cl_keep_remote
                    null -> R.string.cl_confirm
                }))
            }
        },
        dismissButton = {
            TextButton(onClick = { reviewing = false }) { Text(stringResource(R.string.cancel)) }
        }
    )
}

@Composable
private fun Version(profile: Profile, label: Int, selected: Boolean, choose: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(14.dp), color = if (selected) colors.primaryContainer else colors.surface) {
        Row(Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = choose).padding(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(label), fontWeight = FontWeight.SemiBold)
                Text(profile.name.localized() + " · " + profile.unit.name)
                if (profile.deleted) Text(stringResource(R.string.cl_deleted), color = colors.error)
                ManagementHint(stringResource(R.string.cl_version, profile.revision, profile.entries.size, profile.trash.size))
                for ((unit, value) in profile.balances) {
                    Text(if (profile.pending(unit) > 0) stringResource(R.string.fx_partial, money(value, unit))
                        else money(value, unit), style = MaterialTheme.typography.bodyMedium)
                }
            }
            RadioButton(selected, onClick = null)
        }
    }
}

private enum class Field(val table: String) {
    PROFILE("profiles"), ENTRY("entries"), ACCOUNT("accounts"), MEMBER("members"),
    CATEGORY("categories"), BUDGET("budgets"), FAVORITES("favorites"), PLAN("plans"),
    SCHEDULE("schedules"), SKIP("skips")
}

private data class Difference(val field: Field, val id: String)

private fun changes(a: Profile, b: Profile, keys: Set<String>): List<Difference> = buildList {
    fun include(field: Field, id: String) {
        // Budgets and stars are keyed by category in the UI, by their own record ID on the wire.
        val table = field.table + "_"
        if (keys.isEmpty() || table + id in keys ||
            ((field == Field.BUDGET || field == Field.FAVORITES) && keys.any { it.startsWith(table) })) {
            add(Difference(field, id))
        }
    }
    fun <T> compare(field: Field, left: Map<String, T>, right: Map<String, T>) {
        for (id in left.keys + right.keys) if (left[id] != right[id]) include(field, id)
    }
    fun Profile.history() = entries.associate { it.id to (it to false) } + trash.associate { it.id to (it to true) }
    fun Profile.limits() = budgets.entries.associate { it.key.id to (it.value to budgetUnit(it.key)) }
    if (a.name != b.name || a.unit != b.unit || a.deleted != b.deleted) include(Field.PROFILE, a.id)
    compare(Field.ENTRY, a.history(), b.history())
    compare(Field.PLAN, a.plans.associateBy { it.id }, b.plans.associateBy { it.id })
    compare(Field.SCHEDULE, a.schedules.associateBy { it.id }, b.schedules.associateBy { it.id })
    compare(Field.SKIP, a.skips.associateBy { it.id }, b.skips.associateBy { it.id })
    compare(Field.ACCOUNT, a.accounts.associateBy { it.id }, b.accounts.associateBy { it.id })
    compare(Field.MEMBER, a.members.associateBy { it.id }, b.members.associateBy { it.id })
    compare(Field.CATEGORY, a.categories.associateBy { it.id }, b.categories.associateBy { it.id })
    compare(Field.BUDGET, a.limits(), b.limits())
    if (a.favorites != b.favorites) include(Field.FAVORITES, "")
}

@Composable
private fun Differences(conflict: Conflict) {
    val local = conflict.local
    val remote = conflict.remote
    val differences = remember(conflict) { changes(local, remote, conflict.keys) }
    if (differences.isEmpty()) return
    var page by remember(conflict) { mutableIntStateOf(0) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { page-- }, enabled = page > 0) {
            Icon(Icons.Rounded.ChevronLeft, stringResource(R.string.cl_previous))
        }
        Text(stringResource(R.string.cl_difference, page + 1, differences.size), Modifier.weight(1f))
        IconButton(onClick = { page++ }, enabled = page < differences.lastIndex) {
            Icon(Icons.Rounded.ChevronRight, stringResource(R.string.cl_next))
        }
    }
    val diff = differences[page]
    for ((profile, title) in listOf(local to R.string.cl_device, remote to R.string.cl_server)) {
        Text(stringResource(title), fontWeight = FontWeight.SemiBold)
        DifferenceValue(profile, diff)
    }
}

@Composable
private fun DifferenceValue(profile: Profile, diff: Difference) {
    val id = diff.id
    val archived = " · " + stringResource(R.string.mg_archived)
    val absent = stringResource(R.string.cl_absent)
    when (diff.field) {
        Field.PROFILE -> Text(profile.name.localized() + " · " + profile.unit.name +
            if (profile.deleted) " · " + stringResource(R.string.cl_deleted) else "")
        Field.ENTRY -> {
            val active = profile.entries.find { it.id == id }
            val entry = active ?: profile.trash.find { it.id == id }
            if (entry == null) {
                Text(absent)
                return
            }
            if (active == null) Text(stringResource(R.string.cl_deleted), color = MaterialTheme.colorScheme.error)
            Text(entry.kind.label() + " · " + money(entry.amount, entry.unit))
            Text(displayDate(entry.date) + " · " + entry.time + " · " + entry.zone)
            Text(entry.category.transactionLabel(profile))
            val from = profile.accounts.first { it.id == entry.accountId }.name.localized()
            val to = profile.accounts.find { it.id == entry.toAccountId }?.name?.localized()
            Text(if (to == null) from else "$from → $to")
            Text(profile.members.first { it.id == entry.memberId }.name.localized())
            for ((target, quote) in entry.quotes) {
                Text(money(quote.amount, target) + (quote.rate?.let { " · 1 ${entry.unit.name} = $it ${target.name}" } ?: ""))
            }
            if (entry.note.en.isNotEmpty()) Text(entry.note.localized())
        }
        Field.ACCOUNT -> {
            val item = profile.accounts.find { it.id == id }
            Text(if (item == null) absent else item.name.localized() + " · " +
                stringResource(R.string.opening) + " " + money(item.opening, item.unit) +
                if (item.archived) archived else "")
        }
        Field.MEMBER -> {
            val person = profile.members.find { it.id == id }
            Text(if (person == null) absent else person.name.localized() + if (person.archived) archived else "")
        }
        Field.CATEGORY -> {
            val category = profile.categories.find { it.id == id }
            if (category == null) Text(absent) else Row(verticalAlignment = Alignment.CenterVertically) {
                CategoryBadge(category)
                Spacer(Modifier.width(8.dp))
                Text(category.transactionLabel(profile) + if (category.archived) archived else "")
            }
        }
        Field.BUDGET -> {
            val item = profile.budgets.entries.find { it.key.id == id }
            Text(if (item == null) absent else item.key.label() + " · " + money(item.value, profile.budgetUnit(item.key)))
        }
        Field.PLAN -> {
            val plan = profile.plans.find { it.id == id }
            if (plan == null) Text(absent) else {
                Text(stringResource(R.string.budgets) + " · " + money(plan.amount, plan.unit))
                Text(displayDate(plan.start) + " – " + displayDate(plan.end))
                profile.categories.find { it.id == plan.categoryId }?.let { Text(it.label()) }
            }
        }
        Field.SCHEDULE -> {
            val schedule = profile.schedules.find { it.id == id }
            if (schedule == null) Text(absent) else {
                val item = schedule.template
                Text(stringResource(R.string.rec_title) + " · " + money(item.amount, item.unit))
                Text(item.category.transactionLabel(profile) + " · " + displayDate(item.date) + " · " + item.time)
                val frequency = when (schedule.frequency) {
                    Frequency.DAILY -> R.string.rec_daily
                    Frequency.WEEKLY -> R.string.rec_weekly
                    Frequency.MONTHLY -> R.string.rec_monthly
                    Frequency.YEARLY -> R.string.rec_yearly
                }
                Text(stringResource(frequency) + " × " + schedule.interval + " · " + item.zone)
                if (schedule.deleted) Text(stringResource(R.string.cl_deleted))
                else if (schedule.paused) Text(stringResource(R.string.rec_paused))
                if (item.note.en.isNotEmpty()) Text(item.note.localized())
            }
        }
        Field.SKIP -> {
            val skip = profile.skips.singleOrNull { it.id == id }
            Text(if (skip == null) absent else stringResource(R.string.rec_skip) + " · " + displayDate(skip.date))
        }
        Field.FAVORITES -> Text(stringResource(R.string.add_favorites) + " · " +
            profile.favorites.map { it.label() }.joinToString())
    }
}
