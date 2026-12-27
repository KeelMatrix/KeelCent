package io.github.keelmatrix.keelcent.cloud

import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import com.google.firebase.auth.FirebaseAuth
import io.github.keelmatrix.keelcent.data.HistoryFilter
import io.github.keelmatrix.keelcent.data.Profile
import io.github.keelmatrix.keelcent.portability.*
import io.github.keelmatrix.keelcent.storage.KeelDatabase
import java.io.File
import java.util.UUID
import org.json.JSONObject

/** Only invoked on a signed-in development test fixture. Keep the native download unpublished. */
internal suspend fun delayedExport(
    context: Context, fixture: String, phase: String, db: KeelDatabase, uid: String,
    p: Profile, sharing: Collaboration
) {
    require(phase in setOf("delayAllow", "delayRevoke", "delayReplace"))
    require(context.packageName == "io.github.keelmatrix.keelcent.debug2")
    require(fixture.matches(Regex("M9-validation-[0-9a-f]{16}")) && p.name.en == fixture)
    val owner = requireNotNull(p.ownerUid)
    val resolver = context.contentResolver
    val active = { FirebaseAuth.getInstance().currentUser?.uid == uid }
    var checks = 0
    val gate = PortableStore(db, uid, p, active) { link ->
        checks++
        sharing.exportAllowed(owner, p.id, link.grantVersion, link.generation)
    }
    val ready = File(context.filesDir, "$fixture-$phase.ready")
    val next = File(context.filesDir, "$fixture-$phase.continue")
    check(!ready.exists() && !next.exists())
    var calls = 0
    val documents = DocumentIO(resolver, context.cacheDir) {
        if (++calls == 2) {
            // Pause with the real provider descriptor open and the last local grant unchanged.
            if (phase != "delayAllow") {
                check(ready.createNewFile())
                val deadline = SystemClock.elapsedRealtime() + 90_000
                while (!next.exists() && SystemClock.elapsedRealtime() < deadline) Thread.sleep(150)
                check(next.exists()) { "Owner phase did not complete" }
            }
            Thread.sleep(1_100)
        }
        SystemClock.elapsedRealtime()
    }
    val target = checkNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, "KeelCent-QA-${UUID.randomUUID()}.json")
        put(MediaStore.MediaColumns.MIME_TYPE, "application/json")
        put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
        put(MediaStore.MediaColumns.IS_PENDING, 1)
    }))
    try {
        val result = runCatching { documents.save(target, gate, HistoryFilter(), ExportFormat.JSON, active) }
        check(checks == 3 && calls >= 2) { "Unexpected authorization sequence" }
        val data = checkNotNull(resolver.openInputStream(target)).use { it.readBytes() }
        if (phase == "delayAllow") {
            result.getOrThrow()
            check(JSONObject(String(data, Charsets.UTF_8)).getInt("count") == p.entries.size)
        } else {
            check((result.exceptionOrNull() as? FileBlocked)?.state == FileState.DENIED)
            check(data.isEmpty()) { "Unexpected bytes after denial" }
        }
    } finally {
        ready.delete()
        next.delete()
        check(resolver.delete(target, null, null) == 1)
    }
}
