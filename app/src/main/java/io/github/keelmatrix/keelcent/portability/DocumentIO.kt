package io.github.keelmatrix.keelcent.portability

import android.content.ClipData
import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import java.io.*
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.*

/** Only a URI returned by the system picker receives data. No filesystem path comes from the caller. */
internal class DocumentIO(private val resolver: ContentResolver, private val cache: File) {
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
        // Unlink the private staging file as soon as both streams are open. On Android the
        // kernel releases it even if the process dies before finally executes.
        val scratch = File.createTempFile("kc-", ".part", cache)
        try {
            FileOutputStream(scratch).use { out ->
                FileInputStream(scratch).use { input ->
                    scratch.delete()
                    val target = out.buffered(64 * 1024)
                    store.write(target, filter, format)
                    target.flush()
                    store.authorize()
                    ensureActive()
                    if (!active()) throw FileBlocked(FileState.DENIED)
                    val destination = resolver.openOutputStream(uri, "wt") ?: throw IOException()
                    destination.use { stream ->
                        val block = ByteArray(64 * 1024)
                        while (true) {
                            ensureActive()
                            if (!active()) throw FileBlocked(FileState.DENIED)
                            store.requireActive()
                            val count = input.read(block)
                            if (count == -1) break
                            stream.write(block, 0, count)
                        }
                        stream.flush()
                    }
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
