package io.github.keelmatrix.keelcent.cloud

import android.app.Activity
import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.compose.runtime.*
import androidx.core.content.edit
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.work.*
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreSettings
import com.google.firebase.firestore.MemoryCacheSettings
import io.github.keelmatrix.keelcent.BuildConfig
import io.github.keelmatrix.keelcent.data.Profile
import io.github.keelmatrix.keelcent.interfacePreferences
import io.github.keelmatrix.keelcent.storage.*
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.*

private val firestore by lazy {
    FirebaseFirestore.getInstance().apply {
        firestoreSettings = FirebaseFirestoreSettings.Builder()
            .setLocalCacheSettings(MemoryCacheSettings.newBuilder().build()).build()
    }
}

private fun Context.paused(uid: String) = interfacePreferences.getBoolean("paused-$uid", false)
private fun Context.online(): Boolean {
    val net = getSystemService(ConnectivityManager::class.java)
    return net.getNetworkCapabilities(net.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
}

/** A validated default route is a retry signal, not proof that a cloud request succeeded. */
private fun Context.connectivity() = callbackFlow<Boolean> {
    val net = getSystemService(ConnectivityManager::class.java)
    val listener = object : ConnectivityManager.NetworkCallback() {
        private var route: Network? = null
        override fun onAvailable(network: Network) { route = network }
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
            if (network == route) trySend(capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED))
        }
        override fun onLost(network: Network) {
            if (network == route) {
                route = null
                trySend(false)
            }
        }
    }
    net.registerDefaultNetworkCallback(listener)
    trySend(online())
    awaitClose { net.unregisterNetworkCallback(listener) }
}.conflate().distinctUntilChanged()

/** Wake for pending edits, staged downloads or quota recovery before discovery completes. */
class LedgerWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val uid = inputData.getString("uid") ?: return Result.success()
        if (!BuildConfig.CLOUD_CONFIGURED) return Result.success()
        val auth = FirebaseAuth.getInstance()
        val capacity = SyncCapacity(applicationContext.interfacePreferences)
        fun signedIn() = auth.currentUser?.uid == uid && !applicationContext.paused(uid)
        fun active() = signedIn() && capacity.retryAt == null
        if (!signedIn()) return Result.success()
        val retryAt = inputData.getLong(RETRY_AT, 0)
        capacity.retryAt?.let { deadline ->
            if (retryAt == deadline) return Result.retry() // wall clock changed since enqueueing
            schedule(applicationContext, uid)
            return Result.success()
        }
        val db = KeelDatabase.instance(applicationContext)
        return try {
            val group = SyncGroup(applicationContext, db, uid, FirestoreRemote(firestore, auth, uid), ::active)
            // A quota refusal can precede discovery. Such a retry has no Room cursor yet.
            if (retryAt != 0L || group.hasWork()) {
                group.reconcile(group.heads())
            }
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (failure: Exception) {
            if (failure.isQuotaFailure()) {
                capacity.defer()
                if (signedIn()) schedule(applicationContext, uid)
                Result.success()
            } else if (failure.awaitingSource()) Result.success() else Result.retry()
        }
    }

    companion object {
        private const val RETRY_AT = "retryAt"

        fun schedule(context: Context, uid: String) {
            if (context.paused(uid)) return
            val deadline = SyncCapacity(context.interfacePreferences).retryAt
            val delay = deadline?.let { (it - System.currentTimeMillis()).coerceAtLeast(0) } ?: 45_000L
            val work = OneTimeWorkRequestBuilder<LedgerWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setInitialDelay(delay, TimeUnit.MILLISECONDS)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
                .setInputData(workDataOf("uid" to uid, RETRY_AT to (deadline ?: 0L))).build()
            // Enqueue a separate deadline wakeup before an exhausted worker returns.
            val key = if (deadline == null) "ledger-$uid" else "ledger-$uid-$deadline"
            WorkManager.getInstance(context).enqueueUniqueWork(key, ExistingWorkPolicy.KEEP, work)
        }
    }
}

class CloudSession(
    private val app: Application, private val db: KeelDatabase, private val scope: CoroutineScope,
    private val onSession: (String?) -> Unit,
    private val remoteFor: (FirebaseAuth, String) -> Remote = { firebase, owner ->
        FirestoreRemote(firestore, firebase, owner)
    },
    private val scheduleRetry: (Context, String) -> Unit = { context, owner ->
        LedgerWorker.schedule(context, owner)
    }
) {
    private val auth = if (BuildConfig.CLOUD_CONFIGURED) CloudAuth() else null
    private val capacity = SyncCapacity(app.interfacePreferences)
    var status by mutableStateOf(CloudStatus(enabled = auth != null))
        private set
    private var changes: Job? = null
    private var uid: String? = null
    private var engine: SyncGroup? = null
    val sharing get() = engine?.sharing?.takeIf { status.retryAt == null && capacity.retryAt == null }
    @Volatile private var requests = Channel<Boolean>(Channel.CONFLATED)

    init {
        if (auth == null) onSession(null)
        else scope.launch { auth.user.collect { user -> start(user) } }
    }

    private fun start(user: FirebaseUser?) {
        changes?.cancel()
        requests.close()
        requests = Channel(Channel.CONFLATED)
        engine = null
        uid = user?.uid
        onSession(uid)
        status = CloudStatus(uid = uid, email = user?.email, paused = user != null && app.paused(user.uid),
            retryAt = user?.let { capacity.retryAt })
        if (user == null) return
        val owner = user.uid
        val firebase = FirebaseAuth.getInstance()
        val remote = remoteFor(firebase, owner)
        val channel = requests
        fun signedIn() = firebase.currentUser?.uid == owner && requests === channel
        val sync = SyncGroup(app, db, owner, remote, { signedIn() && capacity.retryAt == null }, ::signedIn)
        engine = sync
        changes = scope.launch {
            var latest: Map<String, Head>? = null
            launch {
                var scheduled = emptyMap<String, Long>()
                sync.checkpoints.distinctUntilChanged().collect { states ->
                    val pending = states.pendingRevisions()
                    status = status.copy(linked = states.map { it.binding.profileId }.toSet(), pending = pending.size,
                        conflicts = status.conflicts.filter { c -> states.any { it.binding.profileId == c.profileId } },
                        storedConflicts = states.count { it.binding.conflictAt != null },
                        lastSuccess = states.mapNotNull { it.binding.successAt }.maxOrNull() ?: status.lastSuccess)
                    // Attempts and intermediate acknowledgements change the binding but
                    // not the local edit. A failed request keeps its exponential backoff.
                    if (!status.paused && capacity.retryAt == null &&
                        pending.any { (id, revision) -> scheduled[id] != revision }) {
                        scheduleRetry(app, owner)
                        if (latest != null) channel.trySend(false)
                    }
                    scheduled = pending
                }
            }
            launch {
                sync.progress.collect { progress ->
                    if (progress != null && status.download == null && !status.paused && capacity.retryAt == null)
                        scheduleRetry(app, owner)
                    status = status.copy(download = progress)
                }
            }
            val enabled = MutableStateFlow(!status.paused && capacity.retryAt == null)
            launch {
                capacity.observe().collect { deadline ->
                    enabled.value = deadline == null && !status.paused
                    status = status.copy(retryAt = deadline, failed = false,
                        syncing = deadline == null && status.syncing)
                    if (deadline != null) {
                        latest = null
                        if (!status.paused) scheduleRetry(app, owner)
                    }
                }
            }
            launch {
                flow<Map<String, Head>> {
                    // Opening the app or losing a listener must not bypass a persisted delay.
                    if (capacity.retryAt != null) capacity.observe().first { it == null }
                    emitAll(sync.watch(enabled) { capacity.defer() })
                }.retryWhen { failure, attempt ->
                    latest = null
                    if (failure.isQuotaFailure()) capacity.defer()
                    else {
                        status = status.copy(failed = true, offline = !app.online())
                        delay(backoff(attempt))
                    }
                    true
                }.collect {
                    latest = it
                    if (!status.paused) channel.trySend(false)
                }
            }
            launch {
                app.connectivity().retryWhen { failure, attempt ->
                    if (failure !is RuntimeException) return@retryWhen false
                    delay(backoff(attempt))
                    true
                }.collect { connected ->
                    val reconnect = connected && status.offline
                    status = status.copy(offline = !connected)
                    if (reconnect && !status.paused && latest != null) channel.trySend(true)
                }
            }
            var retry: Job? = null
            var errors = 0L
            var adminChecked = false
            // The server-confirmed listener snapshot is the initial discovery. Don't issue
            // a second owners + membership + shared headers scan on every process start.
            for (manual in channel) {
                if (capacity.retryAt != null || !manual && (status.paused || latest == null)) continue
                retry?.cancel()
                status = status.copy(syncing = true, waitingForSource = false)
                try {
                    if (!adminChecked || manual) {
                        val allowed = remote.admin()
                        val canCreate = allowed || if (remote is FirestoreRemote)
                            remote.sharing.delegated(checkNotNull(user.email)) else remote.canCreate()
                        ensureActive()
                        status = status.copy(admin = allowed, canCreate = canCreate)
                        adminChecked = true
                    }
                    val heads = if (manual || latest == null) sync.heads() else checkNotNull(latest)
                    if (latest == null) latest = heads
                    val conflicts = withContext(Dispatchers.Default) { sync.reconcile(heads) }
                    ensureActive()
                    status = status.copy(failed = false, syncing = false, offline = !app.online(), conflicts = conflicts,
                        lastSuccess = if (conflicts.isEmpty()) System.currentTimeMillis() else status.lastSuccess)
                    errors = 0
                } catch (e: CancellationException) {
                    throw e
                } catch (failure: Exception) {
                    ensureActive()
                    if (failure.isQuotaFailure()) capacity.defer()
                    ensureActive()
                    if (failure.awaitingSource()) {
                        // The header listener wakes us when the source finishes. Polling cannot help.
                        status = status.copy(syncing = false, failed = false, waitingForSource = true,
                            conflicts = (failure as? PartialSync)?.conflicts ?: status.conflicts)
                        continue
                    }
                    if (capacity.retryAt != null) {
                        status = status.copy(syncing = false, failed = false, retryAt = capacity.retryAt,
                            conflicts = (failure as? PartialSync)?.conflicts ?: status.conflicts)
                        continue
                    }
                    status = status.copy(syncing = false, failed = true, offline = !app.online(),
                        conflicts = (failure as? PartialSync)?.conflicts ?: status.conflicts)
                    latest = null
                    if (!status.paused) retry = launch { delay(backoff(errors++)); channel.trySend(true) }
                }
            }
        }
    }

    private fun backoff(attempt: Long) = (5000L shl attempt.coerceAtMost(6).toInt()).coerceAtMost(300000)
    fun manual() { requests.trySend(true) }

    /** Only the explicit user retry control may end a cooldown early. */
    fun retryCapacity() {
        val deadline = status.retryAt ?: return
        val channel = requests
        scope.launch {
            capacity.retryNow(deadline)
            if (requests === channel && status.paused) channel.trySend(true)
        }
    }

    fun pause(paused: Boolean) {
        val user = auth?.user?.value ?: return
        if (user.uid != uid) return
        app.interfacePreferences.edit { putBoolean("paused-${user.uid}", paused) }
        val old = status
        start(user)
        status = old.copy(paused = paused, syncing = false)
    }

    private suspend fun cloudAction(action: suspend () -> Unit) {
        check(capacity.retryAt == null)
        try {
            action()
        } catch (failure: Exception) {
            if (failure.isQuotaFailure()) capacity.defer()
            throw failure
        }
    }

    suspend fun associate(profile: Profile) {
        require(status.canCreate)
        cloudAction { checkNotNull(engine).link(profile) }
        manual()
    }

    suspend fun resolve(conflict: Conflict, keepLocal: Boolean) {
        val current = checkNotNull(engine)
        cloudAction { withContext(Dispatchers.Default) { current.resolve(conflict, keepLocal) } }
        if (current !== engine) return
        status = status.copy(conflicts = status.conflicts - conflict)
        manual()
    }

    fun login(activity: Activity?) {
        val client = auth ?: return
        if (status.signingIn) return
        scope.launch {
            status = status.copy(signingIn = true, loginFailed = false, noAccount = false)
            try {
                if (activity == null) client.signOut(app) else client.signIn(activity)
            } catch (e: CancellationException) {
                throw e
            } catch (_: NoGoogleAccount) {
                status = status.copy(loginFailed = true, noAccount = true)
            } catch (_: GetCredentialCancellationException) {
                // Closing the chooser intentionally leaves the existing session untouched.
            } catch (_: Exception) {
                status = status.copy(loginFailed = true)
            } finally {
                status = status.copy(signingIn = false)
            }
        }
    }

    fun close() {
        changes?.cancel()
        auth?.close()
    }
}
