package io.github.keelmatrix.keelcent

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import io.github.keelmatrix.keelcent.data.*
import java.time.LocalDate

enum class Appearance { SYSTEM, LIGHT, DARK }
enum class Language { SYSTEM, ENGLISH, RUSSIAN }

internal val Context.interfacePreferences: SharedPreferences
    get() = getSharedPreferences("interface", Context.MODE_PRIVATE)

internal val SharedPreferences.savedLanguage: Language
    get() = Language.valueOf(getString("language", Language.SYSTEM.name)!!)

data class UiPreferences(
    val appearance: Appearance,
    val language: Language,
    val favorites: List<Category>,
    val masked: Boolean
)

private val defaultFavorites = listOf(
    Category.GROCERIES, Category.DINING, Category.TRANSPORT, Category.SHOPPING, Category.SALARY
)

class KeelViewModel(application: Application) : AndroidViewModel(application) {
    private val prefs = application.interfacePreferences
    var today by mutableStateOf(LocalDate.now())
        private set

    // At the sample rate one tiyn is the smallest representable amount in either currency.
    private val repository = SampleRepository(today, storeInTiyn = true)
    private val originalIds = repository.initialUnits.keys
    private val units = repository.initialUnits.mapValues { (id, initial) ->
        MoneyUnit.valueOf(prefs.getString("unit_$id", initial.name)!!)
    }.toMutableMap()

    var preferences by mutableStateOf(
        UiPreferences(
            Appearance.valueOf(prefs.getString("appearance", "SYSTEM")!!),
            prefs.savedLanguage,
            prefs.getString("favorites", null)?.split(',')?.filter(String::isNotBlank)
                ?.map(Category::valueOf) ?: defaultFavorites,
            prefs.getBoolean("masked", false)
        )
    )
        private set

    var profiles by mutableStateOf(project())
        private set
    var selected by mutableIntStateOf(prefs.getInt("profile", 1).takeIf { it in originalIds } ?: 1)
        private set
    val active get() = profiles.first { it.id == selected }
    private val stored get() = repository.profiles.first { it.id == selected }

    private fun project() = repository.profiles.map { it.displayedIn(units.getValue(it.id)) }

    fun refreshDate() { today = LocalDate.now() }

    fun prefer(next: UiPreferences) {
        preferences = next
        prefs.edit {
            putString("appearance", next.appearance.name)
            putString("language", next.language.name)
            putString("favorites", next.favorites.joinToString(",") { it.name })
            putBoolean("masked", next.masked)
        }
    }

    fun select(id: Int) {
        selected = id
        prefs.edit { putInt("profile", if (id in originalIds) id else 1) }
    }

    fun currency(unit: MoneyUnit) {
        units[selected] = unit
        if (selected in originalIds) prefs.edit { putString("unit_$selected", unit.name) }
        profiles = project()
    }

    private fun store(profile: Profile) {
        repository.update(profile)
        profiles = project()
    }

    private fun native(amount: Long) = convert(amount, active.unit, stored.unit)

    fun add(entry: Entry) {
        store(stored.withEntry(entry.copy(id = stored.nextEntryId, amount = native(entry.amount))))
    }

    fun setBudget(category: Category, amount: Long) {
        store(stored.copy(budgets = stored.budgets + (category to native(amount))))
    }

    fun rename(name: String) = store(stored.copy(name = LocalName(name)))

    fun create(name: String) {
        val id = profiles.maxOf { it.id } + 1
        units[id] = active.unit
        store(Profile(id, LocalName(name), MoneyUnit.KZT,
            listOf(Account(1, LocalName("Everyday", "Основной"), 0), Account(2, LocalName("Cash", "Наличные"), 0)),
            listOf(Member(1, LocalName("Me", "Я"))), emptyMap(), emptyList()))
        select(id)
    }

    fun account(id: Int?, name: String, opening: Long) {
        val accounts = stored.accounts
        val next = if (id == null) {
            accounts + Account(accounts.maxOf { it.id } + 1, LocalName(name), native(opening))
        } else {
            accounts.map { if (it.id == id) it.copy(name = LocalName(name)) else it }
        }
        store(stored.copy(accounts = next))
    }
}
