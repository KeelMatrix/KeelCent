package io.github.keelmatrix.keelcent.portability

import android.content.Context
import io.github.keelmatrix.keelcent.cloud.fields
import io.github.keelmatrix.keelcent.data.*
import io.github.keelmatrix.keelcent.storage.*
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private val instant = Instant.parse("2024-02-29T14:32:09.123Z")
private fun id(n: Int) = UUID(100L, n.toLong()).toString()

private fun fixture(n: Int = 1): Snapshot {
    val audit = Audit(123, "device-identity", 456, "external-user-id", 2L)
    val pid = id(1)
    val date = LocalDate.of(2024, 2, 29).toEpochDay()
    val profile = ProfileRow(pid, "Семья", "USD", "device-identity", audit, 2)
    val cash = AccountRow(id(2), pid, "Card", 0, "USD", null, audit, 2)
    val payer = MemberRow(id(3), pid, "Me", "Я", "device-identity", null, audit)
    val expense = CategoryRow(id(4), pid, "Food", "Еда", "EXPENSE", null, "DINING", "DINING", null, audit)
    val salary = expense.copy(id = id(5), name = "Salary", nameRu = "Доход", kind = "INCOME", icon = "SALARY")
    val entries = List(n) {
        EntryRow(id(100 + n - it), pid, "EXPENSE", 1L, "USD", expense.id, cash.id, null, payer.id, date,
            123_456_789L, "UTC", "Coffee ☕\nКофе", audit, 2, "")
    }
    return Snapshot(profile, listOf(cash), listOf(payer), listOf(expense, salary), entries, emptyList(), emptyList())
}

private fun receipt(entry: EntryRow) = LedgerEvent("cloud_operation_" + entry.id, entry.profileId, entry.id,
    "external-user-id", "Анна", 456L, null, entry.fields().json(), 13L, 12345L)

/** Used by the file-backed restoration test. The generated document never needs a large byte array. */
internal fun largeArchive(context: Context): Archive {
    val file = File.createTempFile("round-trip-", ".json", context.cacheDir)
    return try {
        val data = fixture(50_000)
        file.outputStream().use { out -> BackupJson.write(out, data, data.entries.take(100).map(::receipt), instant) }
        val loaded = file.inputStream().use { input -> BackupJson.read(input) }
        assertEquals(50_000, loaded.snapshot.entries.size)
        assertEquals(100, loaded.events.size)
        assertEquals(-50_000L, loaded.snapshot.domain().balances.getValue(MoneyUnit.USD))
        loaded
    } finally {
        file.delete()
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BackupJsonTest {
    private val data = fixture()
    private val first = data.entries.single()
    private val event = receipt(first)
    private fun encode(
        snapshot: Snapshot = data, events: List<LedgerEvent> = listOf(event), time: Instant = instant
    ): String = ByteArrayOutputStream().apply {
        BackupJson.write(this, snapshot, events, time)
    }.toString("UTF-8")

    private fun decode(json: String) = BackupJson.read(json.byteInputStream())
    private fun Snapshot.replace(entry: EntryRow) = Snapshot(row, accounts, members, categories,
        listOf(entry), budgets, favorites, plans, schedules, skips)

    @Test fun roundTripUsesStableContentFingerprintAndNoAccessIdentifiers() {
        val text = encode(events = listOf(event, event.copy(generation = -2, label = "superseded")))
        for (privateValue in listOf("cloud_operation", "external-user-id", "device-identity", "generation",
            "superseded", "authUid", "pendingToken", "rights")) assertFalse(text.contains(privateValue))
        val restored = decode(text)
        assertEquals(instant, restored.createdAt)
        val profile = restored.snapshot.domain()
        assertEquals("Семья", profile.name.en)
        assertEquals(first.note, profile.entries.single().note.en)
        assertEquals(123456789, profile.entries.single().time.nano)
        assertEquals("Анна", restored.events.single().label)
        assertEquals(-1L, restored.events.single().generation)
        assertEquals(0L, restored.events.single().seq)
        assertEquals(restored.events.single().actor, restored.snapshot.entries.single().audit.updatedBy)
        assertEquals(restored.snapshot.row.ownerId, restored.snapshot.members.single().identityId)
        assertEquals(restored.fingerprint, decode(encode(time = instant.plusSeconds(700))).fingerprint)
        assertNotEquals(restored.fingerprint, decode(encode(data.replace(first.copy(note = "more")))).fingerprint)
    }

    @Test fun corruptIncompleteForeignAndUnsupportedDocumentsCannotProducePreviews() {
        val text = encode()
        fun changed(old: String, new: String) = text.replaceFirst(old, new).also { assertNotEquals(text, it) }
        for (bad in listOf("", "[]", "{}", text.take(text.length / 2), text.dropLast(3), text + "{}",
            changed("keelcent.profile", "keelcent.transactions"),
            changed("2024-02-29", "2024-02-28"), changed("Coffee", "Coffee!"),
            changed("\"events\":1", "\"events\":0"),
            changed("\"entries\":1", "\"entries\":999999999999"),
            changed("\"scale\":2", "\"scale\":2,\"scale\":2"),
            changed("\"scale\":2", "\"scale\":\"2\""),
            changed("\"scale\":2", "\"scale\":2,\"grant\":true"),
            changed("\"createdBy\":\"", "\"createdBy\":\"external-"),
            changed("\"actor\":\"", "\"actor\":\"invalid-"),
            changed("\"label\":\"Анна\"", "\"label\":\"${"a".repeat(513)}\""),
            changed("\"createdAt\":\"2024", "\"createdAt\":\"0000"),
            changed("\"amount\":1", "\"amount\":1.5"),
            changed("\"amount\":1", "\"amount\":0"),
            changed(id(1), id(98)), changed(id(4), "invalid-id"),
            changed("\"sha256\":\"", "\"sha256\":\"00")
        )) assertThrows(IllegalArgumentException::class.java) { decode(bad) }
        assertThrows(UnsupportedBackupException::class.java) { decode(changed("\"version\":1", "\"version\":2")) }
        assertThrows(UnsupportedBackupException::class.java) { decode(changed("\"schema\":7", "\"schema\":8")) }
        assertThrows(IllegalArgumentException::class.java) {
            BackupJson.read(byteArrayOf(0x7b, 0xc3.toByte(), 0x7d).inputStream())
        }
    }

    @Test fun previewTimestampStaysInsideDisplayableCalendarYears() {
        for (value in listOf("0001-01-01T00:00:00Z", "9999-12-31T23:59:59.999999999Z")) {
            val time = Instant.parse(value)
            assertEquals(time, decode(encode(time = time)).createdAt)
        }
        for (value in listOf("0000-12-31T23:59:59Z", "+10000-01-01T00:00:00Z")) {
            assertThrows(IllegalArgumentException::class.java) { encode(time = Instant.parse(value)) }
        }
    }

    @Test fun budgetRejectsExcessiveMapsAndLargePayloadsBeforeRetention() {
        val heap = 256L * 1024 * 1024
        val normal = BackupReadBudget(mapOf("profiles" to 1, "accounts" to 8, "entries" to 50_000,
            "events" to 50_000), heap)
        normal.financial(first.fields())
        normal.history("Анна", null, event.afterJson)
        assertThrows(BackupTooLargeException::class.java) {
            BackupReadBudget(mapOf("accounts" to 500_000), heap)
        }
        assertThrows(BackupTooLargeException::class.java) {
            BackupReadBudget(mapOf("events" to 1), 1024L).history("Анна", null, event.afterJson)
        }
        assertThrows(BackupTooLargeException::class.java) {
            BackupReadBudget(mapOf("entries" to 1), 2048L).financial(first.fields())
        }
        assertThrows(IllegalArgumentException::class.java) {
            normal.financial(first.copy(quotes = ";".repeat(1000)).fields())
        }
    }

    @Test fun invalidSourceRowsRejectedIndependentlyOfFileChecksum() {
        for (bad in listOf(first.copy(accountId = id(90)), first.copy(profileId = id(6)),
            first.copy(amount = 0), first.copy(id = id(2)), first.copy(id = "not-an-id"),
            first.copy(toAccountId = id(2)), first.copy(payerId = id(7)), first.copy(scale = 99),
            first.copy(kind = "TRANSFER"), first.copy(zone = "bad zone"), first.copy(nanoOfDay = -1L),
            first.copy(quotes = "EUR:2:50:2"), first.copy(quotes = "JPY:0:1:;JPY:0:2:"),
            first.copy(scheduledDay = first.localDay), first.copy(audit = first.audit.copy(revision = 0))
        )) assertThrows(RuntimeException::class.java) { encode(data.replace(bad), emptyList()) }
    }

    @Test fun historyValidatesItsOwnFinancialVersionsAndReferences() {
        val before = first.copy(audit = first.audit.copy(revision = 1))
        val edit = event.copy(beforeJson = before.fields().json())
        assertEquals(1L, decode(encode(events = listOf(edit))).events.single().beforeJson!!.fields()["revision"])
        for (bad in listOf(edit.copy(entryId = id(2)), edit.copy(profileId = id(99)),
            edit.copy(beforeJson = first.fields().json()), edit.copy(afterJson = first.copy(amount = -1).fields().json()),
            edit.copy(afterJson = first.copy(payerId = id(9)).fields().json()),
            edit.copy(beforeJson = before.copy(accountId = id(19)).fields().json()),
            edit.copy(beforeJson = (before.fields() + ("token" to "secret")).json())
        )) assertThrows(RuntimeException::class.java) { encode(events = listOf(bad)) }
    }

    @Test fun cancelledWorkNeverReturnsAPreview() {
        val text = encode()
        assertThrows(CancellationException::class.java) {
            var calls = 0
            BackupJson.read(text.byteInputStream()) { if (++calls == 3) throw CancellationException() }
        }
        assertThrows(CancellationException::class.java) {
            BackupJson.write(ByteArrayOutputStream(), data, listOf(event)) { throw CancellationException() }
        }
    }
}
