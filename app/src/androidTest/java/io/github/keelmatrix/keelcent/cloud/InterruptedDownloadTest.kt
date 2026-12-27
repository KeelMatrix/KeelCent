package io.github.keelmatrix.keelcent.cloud

import android.os.Bundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.keelmatrix.keelcent.data.MoneyUnit
import io.github.keelmatrix.keelcent.storage.*
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Stop the dedicated process on the second request, after the first Room checkpoint committed. */
@RunWith(AndroidJUnit4::class)
class InterruptedDownloadTest {
    @Test fun interruption() {
        val runner = InstrumentationRegistry.getInstrumentation()
        val context = runner.targetContext
        val args = InstrumentationRegistry.getArguments()
        val mode = args.getString("interruption")
        assumeTrue(mode == "stage" || mode == "verify")
        val fixture = requireNotNull(args.getString("fixture"))
        require(context.packageName == "io.github.keelmatrix.keelcent.debug2")
        require(fixture.matches(Regex("M9-[0-9a-f]{16}")))
        val name = "$fixture-download.db"
        val resume = mode == "verify"
        check(context.getDatabasePath(name).exists() == resume)
        val db = KeelDatabase.open(context, name)
        try {
            runBlocking(Dispatchers.IO) {
                val uid = "synthetic-reader"
                val store = LedgerStore(db, uid)
                val id = UUID.nameUUIDFromBytes(fixture.toByteArray()).toString()
                val audit = Audit(1L, key(0), 1L, key(0), 1L)
                val total = 1_001
                val generation = total + 1L
                val metadata = Snapshot(
                    ProfileRow(id, fixture, "USD", key(0), audit.copy(revision = generation), 2),
                    listOf(AccountRow(key(1), id, "Cash", 150_000, "USD", null, audit, 2)),
                    listOf(MemberRow(key(2), id, "A", "A", key(0), null, audit)),
                    listOf(CategoryRow(key(3), id, "Food", "Food", "EXPENSE", null, "DINING", "DINING", null, audit),
                        CategoryRow(key(4), id, "Pay", "Pay", "INCOME", null, "SALARY", "SALARY", null, audit)),
                    emptyList(), emptyList(), emptyList()
                ).records()
                val header = Head(generation, operation(generation), total + metadata.size)
                fun entry(index: Int): EntryRow {
                    val time = index + 2L
                    return EntryRow(key(index + 10), id, "EXPENSE", 125, "USD", key(3), key(1), null,
                        key(2), 19_000L + index, 0, "UTC", "Test", Audit(time, key(0), time, key(0), 1), 2, "")
                }
                // Metadata at generation one, one posting per generation, profile row at the head.
                val first = metadata.filterKeys { it != "profiles_$id" }.toSortedMap().toList()
                fun rowCursor(offset: Int): Cursor? {
                    if (offset == 0) return null
                    val i = offset - 1 - first.size
                    return Cursor(i + 2L, "entries_" + entry(i).id)
                }
                suspend fun checkBoundary() {
                    val saved = checkNotNull(db.downloads().get(uid, id))
                    check(saved.rows == PAGE_SIZE && saved.events == 0 && !saved.rowsDone)
                    check(Cursor(saved.rowAfter, saved.rowKey) == rowCursor(PAGE_SIZE))
                    check(db.downloads().count(uid, id) == PAGE_SIZE)
                    check(db.sync().profile(id) == null && store.profiles.first().isEmpty())
                    check(db.journal().portableHistory(id).isEmpty())
                }
                if (resume) checkBoundary()
                var rowOffset = if (resume) PAGE_SIZE else 0
                var eventOffset = 0
                val remote = object : PagedRemote {
                    override val journaled = true
                    override suspend fun admin() = false
                    override fun watch() = flowOf(mapOf(id to header))
                    override suspend fun heads() = mapOf(id to header)
                    override suspend fun head(id: String) = header
                    override suspend fun rows(id: String, head: Head, since: Long): Records = error("Unpaged read")
                    override suspend fun push(id: String, base: Long, operation: String, count: Int, changes: Records): Head =
                        error("Unexpected upload")

                    override suspend fun rowPage(
                        id: String, head: Head, since: Long, after: Cursor?, limit: Int
                    ): Page<Records> {
                        check(since == 0L && limit == PAGE_SIZE && head == header && after == rowCursor(rowOffset))
                        if (!resume && rowOffset == PAGE_SIZE) {
                            checkBoundary()
                            runner.sendStatus(1, Bundle().apply { putString("stream", "\nM9_UNCOMMITTED\n") })
                            delay(90_000)
                            error("Expected process termination")
                        }
                        val result = linkedMapOf<String, Fields>()
                        repeat(minOf(limit, head.count - rowOffset)) {
                            val index = rowOffset++ - first.size
                            when {
                                index < 0 -> first[index + first.size].let { result[it.first] = it.second }
                                index == total -> result["profiles_$id"] = metadata.getValue("profiles_$id")
                                else -> entry(index).let { result["entries_" + it.id] = it.fields() }
                            }
                        }
                        return Page(result, if (result.size == limit) rowCursor(rowOffset) else null)
                    }

                    override suspend fun eventPage(
                        id: String, since: Long, through: Long, after: Cursor?, limit: Int
                    ): Page<List<LedgerEvent>> {
                        check(rowOffset == header.count && since == 0L && through == generation && limit == PAGE_SIZE)
                        val previous = eventOffset + 1L
                        check(after == if (eventOffset == 0) null
                            else Cursor(previous, operation(previous) + "_" + entry(eventOffset - 1).id))
                        val items = List(minOf(limit, total - eventOffset)) {
                            val g = eventOffset + 2L
                            val e = entry(eventOffset++)
                            LedgerEvent(operation(g) + "_" + e.id, id, e.id, uid, "Test", g, null, e.fields().json(), g)
                        }
                        return Page(items, if (items.size == limit) Cursor(eventOffset + 1L, items.last().eventId) else null)
                    }
                }
                val engine = SyncEngine(db, uid, remote)
                repeat(2) { check(engine.sync().isEmpty()) }
                check(resume && rowOffset == header.count && eventOffset == total && db.downloads().list(uid).isEmpty())
                val p = store.profiles.first().single()
                check(p.id == id && p.name.en == fixture && p.entries.size == total && p.creators.size == total)
                check(p.balances[MoneyUnit.USD] == 24_875L)
                val receipts = db.journal().portableHistory(id)
                check(receipts.size == total && receipts.map { it.entryId }.toSet() == p.entries.map { it.id }.toSet())
                val binding = checkNotNull(db.sync().metadata(id))
                check(binding.historyCursor == generation && binding.generation == generation)
            }
        } finally {
            db.close()
        }
        if (resume) check(context.deleteDatabase(name))
    }

    private fun key(i: Int) = UUID(1L, i.toLong()).toString()
    private fun operation(g: Long) = UUID(2L, g).toString()
}
