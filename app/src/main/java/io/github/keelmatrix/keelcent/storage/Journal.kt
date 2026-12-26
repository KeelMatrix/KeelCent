package io.github.keelmatrix.keelcent.storage

import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import io.github.keelmatrix.keelcent.cloud.Fields
import io.github.keelmatrix.keelcent.cloud.Right
import io.github.keelmatrix.keelcent.data.*
import kotlinx.coroutines.flow.Flow
import org.json.JSONObject

/** Positive generations are immutable server receipts. Zero is queued, -1 private, -2 superseded. */
@Entity(tableName = "journal", indices = [
    Index(value = ["eventId"], unique = true), Index("profileId", "entryId")
], foreignKeys = [ForeignKey(ProfileRow::class, ["id"], ["profileId"])])
data class LedgerEvent(
    val eventId: String, val profileId: String, val entryId: String,
    val actor: String, val label: String, val at: Long,
    val beforeJson: String?, val afterJson: String, val generation: Long,
    @PrimaryKey(autoGenerate = true) val seq: Long = 0
)

fun Fields.json(): String = JSONObject().also { obj ->
    for ((key, value) in this) obj.put(key, value ?: JSONObject.NULL)
}.toString()

fun String.fields(): Fields {
    val obj = JSONObject(this)
    return obj.keys().asSequence().associateWith { name ->
        when (val value = obj.get(name)) {
            JSONObject.NULL -> null
            is Int -> value.toLong()
            else -> value
        }
    }
}

data class CreationReceipt(val entryId: String, val actor: String, val label: String)

@Dao
interface JournalDao {
    // Keep the earliest non-superseded creation, matching the transaction history viewer.
    // Avoid deserializing journal payloads or issuing a query for each transaction.
    @Query("""SELECT entryId, actor, label FROM journal
        WHERE profileId=:id AND beforeJson IS NULL AND generation != -2 ORDER BY seq""")
    suspend fun creations(id: String): List<CreationReceipt>

    @Query("SELECT * FROM journal WHERE profileId=:id AND generation != -2 ORDER BY seq")
    suspend fun portableHistory(id: String): List<LedgerEvent>

    @Query("SELECT EXISTS(SELECT 1 FROM journal WHERE profileId=:id AND generation=0)")
    suspend fun hasPending(id: String): Boolean

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun add(event: LedgerEvent)

    @Query("SELECT * FROM journal WHERE profileId=:id AND entryId=:entry ORDER BY seq DESC")
    fun history(id: String, entry: String): Flow<List<LedgerEvent>>

    @Query("SELECT * FROM journal WHERE profileId=:id AND generation=0 ORDER BY seq")
    suspend fun pending(id: String): List<LedgerEvent>

    @Query("SELECT entryId FROM journal WHERE profileId=:id AND actor=:uid AND beforeJson IS NULL AND generation>=0")
    suspend fun own(id: String, uid: String): List<String>

    @Query("SELECT * FROM journal WHERE profileId=:id AND seq IN (:ids) AND generation=0")
    suspend fun attempted(id: String, ids: List<Long>): List<LedgerEvent>

    @Query("DELETE FROM journal WHERE profileId=:id AND seq IN (:ids) AND generation=0")
    suspend fun acknowledge(id: String, ids: List<Long>)

    @Query("UPDATE journal SET generation=-2 WHERE profileId=:id AND entryId=:entry AND generation=0")
    suspend fun supersede(id: String, entry: String)
}

internal val collaborationMigration = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        for (column in listOf("sharedOwner TEXT", "rights TEXT", "payerId TEXT",
            "blocked INTEGER NOT NULL DEFAULT 0", "attemptedEvents TEXT",
            "historyCursor INTEGER NOT NULL DEFAULT 0", "grantVersion INTEGER NOT NULL DEFAULT 0")) {
            db.execSQL("ALTER TABLE bindings ADD COLUMN $column")
        }
        db.execSQL("""CREATE TABLE journal (
            eventId TEXT NOT NULL, profileId TEXT NOT NULL, entryId TEXT NOT NULL,
            actor TEXT NOT NULL, label TEXT NOT NULL, at INTEGER NOT NULL,
            beforeJson TEXT, afterJson TEXT NOT NULL, generation INTEGER NOT NULL,
            seq INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
            FOREIGN KEY(profileId) REFERENCES profiles(id) ON UPDATE NO ACTION ON DELETE NO ACTION)""")
        db.execSQL("CREATE UNIQUE INDEX index_journal_eventId ON journal(eventId)")
        db.execSQL("CREATE INDEX index_journal_profileId_entryId ON journal(profileId,entryId)")
    }
}

internal fun Binding.permissions() = rights?.split(',')?.filter(String::isNotBlank)
    ?.mapTo(mutableSetOf(), Right::valueOf) ?: if (sharedOwner == null) Right.entries.toSet() else emptySet()

fun Profile.can(change: Change): Boolean {
    if (ownerUid == null) return true
    if (Right.VIEW !in rights) return false
    fun own(id: String) = recordedHere?.contains(id) == true
    return when (change) {
        is Change.Wallet, is Change.ArchiveWallet -> Right.ACCOUNTS
        is Change.Group, is Change.Favorite -> Right.CATEGORIES
        is Change.Budget, is Change.Plan -> Right.BUDGETS
        is Change.Skip -> Right.RECURRING
        is Change.Schedule -> return Right.RECURRING in rights &&
            (change.schedule.id.isNotEmpty() || Right.CREATE in rights)
        is Change.Post -> return Right.RECURRING in rights && Right.CREATE in rights
        is Change.Delete -> return false
        is Change.Rename, is Change.Currency, is Change.Payer, is Change.ArchivePayer -> Right.SETTINGS
        is Change.Save -> when {
            change.entry.id.isBlank() -> Right.CREATE
            own(change.entry.id) -> Right.EDIT_OWN
            else -> Right.EDIT_OTHERS
        }
        is Change.Trash -> if (change.deleted) {
            if (own(change.entry.id)) Right.DELETE_OWN else Right.DELETE_OTHERS
        } else {
            if (own(change.entry.id)) Right.RESTORE_OWN else Right.RESTORE_OTHERS
        }
    } in rights
}
