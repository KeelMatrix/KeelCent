package io.github.keelmatrix.keelcent.cloud

import io.github.keelmatrix.keelcent.storage.LedgerEvent
import io.github.keelmatrix.keelcent.storage.fields
import io.github.keelmatrix.keelcent.storage.json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FreshCommitTest {
    private val entries = (1L..5L).associate { index ->
        val id = "entry-$index"
        id to mapOf("profileId" to "profile", "id" to id, "categoryId" to null,
            "amount" to 9_000_000_000_000_000L + index, "note" to "Кофе $index")
    }
    private val commit = FreshCommit("profile", Head(4, "operation", 15), "actor", "test@example.invalid", entries)
    private val witness = LedgerEvent("operation_entry-1", "profile", "entry-1", "actor",
        "test@example.invalid", 1_700_000_000_023L, null, entries.getValue("entry-1").json(), 4)

    @Test fun oneConfirmedTimeAndDistinctImmutableBodiesForTheEntireCommit() {
        val receipts = commit.confirm(witness)
        assertEquals(5, receipts.map { it.eventId }.distinct().size)
        for (event in receipts) {
            assertEquals(entries.getValue(event.entryId), event.afterJson.fields())
            assertEquals(witness.copy(eventId = "operation_${event.entryId}", entryId = event.entryId,
                afterJson = event.afterJson), event)
        }
    }

    @Test fun anUnrelatedReceiptCannotAcknowledgeSiblings() {
        val invalid = listOf(witness.copy(eventId = "other_entry-1"), witness.copy(profileId = "other"),
            witness.copy(actor = "other"), witness.copy(entryId = "other"), witness.copy(label = "other"),
            witness.copy(generation = 5), witness.copy(beforeJson = witness.afterJson),
            witness.copy(afterJson = entries.getValue("entry-2").json()))
        for (event in invalid) assertThrows(IllegalStateException::class.java) { commit.confirm(event) }
    }
}
