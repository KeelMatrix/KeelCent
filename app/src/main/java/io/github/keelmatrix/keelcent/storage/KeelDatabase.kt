package io.github.keelmatrix.keelcent.storage

import android.content.Context
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [IdentityRow::class, ActorRow::class, ProfileRow::class, MemberRow::class,
        AccountRow::class, CategoryRow::class, EntryRow::class, BudgetRow::class, FavoriteRow::class,
        Binding::class, LedgerEvent::class, ScheduleRow::class, SkipRow::class, PlanRow::class,
        RestoreReceipt::class, Download::class, DownloadRow::class, DownloadEvent::class, BindingDelta::class, RateRequest::class],
    version = 9, exportSchema = true
)
abstract class KeelDatabase : RoomDatabase() {
    abstract fun ledger(): LedgerDao
    abstract fun sync(): SyncDao
    abstract fun journal(): JournalDao
    abstract fun restores(): RestoreDao
    internal abstract fun downloads(): DownloadDao

    companion object {
        @Volatile private var instance: KeelDatabase? = null

        fun open(context: Context, name: String): KeelDatabase =
            Room.databaseBuilder(context.applicationContext, KeelDatabase::class.java, name)
                .addMigrations(chronologyIndex, multiCurrency, syncMigration, collaborationMigration,
                    planningMigration, restoreMigration, downloadMigration, rateMigration)
                .build()

        private val chronologyIndex = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE INDEX entries_chronology ON entries(profileId, localDay, nanoOfDay, id)")
            }
        }

        private val multiCurrency = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // The old thirteen units used scale 2 except JPY and KWD. Amounts never change.
                for (table in listOf("profiles", "accounts", "entries", "budgets")) {
                    db.execSQL("ALTER TABLE $table ADD COLUMN scale INTEGER NOT NULL DEFAULT 2")
                    db.execSQL("UPDATE $table SET scale = 0 WHERE currency = 'JPY'")
                    db.execSQL("UPDATE $table SET scale = 3 WHERE currency = 'KWD'")
                }
                db.execSQL("ALTER TABLE entries ADD COLUMN quotes TEXT NOT NULL DEFAULT ''")
            }
        }

        private val caches = mutableMapOf<String, KeelDatabase>()

        // Independent files avoid UUID collisions when two accounts share a profile on one phone.
        fun shared(context: Context, uid: String): KeelDatabase = synchronized(caches) {
            require(uid.matches(Regex("[A-Za-z0-9_-]{1,128}")))
            caches.getOrPut(uid) { open(context, "shared-$uid.db") }
        }

        fun instance(context: Context): KeelDatabase = instance ?: synchronized(this) {
            instance ?: open(context, "keelcent.db").also { instance = it }
        }
    }
}

@Dao
interface LedgerDao {
    @Query("""SELECT DISTINCT e.profileId FROM rate_requests r JOIN entries e ON e.id=r.entryId
        JOIN profiles p ON p.id=e.profileId LEFT JOIN bindings b ON p.id=b.profileId
        WHERE b.uid IS :uid AND IFNULL(b.blocked,0)=0 AND p.deletedAt IS NULL AND e.deletedAt IS NULL
        AND e.revision=r.revision AND e.updatedAt=r.updatedAt AND e.updatedBy=r.updatedBy""")
    suspend fun rateProfiles(uid: String?): List<String>

    @Upsert suspend fun enqueue(request: RateRequest)
    @Query("DELETE FROM rate_requests WHERE entryId = :id")
    suspend fun clearRequest(id: String)
    @Query("""SELECT r.* FROM rate_requests r JOIN entries e ON e.id=r.entryId
        WHERE e.profileId=:profile AND e.deletedAt IS NULL AND e.revision=r.revision
        AND e.updatedAt=r.updatedAt AND e.updatedBy=r.updatedBy
        ORDER BY r.attempt, r.entryId LIMIT 32""")
    suspend fun requests(profile: String): List<RateRequest>

    @Query("UPDATE rate_requests SET attempt=:at WHERE entryId=:id AND revision=:revision")
    suspend fun attempted(id: String, revision: Long, at: Long)


    @Query("""SELECT DISTINCT s.profileId FROM schedules s
        JOIN profiles p ON p.id=s.profileId LEFT JOIN bindings b ON p.id=b.profileId
        WHERE b.uid IS :uid AND IFNULL(b.blocked,0)=0 AND p.deletedAt IS NULL
        AND s.deletedAt IS NULL AND s.paused=0""")
    suspend fun scheduledProfiles(uid: String?): List<String>

    @Query("SELECT * FROM plans WHERE profileId = :id ORDER BY rowid")
    suspend fun plans(id: String): List<PlanRow>
    @Upsert suspend fun putPlan(row: PlanRow)
    @Insert suspend fun addPlan(row: PlanRow)
    @Query("DELETE FROM plans WHERE profileId=:id") suspend fun resetPlan(id: String)

    @Query("SELECT * FROM schedules WHERE profileId = :id ORDER BY rowid")
    suspend fun schedules(id: String): List<ScheduleRow>
    @Upsert suspend fun putSchedule(row: ScheduleRow)
    @Insert suspend fun addSchedule(row: ScheduleRow)
    @Query("DELETE FROM schedules WHERE profileId=:id") suspend fun resetSchedule(id: String)

    @Query("SELECT * FROM skips WHERE profileId = :id ORDER BY rowid")
    suspend fun skips(id: String): List<SkipRow>
    @Insert suspend fun putSkip(row: SkipRow)
    @Insert suspend fun addSkip(row: SkipRow)
    @Query("DELETE FROM skips WHERE profileId=:id") suspend fun resetSkip(id: String)
    @Query("SELECT identityId FROM local_actor WHERE slot = 1")
    suspend fun actor(): String?

    @Query("SELECT id FROM identities WHERE authUid=:uid")
    suspend fun authenticated(uid: String): String?

    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun ensureIdentity(row: IdentityRow)
    @Insert suspend fun insertIdentity(value: IdentityRow)
    @Insert suspend fun insertActor(value: ActorRow)

    @Query("SELECT * FROM profiles ORDER BY rowid")
    suspend fun profiles(): List<ProfileRow>
    @Upsert suspend fun putProfile(value: ProfileRow)

    @Query("SELECT * FROM accounts WHERE profileId = :profileId ORDER BY rowid")
    suspend fun accounts(profileId: String): List<AccountRow>
    @Upsert suspend fun putAccount(value: AccountRow)

    @Query("SELECT * FROM members WHERE profileId = :profileId ORDER BY rowid")
    suspend fun members(profileId: String): List<MemberRow>
    @Upsert suspend fun putMember(value: MemberRow)

    @Query("SELECT * FROM categories WHERE profileId = :profileId ORDER BY rowid")
    suspend fun categories(profileId: String): List<CategoryRow>
    @Upsert suspend fun putCategory(value: CategoryRow)

    @Query("SELECT * FROM entries WHERE profileId = :profileId ORDER BY localDay DESC, nanoOfDay DESC, id DESC")
    suspend fun entries(profileId: String): List<EntryRow>
    // Include Trash and moved postings. The original schedule slot stays occupied.
    @Query("SELECT * FROM entries WHERE profileId=:profileId AND scheduleId IS NOT NULL")
    suspend fun scheduledEntries(profileId: String): List<EntryRow>
    @Upsert suspend fun putEntry(value: EntryRow)
    @Insert suspend fun insertEntry(value: EntryRow)
    @Insert suspend fun appendLocal(event: LedgerEvent)

    @Query("SELECT * FROM entries WHERE profileId=:profile AND id=:entry")
    suspend fun entry(profile: String, entry: String): EntryRow?

    @Query("""SELECT (SELECT COUNT(*) FROM entries WHERE profileId=:profile) +
        (SELECT COUNT(*) FROM accounts WHERE profileId=:profile)""")
    suspend fun postingCount(profile: String): Long

    @Query("""SELECT EXISTS(SELECT 1 FROM journal WHERE profileId=:profile AND entryId=:entry
        AND actor=:uid AND beforeJson IS NULL AND generation>=0)""")
    suspend fun createdBy(profile: String, entry: String, uid: String): Boolean

    @Query("""SELECT e.* FROM entries e JOIN journal j ON j.profileId=e.profileId AND j.entryId=e.id
        WHERE e.profileId=:profile AND j.eventId=:event AND j.generation!=-2 AND e.deletedAt IS NULL""")
    suspend fun savedEntry(profile: String, event: String): EntryRow?

    @Query("SELECT * FROM budgets WHERE profileId = :profileId ORDER BY rowid")
    suspend fun budgets(profileId: String): List<BudgetRow>
    @Upsert suspend fun putBudget(value: BudgetRow)

    @Query("SELECT * FROM favorites WHERE profileId = :profileId ORDER BY position")
    suspend fun favorites(profileId: String): List<FavoriteRow>
    @Upsert suspend fun putFavorite(value: FavoriteRow)
}
