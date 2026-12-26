package io.github.keelmatrix.keelcent.storage

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** Local import provenance only. Access follows the new profile if it moves into another workspace. */
@Entity(tableName = "restore_receipts", foreignKeys = [
    ForeignKey(ProfileRow::class, ["id"], ["profileId"])
])
data class RestoreReceipt(
    @PrimaryKey val profileId: String,
    val sourceHash: String,
    val fingerprint: String
)

@Dao
interface RestoreDao {
    @Query("""SELECT EXISTS (SELECT 1 FROM restore_receipts r
        LEFT JOIN bindings b ON b.profileId = r.profileId
        WHERE b.uid IS :uid AND IFNULL(b.blocked,0)=0 AND r.fingerprint=:fingerprint)""")
    suspend fun duplicate(uid: String?, fingerprint: String): Boolean

    @Query("""SELECT EXISTS (SELECT 1 FROM profiles p
        LEFT JOIN bindings b ON b.profileId = p.id
        LEFT JOIN restore_receipts r ON r.profileId=p.id
        WHERE b.uid IS :uid AND IFNULL(b.blocked,0)=0 AND (r.sourceHash=:sourceHash OR p.id=:source))""")
    suspend fun knownSource(uid: String?, source: String, sourceHash: String): Boolean

    // Insert-only. A collision aborts the entire restore, including every journal batch.
    @Insert suspend fun addProfile(row: ProfileRow)
    @Insert suspend fun addEntries(rows: List<EntryRow>)
    @Insert suspend fun addEvents(rows: List<LedgerEvent>)
    @Insert suspend fun confirm(receipt: RestoreReceipt)
}

internal val restoreMigration = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE restore_receipts (
            profileId TEXT NOT NULL PRIMARY KEY,
            sourceHash TEXT NOT NULL,
            fingerprint TEXT NOT NULL,
            FOREIGN KEY(profileId) REFERENCES profiles(id)
        )""")
    }
}
