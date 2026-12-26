package io.github.keelmatrix.keelcent

import android.app.Application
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
    private val repository: LedgerRepository = LedgerStore(KeelDatabase.instance(application))
    private val retry = MutableStateFlow(0)
    private val snapshots = retry.transform {
        emitAll(repository.profiles.map { Result.success(it) }.catch { emit(Result.failure(it)) })
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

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

    init {
        viewModelScope.launch {
            snapshots.filterNotNull().collect { result ->
                failed = result.isFailure
                result.onSuccess { profiles = it }
                loading = false
            }
        }
    }

    fun dismissError() { error = false }
    fun reload() { loading = true; retry.value++ }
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
        prefs.edit { putString("activeProfile", id) }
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
        repository.change(profile, change)
        snapshots.filterNotNull().first { result ->
            result.getOrThrow().any { it.id == profile.id && it.revision > profile.revision }
        }
        done()
    }

    fun create(name: String, unit: MoneyUnit, account: String, opening: Long, accountUnit: MoneyUnit) = write {
        val id = repository.create(name, unit, account, opening, accountUnit)
        select(id)
        snapshots.filterNotNull().first { result -> result.getOrThrow().any { it.id == id } }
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
