package io.github.keelmatrix.keelcent.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.keelmatrix.keelcent.KeelViewModel
import io.github.keelmatrix.keelcent.R
import io.github.keelmatrix.keelcent.cloud.*
import io.github.keelmatrix.keelcent.data.Profile
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch

private sealed class PageOfSharing(val title: Int) {
    data object Overview : PageOfSharing(R.string.co_title)
    data object Join : PageOfSharing(R.string.co_join)
    data object Invite : PageOfSharing(R.string.co_invite)
    data object Delegate : PageOfSharing(R.string.co_delegate)
    class Sent(val token: String) : PageOfSharing(R.string.co_invitation)
    class Member(val uid: String) : PageOfSharing(R.string.co_member)
}

// Keep codes, email drafts, participant data and confirmations scoped to the signed-in dialog.
private class Sharing(
    val service: Collaboration,
    val uid: String,
    val email: String,
    val model: KeelViewModel,
    private val scope: CoroutineScope
) {
    var page by mutableStateOf<PageOfSharing>(PageOfSharing.Overview)
    var busy by mutableStateOf(false)
    var message by mutableIntStateOf(0)
    var failed by mutableStateOf(false)
    val enabled get() = !busy && !model.busy && !model.cloud.offline

    fun show(next: PageOfSharing) {
        message = 0
        page = next
    }

    fun request(success: Int = 0, block: suspend () -> Unit) {
        if (!enabled) return
        busy = true
        message = 0
        scope.launch {
            try {
                block()
                failed = false
                message = success
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed = true
                message = when ((e as? SharingException)?.reason) {
                    SharingError.INVALID_EMAIL -> R.string.co_invalid_email
                    SharingError.INVALID_CODE -> R.string.co_invalid
                    SharingError.EXPIRED -> R.string.co_expired
                    SharingError.REVOKED -> R.string.co_revoked
                    SharingError.REDEEMED -> R.string.co_used
                    SharingError.REJECTED -> R.string.co_rejected
                    SharingError.ALREADY_JOINED -> R.string.co_already
                    SharingError.STALE -> R.string.mg_stale_body
                    else -> R.string.co_failed
                }
            } finally {
                busy = false
            }
        }
    }

    fun refresh() {
        show(PageOfSharing.Overview)
        model.manualSync()
    }
}

@Composable
internal fun CollaborationAction(model: KeelViewModel) {
    val modelService = model.sharing ?: return
    val uid = model.cloud.uid ?: return
    val email = model.cloud.email ?: return
    var open by remember(uid) { mutableStateOf(false) }
    ManagementAction(R.string.co_title, Icons.Rounded.GroupAdd, !model.cloud.signingIn) { open = true }
    if (!open) return
    val profile = model.current?.takeIf { it.id in model.cloud.linked }
    key(uid, profile?.id, modelService) {
        val scope = rememberCoroutineScope()
        val sharing = remember { Sharing(modelService, uid, email, model, scope) }
        val back = {
            if (sharing.page == PageOfSharing.Overview) open = false else sharing.show(PageOfSharing.Overview)
        }
        Dialog(onDismissRequest = back, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.widthIn(max = 620.dp).fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                Column(Modifier.safeDrawingPadding().imePadding().padding(horizontal = 20.dp)) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (sharing.page != PageOfSharing.Overview) {
                            IconButton(onClick = back, enabled = !sharing.busy) {
                                Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.budget_back))
                            }
                        }
                        Text(stringResource(sharing.page.title), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                        IconButton(onClick = { open = false }) {
                            Icon(Icons.Rounded.Close, stringResource(R.string.close))
                        }
                    }
                    HorizontalDivider()
                    if (sharing.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (model.cloud.offline) ManagementHint(stringResource(R.string.co_offline), Modifier.padding(top = 10.dp))
                    if (sharing.message != 0) {
                        Text(stringResource(sharing.message),
                            Modifier.padding(vertical = 10.dp).semantics { liveRegion = LiveRegionMode.Polite },
                            color = if (sharing.failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary)
                    }
                    SharingContent(sharing, profile)
                }
            }
        }
    }
}

@Composable
private fun <T> observe(source: Flow<List<T>>): List<T>? {
    var rows by remember(source) { mutableStateOf<List<T>?>(null) }
    var failed by remember(source) { mutableStateOf(false) }
    var attempt by remember(source) { mutableIntStateOf(0) }
    LaunchedEffect(source, attempt) {
        source.catch { rows = null; failed = true }.collect { rows = it }
    }
    if (failed) ManagementAction(R.string.retry_load, Icons.Rounded.Refresh) {
        failed = false
        attempt++
    } else if (rows == null) LinearProgressIndicator(Modifier.fillMaxWidth())
    return rows
}

@Composable
private fun SharingContent(sharing: Sharing, profile: Profile?) {
    val owner = profile?.ownerUid ?: sharing.uid
    val service = sharing.service
    val members = if (profile != null) {
        observe(remember(service, owner, profile.id) { service.roster(owner, profile.id) })
    } else null
    val invites = if (profile != null && (Right.INVITE in profile.rights || Right.REMOVE in profile.rights)) {
        observe(remember(service, owner, profile.id) { service.invitations(owner, profile.id) })
    } else null
    key(sharing.page) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 15.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            when (val page = sharing.page) {
                PageOfSharing.Overview -> Overview(sharing, profile, members, invites)
                PageOfSharing.Join -> ReceiveInvitation(sharing)
                PageOfSharing.Invite -> if (profile != null && Right.INVITE in profile.rights) {
                    CreateInvitation(sharing, profile)
                } else ManagementHint(stringResource(R.string.co_unavailable))
                PageOfSharing.Delegate -> if (sharing.model.cloud.admin) Delegate(sharing)
                is PageOfSharing.Sent -> {
                    val invite = invites?.find { it.token == page.token }
                    if (invite != null) SentInvitation(sharing, invite)
                    else ManagementHint(stringResource(R.string.co_wait_invite))
                }
                is PageOfSharing.Member -> if (profile != null && members != null) {
                    val member = members.find { it.uid == page.uid && it.active }
                    if (member != null) EditMember(sharing, profile, member)
                    else ManagementHint(stringResource(R.string.co_unavailable))
                }
            }
        }
    }
}

@Composable
private fun Overview(sharing: Sharing, profile: Profile?, members: List<Participant>?, invites: List<Invitation>?) {
    val uid = sharing.uid
    val model = sharing.model
    ManagementHint(sharing.email)
    OutlinedButton(onClick = { sharing.show(PageOfSharing.Join) }, modifier = Modifier.fillMaxWidth()) {
        Icon(Icons.Rounded.QrCode, null, Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(stringResource(R.string.co_join))
    }
    if (profile == null) {
        ManagementHint(stringResource(R.string.co_link_first))
    } else {
        ManagementSection(R.string.co_people)
        Text(profile.name.localized(), style = MaterialTheme.typography.titleLarge)
        val owner = profile.ownerUid ?: uid
        Person(Icons.Rounded.Shield, stringResource(R.string.co_owner),
            stringResource(if (uid == owner) R.string.co_owner_you else R.string.co_permanent))
        members?.filter { it.active }?.sortedBy { it.email }?.forEach { member ->
            val role = presetName(member.rights)
            val prefix = if (member.uid == uid) stringResource(R.string.co_you) + " · " else ""
            val payer = profile.members.firstOrNull { it.id == member.payerId }
            val suffix = if (payer == null) "" else " · " + payer.name.localized()
            Person(Icons.Rounded.Person, member.email, prefix + stringResource(role) + suffix) {
                sharing.show(PageOfSharing.Member(member.uid))
            }
        }
        if (Right.INVITE in profile.rights) {
            Button(onClick = { sharing.show(PageOfSharing.Invite) }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Rounded.PersonAdd, null, Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.co_invite))
            }
        }
        if (!invites.isNullOrEmpty()) {
            ManagementSection(R.string.co_sent)
            val now = invitationClock()
            invites.sortedByDescending { it.created }.forEach { invite ->
                Person(Icons.Rounded.MailOutline, invite.email,
                    stringResource(invite.label(now)) + " · " + dateTime(invite.created)) {
                    sharing.show(PageOfSharing.Sent(invite.token))
                }
            }
        }
    }
    val joined = observe(remember(sharing) { sharing.service.joined() })
    if (!joined.isNullOrEmpty()) {
        ManagementSection(R.string.co_joined)
        for (item in joined.filter { it.active }) {
            key(item.owner, item.profile) { JoinedProfile(sharing, item) }
        }
    }
    if (model.cloud.admin) {
        HorizontalDivider()
        ManagementAction(R.string.co_delegate, Icons.Rounded.AdminPanelSettings) {
            sharing.show(PageOfSharing.Delegate)
        }
    }
}

@Composable
private fun Person(icon: ImageVector, title: String, description: String, open: (() -> Unit)? = null) {
    val colors = MaterialTheme.colorScheme
    val action = if (open != null) Modifier.clickable(onClick = open) else Modifier
    Row(Modifier.fillMaxWidth().then(action).heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(40.dp).background(colors.primaryContainer, CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = colors.onPrimaryContainer, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Medium)
            ManagementHint(description)
        }
        if (open != null) Icon(Icons.Rounded.ChevronRight, null, tint = colors.onSurfaceVariant)
    }
}

@Composable
private fun JoinedProfile(sharing: Sharing, item: Participant) {
    val profile = sharing.model.profiles.find { it.id == item.profile && it.ownerUid == item.owner }
    val label = profile?.name?.localized() ?: stringResource(R.string.co_ref, item.profile.take(8))
    var confirm by remember(item) { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, fontWeight = FontWeight.Medium)
            ManagementHint(stringResource(presetName(item.rights)))
        }
        TextButton(onClick = { confirm = true }, enabled = sharing.enabled) {
            Text(stringResource(R.string.co_leave), color = MaterialTheme.colorScheme.error)
        }
    }
    if (confirm) ManagementConfirm(stringResource(R.string.co_leave_title, label),
        stringResource(R.string.co_leave_body), R.string.co_leave, { confirm = false }) {
        confirm = false
        sharing.request(R.string.co_left) {
            sharing.service.leave(item.owner, item.profile)
            sharing.model.left(item.owner, item.profile)
            sharing.refresh()
        }
    }
}

@Composable
private fun invitationClock(): Long {
    val time by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(1_000)
            value = System.currentTimeMillis()
        }
    }
    return time
}

@Composable
private fun dateTime(millis: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, appLocale()).format(Date(millis))

private fun Invitation.label(now: Long) = when (status) {
    InviteStatus.PENDING -> if (now >= expires) R.string.co_expired else R.string.co_pending
    InviteStatus.ACCEPTED -> R.string.co_used
    InviteStatus.REJECTED -> R.string.co_rejected
    InviteStatus.REVOKED -> R.string.co_revoked
}

@Composable
private fun EmailField(email: String, enabled: Boolean, update: (String) -> Unit) {
    OutlinedTextField(
        value = email, onValueChange = { if (it.length <= 320) update(it) },
        label = { Text(stringResource(R.string.co_email)) },
        singleLine = true, enabled = enabled, modifier = Modifier.fillMaxWidth(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, autoCorrectEnabled = false)
    )
}

@Composable
private fun CreateInvitation(sharing: Sharing, profile: Profile) {
    var email by remember { mutableStateOf("") }
    val recipient = email.trim().lowercase()
    val own = recipient == sharing.email.lowercase()
    Text(profile.name.localized(), style = MaterialTheme.typography.titleMedium)
    EmailField(email, !sharing.busy) { email = it }
    if (own) Text(stringResource(R.string.co_self), color = MaterialTheme.colorScheme.error)
    ManagementHint(stringResource(R.string.co_invite_hint))
    Button(onClick = {
        sharing.request {
            val code = sharing.service.invite(profile.ownerUid ?: sharing.uid, profile.id, recipient)
            sharing.show(PageOfSharing.Sent(code))
        }
    }, enabled = sharing.enabled && recipient.isNotEmpty() && !own, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.co_create))
    }
}

@Composable
private fun SentInvitation(sharing: Sharing, invite: Invitation) {
    val label = invite.label(invitationClock())
    Text(invite.email, style = MaterialTheme.typography.titleMedium)
    Text(stringResource(label), fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.secondary)
    if (label == R.string.co_pending) {
        ManagementHint(stringResource(R.string.co_expires, dateTime(invite.expires)))
        InvitationCode(invite.token)
        ManagementHint(stringResource(R.string.co_share_hint))
    }
    if (invite.status == InviteStatus.PENDING) {
        var revoke by remember { mutableStateOf(false) }
        ManagementAction(R.string.co_revoke, Icons.Rounded.Block, sharing.enabled, true) { revoke = true }
        if (revoke) ManagementConfirm(
            stringResource(R.string.co_revoke_title, invite.email), stringResource(R.string.co_revoke_body),
            R.string.co_revoke, { revoke = false }
        ) {
            revoke = false
            sharing.request(R.string.co_revoked) {
                sharing.service.revoke(invite.token)
                sharing.show(PageOfSharing.Overview)
            }
        }
    }
}

@Composable
private fun ReceiveInvitation(sharing: Sharing) {
    var code by remember { mutableStateOf("") }
    var preview by remember { mutableStateOf<Invitation?>(null) }
    val invite = preview
    ManagementHint(stringResource(R.string.co_recipient, sharing.email))
    if (invite == null) {
        OutlinedTextField(
            value = code, onValueChange = {
                code = it.trim().take(128)
                sharing.message = 0
            },
            label = { Text(stringResource(R.string.co_code)) }, modifier = Modifier.fillMaxWidth(),
            minLines = 2, maxLines = 4, enabled = !sharing.busy,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, autoCorrectEnabled = false)
        )
        ScanInvitation(!sharing.busy) {
            code = it
            sharing.message = 0
        }
        Button(enabled = code.isNotBlank() && sharing.enabled, modifier = Modifier.fillMaxWidth(), onClick = {
            val token = code
            if (!invitationPattern.matches(token)) {
                sharing.failed = true
                sharing.message = R.string.co_invalid
            } else sharing.request { preview = sharing.service.inspect(token) }
        }) { Text(stringResource(R.string.co_review)) }
        return
    }
    val pending = invite.label(invitationClock()) == R.string.co_pending
    Text(stringResource(R.string.co_ref, invite.profile.take(8)), style = MaterialTheme.typography.titleLarge)
    if (!pending) {
        Text(stringResource(R.string.co_expired), color = MaterialTheme.colorScheme.error)
    } else {
        ManagementHint(stringResource(R.string.co_expires, dateTime(invite.expires)))
        Text(stringResource(R.string.co_review_hint))
        Button(modifier = Modifier.fillMaxWidth(), enabled = sharing.enabled, onClick = {
            sharing.request(R.string.co_accepted) {
                sharing.service.accept(invite.token)
                sharing.refresh()
            }
        }) { Text(stringResource(R.string.co_accept)) }
        var confirm by remember { mutableStateOf(false) }
        ManagementAction(R.string.co_reject, Icons.Rounded.Block, sharing.enabled, true) { confirm = true }
        if (confirm) ManagementConfirm(stringResource(R.string.co_reject_title),
            stringResource(R.string.co_reject_body), R.string.co_reject, { confirm = false }) {
            confirm = false
            sharing.request(R.string.co_rejected) {
                sharing.service.reject(invite.token)
                sharing.show(PageOfSharing.Overview)
            }
        }
    }
    TextButton(onClick = { preview = null; code = ""; sharing.message = 0 }, enabled = !sharing.busy) {
        Text(stringResource(R.string.co_other_code))
    }
}

@Composable
private fun Delegate(sharing: Sharing) {
    var email by remember { mutableStateOf("") }
    var granted by remember { mutableStateOf<Boolean?>(null) }
    var confirm by remember { mutableStateOf(false) }
    val recipient = email.trim().lowercase()
    ManagementHint(stringResource(R.string.co_delegate_hint))
    EmailField(email, !sharing.busy) { email = it; granted = null; sharing.message = 0 }
    val current = granted
    if (current == null) {
        Button(enabled = sharing.enabled && recipient.isNotBlank() && recipient != sharing.email.lowercase(),
            modifier = Modifier.fillMaxWidth(), onClick = {
                sharing.request { granted = sharing.service.delegated(recipient) }
            }) { Text(stringResource(R.string.co_check)) }
    } else {
        val action = if (current) R.string.co_disable else R.string.co_enable
        Text(stringResource(if (current) R.string.co_can_create else R.string.co_cannot_create))
        ManagementAction(action, Icons.Rounded.AdminPanelSettings, sharing.enabled, current) { confirm = true }
        if (confirm) ManagementConfirm(
            stringResource(action), stringResource(if (current) R.string.co_disable_body else R.string.co_enable_body, recipient),
            action, { confirm = false }
        ) {
            confirm = false
            sharing.request(R.string.co_saved) {
                sharing.service.delegate(recipient, !current)
                granted = !current
            }
        }
    }
}

private val ownRights = setOf(Right.VIEW, Right.CREATE, Right.EDIT_OWN, Right.DELETE_OWN, Right.RESTORE_OWN)
private val editRights = ownRights + setOf(Right.EDIT_OTHERS, Right.DELETE_OTHERS, Right.RESTORE_OTHERS)
private val presets = linkedMapOf(
    R.string.co_viewer to setOf(Right.VIEW),
    R.string.co_contributor to ownRights,
    R.string.co_editor to editRights,
    R.string.co_manager to Right.entries.toSet()
)

private fun presetName(rights: Set<Right>) = when {
    Right.VIEW !in rights -> R.string.co_no_view
    else -> presets.entries.find { it.value == rights }?.key ?: R.string.co_custom
}

private fun Right.title(): Int = when (this) {
    Right.VIEW -> R.string.co_right_view
    Right.CREATE -> R.string.co_right_create
    Right.EDIT_OWN -> R.string.co_right_edit_own
    Right.DELETE_OWN -> R.string.co_right_delete_own
    Right.RESTORE_OWN -> R.string.co_right_restore_own
    Right.EDIT_OTHERS -> R.string.co_right_edit_others
    Right.DELETE_OTHERS -> R.string.co_right_delete_others
    Right.RESTORE_OTHERS -> R.string.co_right_restore_others
    Right.ACCOUNTS -> R.string.co_right_accounts
    Right.CATEGORIES -> R.string.co_right_categories
    Right.BUDGETS -> R.string.co_right_budgets
    Right.SETTINGS -> R.string.co_right_settings
    Right.INVITE -> R.string.co_right_invite
    Right.REMOVE -> R.string.co_right_remove
    Right.PERMISSIONS -> R.string.co_right_permissions
    Right.EXPORT -> R.string.co_right_export
    Right.RECURRING -> R.string.co_right_recurring
}

@Composable
private fun EditMember(sharing: Sharing, profile: Profile, member: Participant) {
    val original = remember { member }
    if (member != original) {
        Text(stringResource(R.string.mg_stale_body), color = MaterialTheme.colorScheme.error)
        return
    }
    val manages = member.uid != sharing.uid && profile.rights.containsAll(member.rights)
    val edit = manages && Right.PERMISSIONS in profile.rights
    var selected by remember { mutableStateOf(member.rights) }
    var remove by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    Person(Icons.Rounded.Person, member.email, stringResource(presetName(member.rights)))
    PayerLink(sharing, profile, member)
    HorizontalDivider()
    ManagementSection(R.string.co_access)
    if (edit) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((name, rights) in presets) if (profile.rights.containsAll(rights)) {
                FilterChip(selected = selected == rights, onClick = { selected = rights },
                    enabled = !sharing.busy, label = { Text(stringResource(name)) })
            }
        }
    }
    if (Right.VIEW !in selected) {
        ManagementHint(stringResource(R.string.co_no_view_hint))
    }
    if (edit) {
        val groups = listOf(
            R.string.co_ledger to listOf(Right.VIEW, Right.CREATE, Right.EDIT_OWN, Right.DELETE_OWN, Right.RESTORE_OWN,
                Right.EDIT_OTHERS, Right.DELETE_OTHERS, Right.RESTORE_OTHERS),
            R.string.profile to listOf(Right.ACCOUNTS, Right.CATEGORIES, Right.BUDGETS, Right.RECURRING, Right.SETTINGS),
            R.string.co_people to listOf(Right.INVITE, Right.REMOVE, Right.PERMISSIONS),
            R.string.files_section to listOf(Right.EXPORT)
        )
        for ((label, rights) in groups) {
            val available = rights.filter { it in profile.rights }
            if (available.isNotEmpty()) ManagementSection(label)
            Column {
                for (right in available) {
                    val checked = right in selected
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .toggleable(checked, enabled = !sharing.busy, role = Role.Checkbox) {
                            selected = if (it) selected + right else selected - right
                        }, verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(right.title()), Modifier.weight(1f))
                        Checkbox(checked, onCheckedChange = null, enabled = !sharing.busy)
                    }
                }
            }
        }
        Button(enabled = sharing.enabled && selected != member.rights && profile.rights.containsAll(selected),
            onClick = { confirm = true }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.co_apply))
        }
        if (confirm) {
            val changes = Right.entries.filter { (it in selected) != (it in member.rights) }
                .map { (if (it in selected) "+ " else "− ") + stringResource(it.title()) }
            ManagementConfirm(stringResource(R.string.co_apply_to, member.email), changes.joinToString("\n"),
                R.string.co_apply, { confirm = false }) {
                confirm = false
                sharing.request(R.string.co_saved) {
                    sharing.service.permissions(member, selected)
                    sharing.refresh()
                }
            }
        }
    } else {
        for (right in member.rights) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.secondary)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(right.title()))
            }
        }
    }
    if (manages && Right.REMOVE in profile.rights) {
        HorizontalDivider()
        ManagementAction(R.string.co_remove, Icons.Rounded.PersonRemove, sharing.enabled, true) { remove = true }
        if (remove) ManagementConfirm(stringResource(R.string.co_remove_title, member.email),
            stringResource(R.string.co_remove_body), R.string.co_remove, { remove = false }) {
            remove = false
            sharing.request(R.string.co_removed) {
                sharing.service.remove(member)
                sharing.refresh()
            }
        }
    }
}

@Composable
private fun PayerLink(sharing: Sharing, profile: Profile, member: Participant) {
    val named = profile.members.find { it.id == member.payerId }
    val none = stringResource(R.string.co_no_payer)
    val current = member.payerId.orEmpty()
    val labels = linkedMapOf("" to none)
    profile.activeMembers.forEach { labels[it.id] = it.name.localized() }
    if (current !in labels) labels[current] = named?.name?.localized() ?: stringResource(R.string.co_unavailable)
    if (Right.SETTINGS in profile.rights) {
        var selected by remember { mutableStateOf<String?>(null) }
        ManagementPicker(R.string.co_payer, labels, current, sharing.enabled) { if (it != current) selected = it }
        val next = selected
        if (next != null && (next.isEmpty() || profile.activeMembers.any { it.id == next })) {
            ManagementConfirm(
                stringResource(R.string.co_payer),
                stringResource(R.string.co_link_body, member.email, labels.getValue(next)),
                R.string.save, { selected = null }
            ) {
                selected = null
                sharing.request(R.string.co_saved) {
                    sharing.service.link(member, next.ifEmpty { null })
                    sharing.refresh()
                }
            }
        }
    } else {
        Text(stringResource(R.string.co_payer) + " · " + labels.getValue(current))
    }
    ManagementHint(stringResource(R.string.co_payer_hint))
}
