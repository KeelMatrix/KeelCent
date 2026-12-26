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
import io.github.keelmatrix.keelcent.storage.KeelDatabase
import io.github.keelmatrix.keelcent.storage.LedgerStore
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

data class UiPreferences(
    val appearance: Appearance,
    val language: Language,
    val masked: Boolean,
    val defaultUnit: MoneyUnit
)

class KeelViewModel(application: Application) : AndroidViewModel(application) {
    private val prefs = application.interfacePreferences
    private val db = KeelDatabase.instance(application)
    private lateinit var repository: LedgerStore
    val deviceProfiles = LedgerStore(db).profiles
    private var observation: Job? = null
    private var sessionUid: String? = null
    var sessionKey by mutableIntStateOf(0)
        private set

    var today by mutableStateOf(LocalDate.now())
        private set
    var preferences by mutableStateOf(
        UiPreferences(
            Appearance.valueOf(prefs.getString("appearance", "SYSTEM")!!),
            prefs.savedLanguage, prefs.getBoolean("masked", false),
            MoneyUnit.valueOf(prefs.getString("defaultCurrency", "USD")!!)
        )
    )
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
    fun signIn(activity: Activity) = session.login(activity)
    fun signOut() = session.login(null)
    fun pauseSync(paused: Boolean) = session.pause(paused)
    fun manualSync() = session.manual()
    fun claim(profile: Profile) = write {
        val owner = sessionKey
        repository.claim(profile)
        if (owner == sessionKey) select(profile.id)
    }
    fun link(profile: Profile) = write { session.associate(profile) }
    fun resolve(conflict: Conflict, keepLocal: Boolean) = write { session.resolve(conflict, keepLocal) }

    private fun observe(uid: String?, force: Boolean = false) {
        if (!force && observation != null && sessionUid == uid) return
        observation?.cancel()
        sessionUid = uid
        sessionKey++
        loading = true
        failed = false
        profiles = emptyList()
        selected = prefs.getString(selectionKey(), null)
        repository = LedgerStore(db, uid)
        observation = viewModelScope.launch {
            repository.profiles.catch {
                failed = true
                loading = false
            }.collect {
                profiles = it
                loading = false
            }
        }
    }

    private fun selectionKey() = sessionUid?.let { "profile-$it" } ?: "activeProfile"
    override fun onCleared() { session.close() }
    fun dismissError() { error = false }
    fun reload() { observe(sessionUid, true) }
    fun refreshDate() { today = LocalDate.now() }

    fun prefer(next: UiPreferences) {
        preferences = next
        prefs.edit {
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
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error = true
            } finally {
                busy = false
            }
        }
    }

    // Wait for the committed revision before accepting another edit from this UI.
    private fun change(change: Change, profile: Profile = active, done: () -> Unit = {}) = write {
        val owner = sessionKey
        repository.change(profile, change)
        snapshotFlow { sessionKey != owner || failed || profiles.any { it.id == profile.id && it.revision > profile.revision } }
            .first { it }
        if (sessionKey == owner && !failed) done()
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
    fun save(entry: Entry, done: () -> Unit) = change(Change.Save(entry), done = done)
    fun trash(entry: Entry, deleted: Boolean) = change(Change.Trash(entry, deleted))
}
