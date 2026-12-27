package io.github.keelmatrix.keelcent.portability

import android.content.ClipData
import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import java.io.*
import java.nio.channels.Channels
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption.*
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.*

/** Only a URI returned by the system picker receives data. No filesystem path comes from the caller. */
internal class DocumentIO(
    private val resolver: ContentResolver, private val cache: File,
    private val elapsedMs: () -> Long = SystemClock::elapsedRealtime
) {
    private fun document(uri: Uri): Uri {
        require(uri.scheme == ContentResolver.SCHEME_CONTENT && !uri.authority.isNullOrBlank())
        return uri
    }

    suspend fun read(uri: Uri, active: () -> Boolean): Archive = withContext(Dispatchers.IO) {
        val job = coroutineContext.job
        val input = resolver.openInputStream(document(uri)) ?: throw IOException()
        input.buffered().use { source ->
            BackupJson.read(source) {
                job.ensureActive()
                if (!active()) throw FileBlocked(FileState.DENIED)
            }
        }
    }

    suspend fun save(
        uri: Uri, store: PortableStore, filter: io.github.keelmatrix.keelcent.data.HistoryFilter,
        format: ExportFormat?, active: () -> Boolean
    ) = withContext(Dispatchers.IO) {
        document(uri)
        // Keep one private handle through validation and copying. Request deletion on close
        // even on filesystems where removing an open file by path is not supported.
        val scratch = File.createTempFile("kc-", ".part", cache)
        try {
            FileChannel.open(scratch.toPath(), READ, WRITE, DELETE_ON_CLOSE).use { channel ->
                scratch.delete()
                val target = Channels.newOutputStream(channel).buffered(64 * 1024)
                store.write(target, filter, format)
                target.flush()
                channel.position(0L)
                val input = Channels.newInputStream(channel)
                val grant = store.authorize()
                ensureActive()
                if (!active()) throw FileBlocked(FileState.DENIED)
                val authorizedAt = elapsedMs()
                val destination = resolver.openOutputStream(uri, "wt") ?: throw IOException()
                destination.use { stream ->
                    ensureActive()
                    if (!active()) throw FileBlocked(FileState.DENIED)
                    store.checkRelease(grant)
                    // A slow destination can outlive the grant while its listener is offline.
                    // Reconfirm once before first release. Normal opens incur no extra reads.
                    if (grant != null && elapsedMs() - authorizedAt >= 1_000L) store.confirmGrant(grant)
                    var checked = elapsedMs()
                    val block = ByteArray(64 * 1024)
                    while (true) {
                        ensureActive()
                        if (!active()) throw FileBlocked(FileState.DENIED)
                        store.requireActive()
                        val count = input.read(block)
                        if (count == -1) break
                        if (grant != null && elapsedMs() - checked >= 1_000L) {
                            store.checkRelease(grant)
                            checked = elapsedMs()
                        }
                        stream.write(block, 0, count)
                    }
                    stream.flush()
                }
            }
        } finally {
            scratch.delete()
        }
    }
}

internal fun ExportFormat?.mime() = if (this == null || this == ExportFormat.JSON) "application/json" else "text/csv"

internal fun createFileIntent(name: String, format: ExportFormat?) = Intent(Intent.ACTION_CREATE_DOCUMENT)
    .addCategory(Intent.CATEGORY_OPENABLE).setType(format.mime()).putExtra(Intent.EXTRA_TITLE, name)

internal fun shareFileIntent(uri: Uri, format: ExportFormat?): Intent {
    require(uri.scheme == ContentResolver.SCHEME_CONTENT)
    val send = Intent(Intent.ACTION_SEND).setType(format.mime()).putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    send.clipData = ClipData.newRawUri("KeelCent", uri)
    return Intent.createChooser(send, null)
}

internal fun backupName(at: Instant = Instant.now()): String {
    val stamp = DateTimeFormatter.ofPattern("uuuuMMdd'T'HHmmss'Z'", Locale.ROOT).withZone(ZoneOffset.UTC)
    return "KeelCent_backup_${stamp.format(at)}_${UUID.randomUUID().toString().take(8)}.json"
}
