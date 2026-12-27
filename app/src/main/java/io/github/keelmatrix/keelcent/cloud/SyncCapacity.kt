package io.github.keelmatrix.keelcent.cloud

import android.content.SharedPreferences
import androidx.core.content.edit
import com.google.firebase.firestore.FirebaseFirestoreException
import java.time.Clock
import java.time.ZoneId
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.*

/** A wrapped Firestore refusal is distinct from a network outage or a rejected grant. */
internal fun Throwable.isQuotaFailure(): Boolean =
    generateSequence(this) { it.cause }.take(16).filterIsInstance<FirebaseFirestoreException>().any {
        it.code == FirebaseFirestoreException.Code.RESOURCE_EXHAUSTED
    }

/** The daily allocation belongs to the project, including after a change of signed-in account.
 * RESOURCE_EXHAUSTED may also mean a shorter throttle. The deadline is a retry time only. */
internal class SyncCapacity(
    private val preferences: SharedPreferences,
    private val clock: Clock = Clock.systemUTC()
) {
    private val key = "firestoreRetryAt"
    val retryAt: Long? get() = preferences.getLong(key, 0L).takeIf { it > clock.millis() }

    suspend fun defer(): Long = withContext(NonCancellable + Dispatchers.IO) {
        synchronized(preferences) {
            retryAt ?: run {
                val zone = ZoneId.of("America/Los_Angeles")
                val tomorrow = clock.instant().atZone(zone).toLocalDate().plusDays(1)
                val deadline = tomorrow.atTime(0, 10).atZone(zone).toInstant().toEpochMilli()
                preferences.edit(commit = true) { putLong(key, deadline) }
                deadline
            }
        }
    }

    suspend fun retryNow(deadline: Long) = withContext(Dispatchers.IO) {
        synchronized(preferences) {
            if (retryAt == deadline) preferences.edit(commit = true) { remove(key) }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observe(): Flow<Long?> = callbackFlow<Long?> {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, changed ->
            if (changed == null || changed == key) trySend(retryAt)
        }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        trySend(retryAt)
        awaitClose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }.conflate().flatMapLatest { deadline ->
        flow<Long?> {
            if (deadline != null) {
                emit(deadline)
                while (retryAt == deadline) delay((deadline - clock.millis()).coerceAtLeast(1L))
            }
            emit(null)
        }
    }.distinctUntilChanged()
}
