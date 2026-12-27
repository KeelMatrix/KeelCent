package io.github.keelmatrix.keelcent.storage

import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

/** Absence means device-only. Linked profiles have a durable outbox whenever revision != acknowledged. */
@Entity(tableName = "bindings", foreignKeys = [
    ForeignKey(ProfileRow::class, ["id"], ["profileId"])
], indices = [Index("uid")])
data class Binding(
    @PrimaryKey val profileId: String,
    val uid: String,
    val linked: Boolean = false,
    val generation: Long = 0,
    val acknowledged: Long = 0,
    val stamps: String = "",
    val pendingToken: String? = null,
    val attempted: Long = 0,
    val attemptedStamps: String = "",
    val successAt: Long? = null,
    val conflictAt: Long? = null,
    val sharedOwner: String? = null,
    val rights: String? = null,
    val payerId: String? = null,
    @ColumnInfo(defaultValue = "0") val blocked: Boolean = false,
    val attemptedEvents: String? = null,
    @ColumnInfo(defaultValue = "0") val historyCursor: Long = 0,
    @ColumnInfo(defaultValue = "0") val grantVersion: Long = 0
)

@Entity(tableName = "binding_deltas", primaryKeys = ["profileId", "generation"],
    foreignKeys = [ForeignKey(Binding::class, ["profileId"], ["profileId"], onDelete = ForeignKey.CASCADE)])
internal data class BindingDelta(val profileId: String, val generation: Long, val stamps: String)

data class Checkpoint(@Embedded val binding: Binding, val revision: Long)

// Two full fingerprint sets can each exceed Android's cursor window. Most observers
// only need the durable progress, identity and authorization fields, never the payload.
private const val PROGRESS = """b.profileId,b.uid,b.linked,b.generation,b.acknowledged,'' AS stamps,
    b.pendingToken,b.attempted,'' AS attemptedStamps,b.successAt,b.conflictAt,b.sharedOwner,b.rights,
    b.payerId,b.blocked,b.attemptedEvents,b.historyCursor,b.grantVersion"""

data class StampPage(val baseline: String, val attempt: String)

@Dao
interface SyncDao {
    @Query("SELECT " + PROGRESS + ", p.revision FROM bindings b JOIN profiles p ON p.id=b.profileId WHERE uid=:uid AND linked=1")
    fun observe(uid: String): Flow<List<Checkpoint>>

    // Read-only projection. Never upsert a metadata projection as a full binding.
    @Query("SELECT " + PROGRESS + " FROM bindings b WHERE profileId=:id")
    suspend fun metadata(id: String): Binding?

    @Query("SELECT " + PROGRESS + " FROM bindings b WHERE uid=:uid AND linked=1 AND sharedOwner IS NOT NULL")
    suspend fun shared(uid: String): List<Binding>

    @Query("""SELECT substr(stamps,:start,:size) AS baseline, substr(attemptedStamps,:start,:size) AS attempt
        FROM bindings WHERE profileId=:id""")
    suspend fun page(id: String, start: Int, size: Int): StampPage

    @Transaction
    suspend fun binding(id: String): Binding? {
        val header = metadata(id) ?: return null
        val baseline = StringBuilder()
        val attempt = StringBuilder()
        val size = 128 * 1024
        do {
            val block = page(id, maxOf(baseline.length, attempt.length) + 1, size)
            baseline.append(block.baseline)
            attempt.append(block.attempt)
        } while (block.baseline.length == size || block.attempt.length == size)
        for (delta in deltas(id)) baseline.append('\n').append(delta)
        return header.copy(stamps = baseline.toString(), attemptedStamps = attempt.toString())
    }

    @Query("""UPDATE bindings SET pendingToken=:token, attempted=:revision,
        attemptedStamps=:delta, attemptedEvents=:events WHERE profileId=:id""")
    suspend fun beginAttempt(id: String, token: String, revision: Long, delta: String, events: String)

    // Avoid rewriting a growing multi-megabyte string for every four or five postings.
    @Query("SELECT stamps FROM binding_deltas WHERE profileId=:id ORDER BY generation")
    suspend fun deltas(id: String): List<String>

    @Query("DELETE FROM binding_deltas WHERE profileId=:id")
    suspend fun clearDeltas(id: String)

    @Query("""INSERT INTO binding_deltas(profileId,generation,stamps)
        SELECT profileId,:generation,substr(attemptedStamps,2) FROM bindings WHERE profileId=:id""")
    suspend fun appendDelta(id: String, generation: Long)

    @Query("""UPDATE bindings SET generation=:generation, acknowledged=attempted,
        stamps=coalesce(:compact,stamps),
        pendingToken=NULL, attempted=0, attemptedStamps='', attemptedEvents=NULL,
        historyCursor=:generation, conflictAt=NULL, successAt=:time WHERE profileId=:id""")
    suspend fun advance(id: String, generation: Long, compact: String?, time: Long)

    @Transaction
    suspend fun commitAttempt(id: String, generation: Long, compact: String?, time: Long) {
        if (compact == null) appendDelta(id, generation) else clearDeltas(id)
        advance(id, generation, compact, time)
    }

    @Upsert suspend fun writeBinding(row: Binding)

    @Transaction
    suspend fun put(row: Binding) {
        clearDeltas(row.profileId)
        writeBinding(row)
    }

    @Query("UPDATE bindings SET blocked=1 WHERE uid=:uid AND sharedOwner=:owner AND profileId=:id")
    suspend fun block(uid: String, owner: String, id: String)

    @Query("SELECT p.* FROM profiles p LEFT JOIN bindings b ON b.profileId=p.id WHERE b.uid IS :uid AND IFNULL(b.blocked,0)=0 ORDER BY p.rowid")
    suspend fun visible(uid: String?): List<ProfileRow>

    @Query("SELECT * FROM profiles WHERE id=:id")
    suspend fun profile(id: String): ProfileRow?

    @Insert suspend fun addAccount(value: AccountRow)
    @Query("DELETE FROM accounts WHERE profileId=:id")
    suspend fun resetAccount(id: String)

    @Insert suspend fun addMember(value: MemberRow)
    @Query("DELETE FROM members WHERE profileId=:id")
    suspend fun resetMember(id: String)

    @Insert suspend fun addCategory(value: CategoryRow)
    @Query("DELETE FROM categories WHERE profileId=:id")
    suspend fun resetCategory(id: String)

    @Insert suspend fun addEntry(value: EntryRow)
    @Query("DELETE FROM entries WHERE profileId=:id")
    suspend fun resetEntry(id: String)

    @Insert suspend fun addBudget(value: BudgetRow)
    @Query("DELETE FROM budgets WHERE profileId=:id")
    suspend fun resetBudget(id: String)

    @Insert suspend fun addFavorite(value: FavoriteRow)
    @Query("DELETE FROM favorites WHERE profileId=:id")
    suspend fun resetFavorite(id: String)
}

internal val syncMigration = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE bindings (
            profileId TEXT NOT NULL PRIMARY KEY, uid TEXT NOT NULL, linked INTEGER NOT NULL,
            generation INTEGER NOT NULL, acknowledged INTEGER NOT NULL, stamps TEXT NOT NULL,
            pendingToken TEXT, attempted INTEGER NOT NULL, attemptedStamps TEXT NOT NULL,
            successAt INTEGER, conflictAt INTEGER,
            FOREIGN KEY(profileId) REFERENCES profiles(id))""")
        db.execSQL("CREATE INDEX index_bindings_uid ON bindings(uid)")
    }
}
