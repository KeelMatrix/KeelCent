package io.github.keelmatrix.keelcent.ui

import android.app.Activity
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.keelmatrix.keelcent.KeelViewModel
import io.github.keelmatrix.keelcent.R
import io.github.keelmatrix.keelcent.data.*
import io.github.keelmatrix.keelcent.portability.*
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val FilePage.title get() = when (this) {
    FilePage.MENU -> R.string.files_section
    FilePage.EXPORT -> R.string.files_export
    FilePage.BACKUP -> R.string.files_backup
    FilePage.RESTORE -> R.string.files_restore
    FilePage.PREVIEW -> R.string.files_preview
    FilePage.SAVED -> R.string.files_saved
    FilePage.RESTORED -> R.string.files_restored
}

private val FileState.label get() = when (this) {
    FileState.LOCAL -> R.string.files_local
    FileState.SYNCED -> R.string.files_synced
    FileState.PENDING -> R.string.files_pending
    FileState.INCOMPLETE -> R.string.files_incomplete
    FileState.CONFLICT -> R.string.files_conflict
    FileState.DENIED -> R.string.files_denied
    FileState.STALE -> R.string.files_stale
}

@Composable
internal fun FileCenter(model: KeelViewModel, files: DataFiles) {
    val masked = LocalPrivacyMask.current
    val fallback = stringResource(R.string.files_use_copy)
    val context = LocalContext.current
    val open = rememberLauncherForActivityResult(OpenDocument()) { uri -> files.read(uri, masked, fallback) }
    val save = rememberLauncherForActivityResult(StartActivityForResult()) { result ->
        val uri = result.data?.data.takeIf { result.resultCode == Activity.RESULT_OK }
        if (uri == null && result.resultCode == Activity.RESULT_OK) files.pickerFailure() else files.save(uri)
    }
    val cloud = model.cloud
    LaunchedEffect(cloud, model.current?.revision) { files.refresh() }
    Dialog(onDismissRequest = { files.back(model::closeFiles) }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        FileContent(files, model.current, cloud.failed || cloud.offline || cloud.paused || cloud.syncing ||
            cloud.retryAt != null,
            close = model::closeFiles,
            save = { files.chooseDestination { save.launch(it) } },
            open = {
                try { open.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }
                catch (_: Exception) { files.pickerFailure() }
            },
            share = { files.share { context.startActivity(it) } })
    }
}

private fun DataFiles.back(close: () -> Unit) {
    if (progress != 0) return
    if (page == FilePage.PREVIEW) open(FilePage.RESTORE)
    else close()
}

@Composable
internal fun FileContent(
    files: DataFiles, current: Profile?, syncIncomplete: Boolean, close: () -> Unit,
    save: () -> Unit, open: () -> Unit, share: () -> Unit
) {
    val masked = LocalPrivacyMask.current
    val p = files.source
    val page = files.page
    val working = files.progress != 0
    val status = if (files.state == FileState.SYNCED && syncIncomplete) FileState.INCOMPLETE else files.state
    val shared = p?.ownerUid != null
    val allowed = p != null && p.mayExport() && current?.let {
        it.id == p.id && it.ownerUid == p.ownerUid && it.mayExport()
    } == true
    val writable = allowed && status != null &&
        status !in setOf(FileState.DENIED, FileState.STALE, FileState.CONFLICT) &&
        (!shared || status == FileState.SYNCED)
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.safeDrawingPadding().imePadding(), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 640.dp).fillMaxSize().padding(horizontal = 18.dp)) {
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton({ files.back(close) }, enabled = !working) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.history_back))
                    }
                    Text(stringResource(page.title), Modifier.weight(1f).semantics { heading() },
                        style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                }
                if (files.message != 0) {
                    Text(stringResource(files.message), Modifier.padding(bottom = 10.dp),
                        color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                }
                if (working) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(stringResource(files.progress), Modifier.padding(vertical = 18.dp))
                    if (files.progress != R.string.files_importing) {
                        TextButton(onClick = files::cancel) { Text(stringResource(R.string.cancel)) }
                    }
                    return@Column
                }
                key(page) {
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (p != null && page in setOf(FilePage.MENU, FilePage.EXPORT, FilePage.BACKUP)) {
                            val state = when {
                                !allowed -> FileState.DENIED
                                current.revision != p.revision -> FileState.STALE
                                else -> status
                            }
                            if (allowed && !masked) Text(p.name.localized(), style = MaterialTheme.typography.titleMedium)
                            state?.let { ManagementHint(stringResource(it.label)) }
                            if (shared && allowed) ManagementHint(stringResource(R.string.files_shared))
                            else if (state != FileState.LOCAL && allowed) ManagementHint(stringResource(R.string.files_no_cloud))
                        }
                        when (page) {
                            FilePage.MENU -> {
                                Choice(R.string.files_export, R.string.files_export_hint, Icons.Rounded.FileDownload, writable) {
                                    files.open(FilePage.EXPORT)
                                }
                                Choice(R.string.files_backup, R.string.files_backup_hint, Icons.Rounded.Inventory2, writable) {
                                    files.open(FilePage.BACKUP)
                                }
                                Choice(R.string.files_restore, R.string.files_restore_hint, Icons.Rounded.SettingsBackupRestore) {
                                    files.open(FilePage.RESTORE)
                                }
                            }
                            FilePage.EXPORT, FilePage.BACKUP -> {
                                if (allowed && p.revision == current.revision) {
                                    OutputPreview(files, p, writable, save)
                                }
                            }
                            FilePage.RESTORE -> {
                                Text(stringResource(R.string.files_restore_hint))
                                ManagementHint(stringResource(R.string.files_confirm_body))
                                Button(onClick = open, modifier = Modifier.fillMaxWidth()) {
                                    Text(stringResource(R.string.files_select))
                                }
                            }
                            FilePage.PREVIEW -> RestorePreview(files)
                            FilePage.SAVED -> {
                                SensitiveFileNotice()
                                if (allowed) FilledTonalButton(onClick = share, modifier = Modifier.fillMaxWidth()) {
                                    Icon(Icons.Rounded.Share, null)
                                    Spacer(Modifier.width(8.dp))
                                    Text(stringResource(R.string.files_share))
                                }
                            }
                            FilePage.RESTORED -> Icon(Icons.Rounded.CheckCircle, null,
                                Modifier.size(48.dp), tint = MaterialTheme.colorScheme.secondary)
                        }
                        if (page == FilePage.SAVED || page == FilePage.RESTORED) {
                            Button(onClick = close, modifier = Modifier.fillMaxWidth()) {
                                Text(stringResource(R.string.files_done))
                            }
                        }
                        Spacer(Modifier.height(18.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun Choice(title: Int, hint: Int, icon: ImageVector, enabled: Boolean = true, open: () -> Unit) {
    Surface(onClick = open, enabled = enabled, shape = RoundedCornerShape(18.dp)) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = if (enabled) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.outline)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(title), style = MaterialTheme.typography.titleMedium,
                    color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline)
                ManagementHint(stringResource(hint))
            }
            if (enabled) Icon(Icons.Rounded.ChevronRight, null) else Icon(Icons.Rounded.Lock, null)
        }
    }
}

@Composable
private fun SensitiveFileNotice() {
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.secondaryContainer) {
        Row(Modifier.padding(14.dp)) {
            Icon(Icons.Rounded.PrivacyTip, null, Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Text(stringResource(R.string.files_private), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun OutputPreview(files: DataFiles, p: Profile, enabled: Boolean, save: () -> Unit) {
    val backup = files.page == FilePage.BACKUP
    val filter = if (backup) HistoryFilter() else files.filter
    var count by remember(filter, p) { mutableStateOf<Int?>(null) }
    LaunchedEffect(filter, p) { count = withContext(Dispatchers.Default) { filter.entries(p).size } }
    if (!backup) {
        Text(stringResource(R.string.files_scope), style = MaterialTheme.typography.titleMedium)
        FilterControls(p, filter, { files.filter = it }, includeDates = true)
        Text(stringResource(R.string.files_format), style = MaterialTheme.typography.titleMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (format in ExportFormat.entries) FilterChip(files.format == format, { files.format = format },
                label = { Text(stringResource(when (format) {
                    ExportFormat.CSV_COMMA -> R.string.files_csv_comma
                    ExportFormat.CSV_SEMICOLON -> R.string.files_csv_semi
                    ExportFormat.JSON -> R.string.files_json
                })) })
        }
        ManagementHint(stringResource(R.string.files_not_backup))
    } else Text(stringResource(R.string.files_backup_hint))
    count?.let { Text(stringResource(R.string.files_rows, it), style = MaterialTheme.typography.titleMedium) }
        ?: LinearProgressIndicator(Modifier.fillMaxWidth())
    if (backup) ScopeCounts(p)
    SensitiveFileNotice()
    Button(onClick = save, enabled = enabled && count != null, modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp)) {
        Text(stringResource(R.string.files_save))
    }
}

@Composable
private fun ScopeCounts(profile: Profile) {
    ManagementHint(stringResource(R.string.files_includes, profile.accounts.size, profile.categories.size, profile.members.size))
    ManagementHint(stringResource(R.string.files_plans, profile.plans.size + profile.budgets.size,
        profile.schedules.size, profile.skips.size))
}

@Composable
private fun RestorePreview(files: DataFiles) {
    val backup = files.archive ?: return
    val snapshot = backup.snapshot
    val masked = LocalPrivacyMask.current
    val locale = appLocale()
    val time = remember(backup.createdAt, locale) {
        DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM).withLocale(locale)
            .withZone(ZoneId.systemDefault()).format(backup.createdAt)
    }
    val deleted = remember(snapshot) { snapshot.entries.count { it.audit.deletedAt != null } }
    if (!masked) Text(snapshot.row.name + " · " + snapshot.row.currency, style = MaterialTheme.typography.titleLarge)
    else ManagementHint(stringResource(R.string.files_masked))
    ManagementHint(stringResource(R.string.files_created, time))
    Text(stringResource(R.string.files_rows, snapshot.entries.size - deleted), style = MaterialTheme.typography.titleMedium)
    ManagementHint(stringResource(R.string.files_includes, snapshot.accounts.size, snapshot.categories.size, snapshot.members.size))
    ManagementHint(stringResource(R.string.files_plans, snapshot.budgets.size + snapshot.plans.size,
        snapshot.schedules.size, snapshot.skips.size))
    ManagementHint(stringResource(R.string.files_history, deleted, backup.events.size))
    if (files.known) Text(stringResource(R.string.files_known), color = MaterialTheme.colorScheme.error)
    OutlinedTextField(files.name, { files.name = it.textPrefix(36) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
        label = { Text(stringResource(R.string.files_name)) })
    ManagementHint(stringResource(R.string.files_confirm_body))
    var confirm by remember { mutableStateOf(false) }
    Button(onClick = { confirm = true }, enabled = files.name.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.files_confirm))
    }
    if (confirm) ManagementConfirm(stringResource(R.string.files_confirm_title),
        stringResource(R.string.files_confirm_body), R.string.files_confirm, { confirm = false }) {
        confirm = false
        files.confirm()
    }
}
