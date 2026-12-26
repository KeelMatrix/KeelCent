package io.github.keelmatrix.keelcent.ui

import android.content.res.Configuration
import io.github.keelmatrix.keelcent.R
import io.github.keelmatrix.keelcent.cloud.Fields
import io.github.keelmatrix.keelcent.data.*
import io.github.keelmatrix.keelcent.storage.LedgerEvent
import io.github.keelmatrix.keelcent.storage.json
import java.util.Locale
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EntryHistoryTest {
    private val profile = Finance.create("Fixture", MoneyUnit.USD, "Card", 0)
    private val row: Fields = mapOf(
        "currency" to "EUR", "scale" to 2L, "amount" to 625L, "kind" to "EXPENSE",
        "categoryId" to profile.categories.first().id, "payerId" to profile.members.single().id,
        "accountId" to profile.accounts.single().id, "toAccountId" to null, "localDay" to 20_000L,
        "nanoOfDay" to 0L, "zone" to "Europe/Berlin", "note" to "Client lunch",
        "quotes" to "USD:2:750:1.2", "revision" to 1L, "deletedAt" to null
    )

    private fun summary(before: Fields?, after: Fields, locale: Locale = Locale.US): EventSummary {
        val app = RuntimeEnvironment.getApplication()
        val config = Configuration(app.resources.configuration).apply { setLocale(locale) }
        val event = LedgerEvent("event", profile.id, "item", "actor", "", 1L, before?.json(), after.json(), 1L)
        return describeChange(event, profile, app.createConfigurationContext(config), locale)
    }

    @Test
    fun localizedCreationResolvesReferencesAndManualQuotes() {
        val created = summary(null, row, Locale.forLanguageTag("ru"))
        assertEquals(R.string.jh_created, created.action)
        assertTrue(created.changes.all { it.before == null })
        val fields = created.changes.associate { it.title to it.after }
        assertEquals("Продукты", fields[R.string.category])
        assertEquals("Я", fields[R.string.add_member])
        assertEquals("Card", fields[R.string.account])
        assertTrue(fields.getValue(R.string.jh_quotes).contains("1 EUR = 1,2 USD"))
    }

    @Test
    fun changingPrecisionAndRemovingFieldsKeepsBeforeValues() {
        val edited = summary(row, row + mapOf(
            "currency" to "KWD", "scale" to 3L, "note" to "", "quotes" to "",
            "revision" to 2L, "updatedBy" to "hidden"
        ))
        assertEquals(R.string.jh_edited, edited.action)
        val fields = edited.changes.associateBy { it.title }
        assertEquals(setOf(R.string.jh_value, R.string.note, R.string.jh_quotes), fields.keys)
        assertTrue(fields.getValue(R.string.jh_value).before!!.contains("6.25"))
        assertTrue(fields.getValue(R.string.jh_value).after.contains("0.625"))
        assertEquals("Client lunch", fields.getValue(R.string.note).before)
        assertEquals("None", fields.getValue(R.string.note).after)
    }

    @Test
    fun trashAndRestoreAreOppositeStatusTransitions() {
        val deleted = row + ("deletedAt" to 1234L)
        val removal = summary(row, deleted)
        val recovery = summary(deleted, row)
        assertEquals(R.string.jh_deleted, removal.action)
        assertEquals(R.string.jh_restored, recovery.action)
        assertEquals(R.string.jh_state, removal.changes.single().title)
        assertEquals(removal.changes.single().before, recovery.changes.single().after)
        assertEquals(removal.changes.single().after, recovery.changes.single().before)
    }
}
