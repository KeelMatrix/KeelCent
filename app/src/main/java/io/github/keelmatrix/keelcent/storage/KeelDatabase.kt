package io.github.keelmatrix.keelcent.storage

import android.content.Context
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [IdentityRow::class, ActorRow::class, ProfileRow::class, MemberRow::class,
        AccountRow::class, CategoryRow::class, EntryRow::class, BudgetRow::class, FavoriteRow::class],
    version = 2, exportSchema = true
)
abstract class KeelDatabase : RoomDatabase() {
    abstract fun ledger(): LedgerDao

    companion object {
        @Volatile private var instance: KeelDatabase? = null

        fun open(context: Context, name: String): KeelDatabase =
            Room.databaseBuilder(context.applicationContext, KeelDatabase::class.java, name)
                .addMigrations(chronologyIndex)
                .build()

        private val chronologyIndex = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE INDEX entries_chronology ON entries(profileId, localDay, nanoOfDay, id)")
            }
        }

        fun instance(context: Context): KeelDatabase = instance ?: synchronized(this) {
            instance ?: open(context, "keelcent.db").also { instance = it }
        }
    }
}

@Dao
interface LedgerDao {
    @Query("SELECT identityId FROM local_actor WHERE slot = 1")
    suspend fun actor(): String?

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
    @Upsert suspend fun putEntry(value: EntryRow)

    @Query("SELECT * FROM budgets WHERE profileId = :profileId ORDER BY rowid")
    suspend fun budgets(profileId: String): List<BudgetRow>
    @Upsert suspend fun putBudget(value: BudgetRow)

    @Query("SELECT * FROM favorites WHERE profileId = :profileId ORDER BY position")
    suspend fun favorites(profileId: String): List<FavoriteRow>
    @Upsert suspend fun putFavorite(value: FavoriteRow)
}
