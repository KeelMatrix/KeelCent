package io.github.keelmatrix.keelcent.portability

import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.*
import io.github.keelmatrix.keelcent.R
import io.github.keelmatrix.keelcent.data.*
import kotlinx.coroutines.*

internal enum class FilePage { MENU, EXPORT, BACKUP, RESTORE, PREVIEW, SAVED, RESTORED }

/** Match the case-insensitive equality used by both confirmation and the Room transaction. */
internal fun suggestRestoreName(base: String, existing: List<String>): String {
    val taken = existing.toSortedSet(String.CASE_INSENSITIVE_ORDER)
    return generateSequence(1) { it + 1 }.map {
        val suffix = if (it == 1) "" else " ($it)"
        base.textPrefix(36 - suffix.length).trimEnd() + suffix
    }.first { it !in taken }
}

/** Kept in the ViewModel while the system picker is open. No archive or URI in saved instance state. */
internal class DataFiles(
    val source: Profile?,
    initial: HistoryFilter?,
    private val scope: CoroutineScope,
    private val documents: DocumentIO,
    private val output: PortableStore?,
    private val imports: RestoreStore,
    private val active: () -> Boolean,
    private val selected: (String) -> Unit,
    private val names: () -> List<String>
) {
    var page by mutableStateOf(when {
        source == null -> FilePage.RESTORE
        initial != null -> FilePage.EXPORT
        else -> FilePage.MENU
    })
        private set
    var filter by mutableStateOf(initial ?: HistoryFilter())
    var format by mutableStateOf(ExportFormat.CSV_COMMA)
    var progress by mutableIntStateOf(0)
        private set
    var message by mutableIntStateOf(0)
        private set
    var archive by mutableStateOf<Archive?>(null)
        private set
    var name by mutableStateOf("")
    var known by mutableStateOf(false)
        private set
    var state by mutableStateOf<FileState?>(null)
        private set
    private var task: Job? = null
    private var saved: Uri? = null
    private var savedFormat: ExportFormat? = null
    private var pending = false

    // Refresh from FileCenter whenever the active profile or sync state changes.

    fun refresh() {
        if (output != null && source?.mayExport() == true) scope.launch {
            state = try { output.status() } catch (_: Exception) { FileState.DENIED }
        }
    }

    fun open(next: FilePage) {
        if (progress != 0) return
        message = 0
        saved = null
        archive = null
        page = next
        refresh()
    }

    fun close() {
        task?.cancel()
        archive = null
        saved = null
        pending = false
    }

    fun cancel() { task?.cancel() }
    fun pickerFailure() {
        pending = false
        message = if (page == FilePage.RESTORE) R.string.files_open_failed else R.string.files_failed
    }

    private fun run(status: Int, fallback: Int, action: suspend () -> Unit) {
        if (progress != 0 || !active()) return
        progress = status
        message = 0
        task = scope.launch {
            try {
                action()
            } catch (error: Exception) {
                if (active()) message = when (error) {
                    is CancellationException -> if (status == R.string.files_writing) R.string.files_cancel_write
                        else R.string.files_cancelled
                    is UnsupportedBackupException -> R.string.files_unsupported
                    is BackupTooLargeException -> R.string.files_too_large
                    is DuplicateBackup -> R.string.files_duplicate
                    is RestoreNameTaken -> R.string.files_taken
                    is FileBlocked -> when (error.state) {
                        FileState.STALE -> R.string.files_stale
                        FileState.CONFLICT -> R.string.files_conflict
                        FileState.INCOMPLETE, FileState.PENDING -> R.string.files_shared
                        else -> R.string.files_denied
                    }
                    is IllegalArgumentException -> if (status == R.string.files_reading) R.string.files_corrupt else fallback
                    else -> fallback
                }
            } finally {
                progress = 0
            }
        }
    }

    fun chooseDestination(start: (Intent) -> Unit) {
        // Verify the preview again before a document provider creates an empty destination.
        run(R.string.files_checking, R.string.files_failed) {
            checkNotNull(output).authorize()
            if (active()) try { start(prepare()) } catch (_: Exception) { pickerFailure() }
        }
    }

    private fun prepare(): Intent {
        check(page == FilePage.EXPORT || page == FilePage.BACKUP)
        savedFormat = format.takeIf { page == FilePage.EXPORT }
        val filename = savedFormat?.let { TransactionExport.filename(it, filter) } ?: backupName()
        pending = true
        return createFileIntent(filename, savedFormat)
    }

    fun save(uri: Uri?) {
        if (!pending) return
        pending = false
        if (uri == null) { message = R.string.files_cancelled; return }
        val query = filter
        run(R.string.files_writing, R.string.files_failed) {
            documents.save(uri, checkNotNull(output), query, savedFormat, active)
            saved = uri
            page = FilePage.SAVED
        }
    }

    fun share(start: (Intent) -> Unit) {
        val uri = saved ?: return
        run(R.string.files_checking, R.string.files_share_failed) {
            checkNotNull(output).authorize()
            if (active()) start(shareFileIntent(uri, savedFormat))
        }
    }

    fun read(uri: Uri?, masked: Boolean, fallbackName: String) {
        if (uri == null) { message = R.string.files_cancelled; return }
        run(R.string.files_reading, R.string.files_open_failed) {
            val validated = documents.read(uri, active)
            if (imports.duplicate(validated)) throw DuplicateBackup()
            known = imports.priorVersion(validated)
            val base = if (masked) fallbackName else validated.snapshot.row.name
            name = suggestRestoreName(base, names())
            archive = validated
            page = FilePage.PREVIEW
        }
    }

    fun confirm() {
        val backup = checkNotNull(archive)
        val title = name.trim()
        run(R.string.files_importing, R.string.files_restore_failed) {
            if (names().any { it.equals(title, true) }) throw RestoreNameTaken()
            val id = imports.restore(backup, title, active)
            if (active()) {
                archive = null
                page = FilePage.RESTORED
                selected(id)
            }
        }
    }
}
