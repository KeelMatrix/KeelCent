package io.github.keelmatrix.keelcent

import android.app.Application
import android.app.Activity
import io.github.keelmatrix.keelcent.cloud.*
import kotlinx.coroutines.Job
import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.*
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.keelmatrix.keelcent.data.*
import io.github.keelmatrix.keelcent.rates.RateRepository
import io.github.keelmatrix.keelcent.rates.RateWorker
import io.github.keelmatrix.keelcent.storage.KeelDatabase
import io.github.keelmatrix.keelcent.storage.LedgerStore
import io.github.keelmatrix.keelcent.storage.LedgerEvent
import io.github.keelmatrix.keelcent.portability.*
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

enum class Appearance { SYSTEM, LIGHT, DARK }
enum class Language { SYSTEM, ENGLISH, RUSSIAN }

internal val Context.interfacePreferences: SharedPreferences
    get() = getSharedPreferences("interface", Context.MODE_PRIVATE)

internal val SharedPreferences.savedLanguage: Language
    get() = Language.valueOf(getString("language", Language.SYSTEM.name)!!)

internal fun Context.personalPreferences(uid: String?) =
    if (uid == null) interfacePreferences else getSharedPreferences("interface-$uid", Context.MODE_PRIVATE)

data class UiPreferences(
    val appearance: Appearance,
    val language: Language,
    val masked: Boolean,
    val defaultUnit: MoneyUnit
)

internal enum class WriteObservation { WAITING, VISIBLE, ACCESS_LOST }

// The observer may skip intermediate revisions, including the last revision before revocation.
internal fun Profile.observeWrite(profiles: List<Profile>): WriteObservation {
    val updated = profiles.firstOrNull { it.id == id && it.viewerKey == viewerKey && it.ownerUid == ownerUid }
    return when {
        updated == null || Right.VIEW !in updated.rights -> WriteObservation.ACCESS_LOST
        updated.revision > revision -> WriteObservation.VISIBLE
        else -> WriteObservation.WAITING
    }
}

class KeelViewModel(application: Application) : AndroidViewModel(application) {
    private val prefs = application.interfacePreferences
    private val db = KeelDatabase.instance(application)
    private lateinit var repository: LedgerStore
    private var shared: LedgerStore? = null
    val deviceProfiles = LedgerStore(db).profiles
    private var observation: Job? = null
    @Volatile private var sessionUid: String? = null
    private var occurrenceJob: Job? = null
    private var pricingJob: Job? = null
    @Volatile private var fileToken: Any? = null
    internal var files by mutableStateOf<DataFiles?>(null)
        private set
    var sessionKey by mutableIntStateOf(0)
        private set

    var today by mutableStateOf(LocalDate.now())
        private set
    private fun loadPreferences(source: SharedPreferences) = UiPreferences(
        Appearance.valueOf(source.getString("appearance", "SYSTEM")!!),
        source.savedLanguage, source.getBoolean("masked", false),
        MoneyUnit.valueOf(source.getString("defaultCurrency", "USD")!!)
    )
    var preferences by mutableStateOf(loadPreferences(prefs))
        private set
    var profiles by mutableStateOf(emptyList<Profile>())
        private set
    private var selected by mutableStateOf(prefs.getString("activeProfile", null))
    val current get() = profiles.firstOrNull { it.id == selected && !it.deleted }
        ?: profiles.firstOrNull { !it.deleted }
    val active get() = checkNotNull(current)

    var loading by mutableStateOf(true)
        private set
    var failed by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf(false)
        private set

    private val session = CloudSession(application, db, viewModelScope, ::observe)
    val cloud get() = session.status
    val sharing get() = session.sharing

    suspend fun left(owner: String, profile: String) {
        val uid = requireNotNull(sessionUid)
        KeelDatabase.shared(getApplication(), uid).sync().block(uid, owner, profile)
        manualSync()
    }

    fun history(profile: Profile, entry: Entry): Flow<List<LedgerEvent>> {
        val uid = sessionUid
        val source = if (profile.ownerUid == null) db else KeelDatabase.shared(getApplication(), requireNotNull(uid))
        return source.journal().history(profile.id, entry.id).map { rows ->
            if (uid == sessionUid && profiles.any { it.id == profile.id && it.ownerUid == profile.ownerUid }) rows
            else emptyList()
        }
    }
    fun signIn(activity: Activity) = session.login(activity)
    fun signOut() = session.login(null)
    fun pauseSync(paused: Boolean) = session.pause(paused)
    fun manualSync() = session.manual()
    fun retryCapacity() = session.retryCapacity()
    fun claim(profile: Profile) = write {
        val owner = sessionKey
        repository.claim(profile)
        if (owner == sessionKey) select(profile.id)
    }
    fun link(profile: Profile) = write { session.associate(profile) }
    fun resolve(conflict: Conflict, keepLocal: Boolean) = write { session.resolve(conflict, keepLocal) }

    internal fun openFiles(initial: HistoryFilter? = null, restore: Boolean = false) {
        if (files != null || loading || failed) return
        val uid = sessionUid
        val app = getApplication<Application>()
        val token = Any()
        fileToken = token
        val auth = if (BuildConfig.CLOUD_CONFIGURED)
            com.google.firebase.auth.FirebaseAuth.getInstance() else null
        val activeSession = { fileToken === token && sessionUid == uid && auth?.currentUser?.uid == uid }
        val profile = if (restore) null else current
        val writer = profile?.let { p ->
            val source = if (p.ownerUid == null) db else KeelDatabase.shared(app, requireNotNull(uid))
            PortableStore(source, uid, p, {
                activeSession() && current?.let { viewed ->
                    viewed.id == p.id && viewed.ownerUid == p.ownerUid && viewed.mayExport()
                } == true
            }) { binding ->
                sharing?.exportAllowed(checkNotNull(binding.sharedOwner), p.id, binding.grantVersion, binding.generation)
                    ?: false
            }
        }
        files = DataFiles(profile, initial, viewModelScope, DocumentIO(app.contentResolver, app.cacheDir),
            writer, RestoreStore(db, uid), activeSession, ::select) { profiles.map { it.name.en } }
    }

    internal fun closeFiles() {
        fileToken = null
        files?.close()
        files = null
    }

    private fun observe(uid: String?, force: Boolean = false) {
        if (!force && observation != null && sessionUid == uid) return
        closeFiles()
        observation?.cancel()
        pricingJob?.cancel()
        occurrenceJob?.cancel()
        sessionUid = uid
        sessionKey++
        error = false
        loading = true
        failed = false
        profiles = emptyList()
        selected = prefs.getString(selectionKey(), null)
        val app = getApplication<Application>()
        val personal = app.personalPreferences(uid)
        prefs.edit { putString("activeIdentity", uid) }
        io.github.keelmatrix.keelcent.rates.RateWorker.schedule(app)
        io.github.keelmatrix.keelcent.storage.RecurringWorker.schedule(app)
        if (uid != null && !personal.contains("appearance") && !prefs.contains("migratedInterface")) {
            prefs.edit { putBoolean("migratedInterface", true) }
            prefer(loadPreferences(prefs))
        } else preferences = loadPreferences(personal)
        val email = if (uid != null && BuildConfig.CLOUD_CONFIGURED)
            com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.email.orEmpty() else ""
        repository = LedgerStore(db, uid, email)
        val memberStore = uid?.let { LedgerStore(KeelDatabase.shared(app, it), it, email) }
        shared = memberStore
        val visible = if (memberStore == null) repository.profiles
            else combine(repository.profiles, memberStore.profiles) { own, joined ->
                own + joined.filter { member -> own.none { it.id == member.id } }
            }
        observation = viewModelScope.launch {
            visible.catch {
                failed = true
                loading = false
            }.collect {
                profiles = it
                loading = false
                reconcileSchedules()
                reconcileRates()
            }
        }
    }

    private fun selectionKey() = sessionUid?.let { "profile-$it" } ?: "activeProfile"
    override fun onCleared() { session.close() }
    fun dismissError() { error = false }
    fun reload() { observe(sessionUid, true) }
    fun refreshDate() {
        today = LocalDate.now()
        reconcileSchedules()
        reconcileRates()
    }

    internal fun reconcileRates() {
        if (loading || failed || pricingJob?.isActive == true) return
        val app = getApplication<Application>()
        val stores = listOfNotNull(repository, shared)
        pricingJob = viewModelScope.launch {
            try {
                if (stores.none { it.hasRateRequests() }) return@launch
                RateWorker.pending(app)
                val rates = RateRepository.get(app)
                for (store in stores) {
                    store.completeRates({ !busy && !failed }) { day ->
                        rates.snapshot(day, automatic = RateRepository.enabled(app))
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                RateWorker.pending(app)
            }
        }
    }

    private fun reconcileSchedules() {
        if (loading || failed || profiles.none { it.schedules.isNotEmpty() }) return
        val uid = sessionUid
        val stores = listOfNotNull(repository, shared)
        occurrenceJob?.cancel()
        occurrenceJob = viewModelScope.launch {
            try {
                val now = java.time.Instant.now()
                for (store in stores) store.postDue(now) { sessionUid == uid }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (sessionUid == uid) error = true
            }
        }
    }

    fun prefer(next: UiPreferences) {
        preferences = next
        getApplication<Application>().personalPreferences(sessionUid).edit {
            putString("appearance", next.appearance.name)
            putString("language", next.language.name)
            putString("defaultCurrency", next.defaultUnit.name)
            putBoolean("masked", next.masked)
        }
    }

    fun select(id: String) {
        selected = id
        prefs.edit { putString(selectionKey(), id) }
    }

    private fun write(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        val owner = sessionKey
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (owner == sessionKey) error = true
            } finally {
                busy = false
            }
        }
    }

    // Wait for the committed revision before accepting another edit from this UI.
    internal fun change(change: Change, profile: Profile = active, done: () -> Unit = {}) = write {
        val owner = sessionKey
        val store = if (profile.ownerUid == null) repository else requireNotNull(shared)
        store.change(profile, change)
        val observed = snapshotFlow {
            if (sessionKey != owner || failed) WriteObservation.ACCESS_LOST else profile.observeWrite(profiles)
        }.first { it != WriteObservation.WAITING }
        if (sessionKey == owner && !failed && observed == WriteObservation.VISIBLE) done()
    }

    fun create(name: String, unit: MoneyUnit, account: String, opening: Long, accountUnit: MoneyUnit) = write {
        val owner = sessionKey
        val id = repository.create(name, unit, account, opening, accountUnit)
        if (sessionKey == owner) select(id)
        snapshotFlow { owner != sessionKey || failed || profiles.any { it.id == id } }.first { it }
    }

    fun deleteProfile(profile: Profile, deleted: Boolean) = change(Change.Delete(deleted), profile) {
        if (!deleted) select(profile.id) else current?.let { select(it.id) }
    }
    fun rename(name: String) = change(Change.Rename(name))
    fun currency(unit: MoneyUnit) = change(Change.Currency(unit))
    fun account(id: String?, name: String, opening: Long, unit: MoneyUnit) = change(Change.Wallet(id, name, opening, unit))
    fun archiveAccount(id: String, archived: Boolean) = change(Change.ArchiveWallet(id, archived))
    fun member(id: String?, name: String) = change(Change.Payer(id, name))
    fun archiveMember(id: String, archived: Boolean) = change(Change.ArchivePayer(id, archived))
    fun category(category: Category) = change(Change.Group(category))
    fun favorite(category: Category) = change(Change.Favorite(category))
    fun setBudget(category: Category, amount: Long, unit: MoneyUnit) = change(Change.Budget(category, amount, unit))
    private val personal get() = getApplication<Application>().personalPreferences(sessionUid)
    internal fun totalsPreference(): String? = personal.getString("totals-${active.id}", null)
    internal fun rememberTotals(value: String) {
        val key = "totals-${active.id}"
        personal.edit { putString(key, value) }
    }

    private fun accountKey(unit: MoneyUnit) = "wallet-${active.id}-${unit.name}"
    internal fun preferredAccount(unit: MoneyUnit) = personal.getString(accountKey(unit), null)

    fun save(entry: Entry, done: () -> Unit) {
        val wallet = active.accounts.first { it.id == entry.accountId }
        val key = accountKey(wallet.unit)
        change(Change.Save(entry)) {
            personal.edit { putString(key, wallet.id) }
            done()
        }
    }
    fun trash(entry: Entry, deleted: Boolean) = change(Change.Trash(entry, deleted))
}
