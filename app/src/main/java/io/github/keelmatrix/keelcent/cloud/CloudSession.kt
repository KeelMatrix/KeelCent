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

/** The durable work is the Room revision gap. A worker supplies a network-constrained wakeup. */
class LedgerWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val uid = inputData.getString("uid") ?: return Result.success()
        if (!BuildConfig.CLOUD_CONFIGURED) return Result.success()
        val auth = FirebaseAuth.getInstance()
        fun active() = auth.currentUser?.uid == uid && !applicationContext.paused(uid)
        if (!active()) return Result.success()
        val db = KeelDatabase.instance(applicationContext)
        return try {
            val group = SyncGroup(applicationContext, db, uid, FirestoreRemote(firestore, auth, uid), ::active)
            if (group.checkpoints.first().any { it.revision != it.binding.acknowledged }) {
                group.reconcile(group.heads())
            }
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            Result.retry()
        }
    }

    companion object {
        fun schedule(context: Context, uid: String) {
            val work = OneTimeWorkRequestBuilder<LedgerWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setInitialDelay(45, TimeUnit.SECONDS)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
                .setInputData(workDataOf("uid" to uid)).build()
            WorkManager.getInstance(context).enqueueUniqueWork("ledger-$uid", ExistingWorkPolicy.KEEP, work)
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
    var status by mutableStateOf(CloudStatus(enabled = auth != null))
        private set
    private var changes: Job? = null
    private var uid: String? = null
    private var engine: SyncGroup? = null
    val sharing get() = engine?.sharing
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
        status = CloudStatus(uid = uid, email = user?.email, paused = user != null && app.paused(user.uid))
        if (user == null) return
        val owner = user.uid
        val firebase = FirebaseAuth.getInstance()
        val remote = remoteFor(firebase, owner)
        val channel = requests
        val sync = SyncGroup(app, db, owner, remote) { firebase.currentUser?.uid == owner && requests === channel }
        engine = sync
        changes = scope.launch {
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
                    if (!status.paused && pending.any { (id, revision) -> scheduled[id] != revision }) {
                        scheduleRetry(app, owner)
                        channel.trySend(false)
                    }
                    scheduled = pending
                }
            }
            var latest: Map<String, Head>? = null
            launch {
                sync.watch(status.paused).retryWhen { _, attempt ->
                    status = status.copy(failed = true, offline = !app.online())
                    delay(backoff(attempt))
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
                    if (reconnect && !status.paused) channel.trySend(true)
                }
            }
            var retry: Job? = null
            var errors = 0L
            var adminChecked = false
            if (!status.paused) channel.trySend(true)
            for (manual in channel) {
                if (status.paused && !manual) continue
                retry?.cancel()
                status = status.copy(syncing = true)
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
                    val conflicts = withContext(Dispatchers.Default) { sync.reconcile(heads) }
                    ensureActive()
                    status = status.copy(failed = false, syncing = false, offline = !app.online(), conflicts = conflicts,
                        lastSuccess = if (conflicts.isEmpty()) System.currentTimeMillis() else status.lastSuccess)
                    errors = 0
                } catch (e: CancellationException) {
                    throw e
                } catch (failure: Exception) {
                    ensureActive()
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

    fun pause(paused: Boolean) {
        val user = auth?.user?.value ?: return
        app.interfacePreferences.edit { putBoolean("paused-${user.uid}", paused) }
        val old = status
        start(user)
        status = old.copy(paused = paused, syncing = false)
    }

    suspend fun associate(profile: Profile) {
        require(status.canCreate)
        checkNotNull(engine).link(profile)
        manual()
    }

    suspend fun resolve(conflict: Conflict, keepLocal: Boolean) {
        val current = checkNotNull(engine)
        withContext(Dispatchers.Default) { current.resolve(conflict, keepLocal) }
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
