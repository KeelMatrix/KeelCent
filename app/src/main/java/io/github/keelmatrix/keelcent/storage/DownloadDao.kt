package io.github.keelmatrix.keelcent.storage

import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

// Staging is deliberately independent of profiles. No financial reader joins these tables.
@Entity(tableName = "downloads", primaryKeys = ["uid", "profileId"])
internal data class Download(
    val uid: String, val profileId: String, val owner: String, val grantVersion: Long,
    val since: Long, val historySince: Long, val target: Long, val operation: String, val expected: Int,
    val rowAfter: Long = since, val rowKey: String = "", val eventAfter: Long = historySince,
    val eventKey: String = "", val rows: Int = 0, val events: Int = 0,
    val rowsDone: Boolean = false, val eventsDone: Boolean = false
)

@Entity(tableName = "download_rows", primaryKeys = ["uid", "profileId", "rowKey"],
    foreignKeys = [ForeignKey(Download::class, ["uid", "profileId"], ["uid", "profileId"],
        onDelete = ForeignKey.CASCADE)])
internal data class DownloadRow(val uid: String, val profileId: String, val rowKey: String, val payload: String)

@Entity(tableName = "download_events", primaryKeys = ["uid", "profileId", "eventId"],
    foreignKeys = [ForeignKey(Download::class, ["uid", "profileId"], ["uid", "profileId"],
        onDelete = ForeignKey.CASCADE)])
internal data class DownloadEvent(
    val uid: String, val profileId: String, val eventId: String, val entryId: String, val actor: String,
    val label: String, val at: Long, val beforeJson: String?, val afterJson: String, val generation: Long
)

@Dao
internal interface DownloadDao {
    @Query("SELECT * FROM downloads WHERE uid=:uid ORDER BY profileId")
    fun observe(uid: String): Flow<List<Download>>

    @Query("SELECT * FROM downloads WHERE uid=:uid")
    suspend fun list(uid: String): List<Download>

    @Query("SELECT * FROM downloads WHERE uid=:uid AND profileId=:profileId")
    suspend fun get(uid: String, profileId: String): Download?

    @Query("DELETE FROM downloads WHERE uid=:uid AND profileId=:profileId")
    suspend fun discard(uid: String, profileId: String)

    // REPLACE on the parent would cascade to previously downloaded pages.
    @Upsert suspend fun put(progress: Download)
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putRows(rows: List<DownloadRow>)
    @Insert suspend fun putEvents(rows: List<DownloadEvent>)

    @Query("SELECT COUNT(*) FROM download_rows WHERE uid=:uid AND profileId=:id")
    suspend fun count(uid: String, id: String): Int

    @Query("""SELECT * FROM download_rows WHERE uid=:uid AND profileId=:id AND rowKey>:after
        ORDER BY rowKey LIMIT :size""")
    suspend fun page(uid: String, id: String, after: String, size: Int): List<DownloadRow>

    @Query("""SELECT EXISTS(SELECT 1 FROM download_events e WHERE e.uid=:uid AND e.profileId=:id
        AND NOT EXISTS(SELECT 1 FROM entries t WHERE t.id=e.entryId AND t.profileId=e.profileId))""")
    suspend fun orphan(uid: String, id: String): Boolean

    @Query("""INSERT INTO journal(eventId,profileId,entryId,actor,label,at,beforeJson,afterJson,generation)
        SELECT eventId,profileId,entryId,actor,label,at,beforeJson,afterJson,generation FROM download_events
        WHERE uid=:uid AND profileId=:id ORDER BY generation,eventId""")
    suspend fun activateEvents(uid: String, id: String)
}

internal val downloadMigration = object : Migration(7, 8) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE binding_deltas (
            profileId TEXT NOT NULL, generation INTEGER NOT NULL, stamps TEXT NOT NULL,
            PRIMARY KEY(profileId,generation), FOREIGN KEY(profileId) REFERENCES bindings(profileId) ON DELETE CASCADE)""")
        db.execSQL("""CREATE TABLE downloads (
            uid TEXT NOT NULL, profileId TEXT NOT NULL, owner TEXT NOT NULL, grantVersion INTEGER NOT NULL,
            since INTEGER NOT NULL, historySince INTEGER NOT NULL, target INTEGER NOT NULL, operation TEXT NOT NULL,
            expected INTEGER NOT NULL, rowAfter INTEGER NOT NULL, rowKey TEXT NOT NULL, eventAfter INTEGER NOT NULL,
            eventKey TEXT NOT NULL, rows INTEGER NOT NULL, events INTEGER NOT NULL, rowsDone INTEGER NOT NULL,
            eventsDone INTEGER NOT NULL, PRIMARY KEY(uid,profileId))""")
        db.execSQL("""CREATE TABLE download_rows (
            uid TEXT NOT NULL, profileId TEXT NOT NULL, rowKey TEXT NOT NULL, payload TEXT NOT NULL,
            PRIMARY KEY(uid,profileId,rowKey),
            FOREIGN KEY(uid,profileId) REFERENCES downloads(uid,profileId) ON DELETE CASCADE)""")
        db.execSQL("""CREATE TABLE download_events (
            uid TEXT NOT NULL, profileId TEXT NOT NULL, eventId TEXT NOT NULL, entryId TEXT NOT NULL,
            actor TEXT NOT NULL, label TEXT NOT NULL, at INTEGER NOT NULL, beforeJson TEXT,
            afterJson TEXT NOT NULL, generation INTEGER NOT NULL, PRIMARY KEY(uid,profileId,eventId),
            FOREIGN KEY(uid,profileId) REFERENCES downloads(uid,profileId) ON DELETE CASCADE)""")
    }
}
