package io.github.keelmatrix.keelcent.ui

import io.github.keelmatrix.keelcent.data.*
import io.github.keelmatrix.keelcent.data.MoneyUnit.Companion.KZT
import io.github.keelmatrix.keelcent.data.MoneyUnit.Companion.USD
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class EntryAccountTest {
    private val base = Finance.create("QA", KZT, "Card", 0L)
    private val card = base.accounts.single().copy(id = "a")
    private val cash = card.copy(id = "b", name = LocalName("Cash"))
    private val dollar = card.copy(id = "c", name = LocalName("Dollar"), unit = USD)
    private val profile = base.copy(accounts = listOf(dollar, cash, card))

    private fun payment(account: Account, day: Int) = Entry(
        "payment-$day", Kind.EXPENSE, 100L, base.categories.first(), account.id, null,
        base.members.single().id, LocalDate.of(2026, 1, day), LocalName(""), unit = account.unit
    )

    @Test fun matchingWalletIsStableAcrossDifferentInsertionOrders() {
        assertEquals(card.id, profile.defaultEntryAccountId())
        assertEquals(card.id, profile.copy(accounts = profile.accounts.reversed()).defaultEntryAccountId())
    }

    @Test fun preferMostRecentMatchingSourceEvenAfterForeignSpending() {
        val recent = profile.copy(entries = listOf(payment(dollar, 3), payment(cash, 2), payment(card, 1)))
        assertEquals(cash.id, recent.defaultEntryAccountId())
        assertEquals(dollar.id, recent.copy(unit = USD).defaultEntryAccountId())
        assertEquals(card.id, recent.copy(accounts = listOf(cash.copy(archived = true), dollar, card))
            .defaultEntryAccountId())
    }

    @Test fun personalMatchingSourceIgnoresOtherMembersAndArchives() {
        val shared = profile.copy(entries = listOf(payment(cash, 2), payment(card, 1)),
            recordedHere = setOf("payment-1"))
        assertEquals(card.id, shared.defaultEntryAccountId(KZT))
        assertEquals(cash.id, shared.defaultEntryAccountId(KZT, cash.id))
        assertEquals(dollar.id, shared.defaultEntryAccountId(USD, cash.id))
        assertEquals(null, shared.defaultEntryAccountId(MoneyUnit.EUR, fallback = false))
        assertEquals(card.id, shared.copy(accounts = listOf(card, cash.copy(archived = true)))
            .defaultEntryAccountId(KZT, cash.id))
    }

    @Test fun noMatchingCurrencyFallsBackToRecentActiveAccount() {
        val other = profile.copy(unit = MoneyUnit.EUR, entries = listOf(payment(cash, 1)))
        assertEquals(cash.id, other.defaultEntryAccountId())
        assertEquals(dollar.id, other.copy(accounts = listOf(cash.copy(archived = true), dollar))
            .defaultEntryAccountId())
    }
}
