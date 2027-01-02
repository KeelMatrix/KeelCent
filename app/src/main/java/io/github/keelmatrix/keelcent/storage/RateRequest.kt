package io.github.keelmatrix.keelcent.storage

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.PrimaryKey
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** Local, revision-bound work only. No backfill of records from older versions or other devices. */
@Entity(tableName = "rate_requests", foreignKeys = [
    ForeignKey(EntryRow::class, ["id"], ["entryId"], onDelete = ForeignKey.CASCADE)
])
data class RateRequest(
    @PrimaryKey val entryId: String,
    val revision: Long, val updatedAt: Long, val updatedBy: String, val attempt: Long = 0
)

internal val rateMigration = object : Migration(8, 9) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS rate_requests (
            entryId TEXT NOT NULL PRIMARY KEY, revision INTEGER NOT NULL,
            updatedAt INTEGER NOT NULL, updatedBy TEXT NOT NULL, attempt INTEGER NOT NULL,
            FOREIGN KEY(entryId) REFERENCES entries(id) ON UPDATE NO ACTION ON DELETE CASCADE)""")
    }
}
