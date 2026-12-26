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

data class Checkpoint(@Embedded val binding: Binding, val revision: Long)

@Dao
interface SyncDao {
    @Query("SELECT b.*, p.revision FROM bindings b JOIN profiles p ON p.id=b.profileId WHERE uid=:uid AND linked=1")
    fun observe(uid: String): Flow<List<Checkpoint>>

    @Query("SELECT * FROM bindings WHERE profileId=:id")
    suspend fun binding(id: String): Binding?

    @Upsert suspend fun put(row: Binding)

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
