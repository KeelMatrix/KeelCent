package io.github.keelmatrix.keelcent.ui

import io.github.keelmatrix.keelcent.WriteObservation
import io.github.keelmatrix.keelcent.cloud.Conflict
import io.github.keelmatrix.keelcent.cloud.Right
import io.github.keelmatrix.keelcent.data.*
import io.github.keelmatrix.keelcent.observeWrite
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class WorkspaceTest {
    private val local = Finance.create("Fixture", MoneyUnit.USD, "Card", 0)
    private val member = local.copy(ownerUid = "owner", viewerKey = "user:reader", rights = setOf(Right.VIEW))

    @Test fun revocationEndsPendingWriteObservationWithoutReportingSuccess() {
        assertEquals(WriteObservation.WAITING, member.observeWrite(listOf(member)))
        val updated = member.copy(revision = member.revision + 2)
        assertEquals(WriteObservation.VISIBLE, member.observeWrite(listOf(updated)))
        for (rows in listOf(emptyList(), listOf(updated.copy(rights = emptySet())),
            listOf(updated.copy(viewerKey = "user:another")), listOf(updated.copy(ownerUid = null)))) {
            assertEquals(WriteObservation.ACCESS_LOST, member.observeWrite(rows))
        }
    }

    @Test fun staleSharedConflictsCannotBeOpenedAfterLossOfAccess() {
        val conflict = Conflict(member.id, local, local, 5, shared = true)
        assertTrue(conflict.visibleIn(listOf(member)))
        assertFalse(conflict.visibleIn(emptyList()))
        assertFalse(conflict.visibleIn(listOf(local)))
        assertFalse(conflict.visibleIn(listOf(member.copy(rights = emptySet()))))
        assertFalse(conflict.visibleIn(listOf(member.copy(id = newId()))))
        assertTrue(conflict.copy(shared = false).visibleIn(listOf(local.copy(deleted = true))))
    }

    @Test fun financialPanelsRequireRevealWhilePreferencesStayAvailable() {
        assertEquals(setOf(Panel.ACCOUNTS, Panel.BUDGETS, Panel.TRASH, Panel.RECURRING),
            Panel.entries.filter { it.showsFinancialDetails() }.toSet())
    }

    @Test fun pasteLimitsPreserveValidUtf16ForExportsAndSavedFilters() {
        for (limit in listOf(36, 48, 240, 500)) {
            val prefix = "а".repeat(limit - 1)
            assertEquals(prefix, (prefix + "🚲").textPrefix(limit))
            val complete = prefix.dropLast(1) + "🚲"
            assertEquals(complete, complete.textPrefix(limit))
        }
    }

    @Test fun recurringDraftKeepsOriginalAndSettlementScalesOnRecreation() {
        val pastDollar = MoneyUnit.valueOf("USD", 3)
        val pastYen = MoneyUnit.valueOf("JPY", 2)
        val draft = Entry("", Kind.EXPENSE, 12345, local.categories.first { it.kind == Kind.EXPENSE },
            local.accounts.single().id, null, local.members.single().id, LocalDate.of(2024, 2, 29),
            LocalName("Кофе"), zone = "Asia/Tokyo", unit = pastDollar, quotes = mapOf(
                pastYen to Quote(500), MoneyUnit.JPY to Quote(5), MoneyUnit.EUR to Quote(1200, "0.972")
            ))
        val saved = draft.scheduleDraft()
        val restored = requireNotNull(local.restoreScheduleDraft(saved))
        assertEquals(draft, restored)
        assertEquals("12.345", restored.unit.decimal(restored.amount))
        assertEquals(500L, restored.amountIn(pastYen))
        assertEquals(5L, restored.amountIn(MoneyUnit.JPY))
        assertNull(local.restoreScheduleDraft(saved.dropLast(1)))
        assertNull(local.restoreScheduleDraft(draft.copy(memberId = newId()).scheduleDraft()))
    }
}
