package io.github.keelmatrix.keelcent.storage

import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Entity(tableName = "plans", foreignKeys = [
    ForeignKey(ProfileRow::class, ["id"], ["profileId"]),
    ForeignKey(CategoryRow::class, ["profileId", "id"], ["profileId", "categoryId"])
], indices = [
    Index(value = ["profileId", "id"], unique = true),
    Index(value = ["profileId", "categoryId"])
])
data class PlanRow(
    @PrimaryKey val id: String,
    val profileId: String,
    val seriesId: String,
    val categoryId: String?,
    val amount: Long,
    val currency: String,
    val scale: Int,
    val period: String,
    val startDay: Long,
    val endDay: Long,
    val repeating: Boolean,
    val rollover: Boolean,
    val version: Long,
    @Embedded val audit: Audit
)

@Entity(tableName = "schedules", foreignKeys = [
    ForeignKey(ProfileRow::class, ["id"], ["profileId"]),
    ForeignKey(AccountRow::class, ["profileId", "id"], ["profileId", "accountId"]),
    ForeignKey(MemberRow::class, ["profileId", "id"], ["profileId", "payerId"]),
    ForeignKey(CategoryRow::class, ["profileId", "id"], ["profileId", "categoryId"])
], indices = [
    Index(value = ["profileId", "id"], unique = true),
    Index(value = ["profileId", "accountId"]),
    Index(value = ["profileId", "payerId"]),
    Index(value = ["profileId", "categoryId"])
])
data class ScheduleRow(
    @PrimaryKey val id: String,
    val profileId: String,
    val kind: String,
    val amount: Long,
    val currency: String,
    val scale: Int,
    val categoryId: String,
    val accountId: String,
    val payerId: String,
    val localDay: Long,
    val nanoOfDay: Long,
    val zone: String,
    val note: String,
    val quotes: String,
    val frequency: String,
    val interval: Int,
    val weekdays: String,
    val monthDays: String,
    val endDay: Long?,
    val countLimit: Int?,
    val paused: Boolean,
    val effectiveDay: Long,
    @Embedded val audit: Audit
)

@Entity(tableName = "skips", foreignKeys = [
    ForeignKey(ProfileRow::class, ["id"], ["profileId"]),
    ForeignKey(ScheduleRow::class, ["profileId", "id"], ["profileId", "scheduleId"])
], indices = [
    Index(value = ["profileId", "id"], unique = true),
    Index(value = ["profileId", "scheduleId"])
])
data class SkipRow(
    @PrimaryKey val id: String,
    val profileId: String,
    val scheduleId: String,
    val localDay: Long,
    @Embedded val audit: Audit
)

internal val planningMigration = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE entries ADD COLUMN scheduleId TEXT")
        db.execSQL("ALTER TABLE entries ADD COLUMN scheduledDay INTEGER")
        db.execSQL("""CREATE TABLE plans (
            id TEXT NOT NULL PRIMARY KEY,
            profileId TEXT NOT NULL,
            seriesId TEXT NOT NULL,
            categoryId TEXT,
            amount INTEGER NOT NULL,
            currency TEXT NOT NULL,
            scale INTEGER NOT NULL,
            period TEXT NOT NULL,
            startDay INTEGER NOT NULL,
            endDay INTEGER NOT NULL,
            repeating INTEGER NOT NULL,
            rollover INTEGER NOT NULL,
            version INTEGER NOT NULL,
            createdAt INTEGER NOT NULL, createdBy TEXT NOT NULL,
            updatedAt INTEGER NOT NULL, updatedBy TEXT NOT NULL,
            revision INTEGER NOT NULL, deletedAt INTEGER,
            FOREIGN KEY(profileId) REFERENCES profiles(id),
            FOREIGN KEY(profileId, categoryId) REFERENCES categories(profileId, id)
        )""")
        db.execSQL("CREATE UNIQUE INDEX index_plans_profileId_id ON plans(profileId, id)")
        db.execSQL("CREATE INDEX index_plans_profileId_categoryId ON plans(profileId, categoryId)")
        db.execSQL("""CREATE TABLE schedules (
            id TEXT NOT NULL PRIMARY KEY,
            profileId TEXT NOT NULL,
            kind TEXT NOT NULL,
            amount INTEGER NOT NULL,
            currency TEXT NOT NULL,
            scale INTEGER NOT NULL,
            categoryId TEXT NOT NULL,
            accountId TEXT NOT NULL,
            payerId TEXT NOT NULL,
            localDay INTEGER NOT NULL,
            nanoOfDay INTEGER NOT NULL,
            zone TEXT NOT NULL,
            note TEXT NOT NULL,
            quotes TEXT NOT NULL,
            frequency TEXT NOT NULL,
            interval INTEGER NOT NULL,
            weekdays TEXT NOT NULL,
            monthDays TEXT NOT NULL,
            endDay INTEGER,
            countLimit INTEGER,
            paused INTEGER NOT NULL,
            effectiveDay INTEGER NOT NULL,
            createdAt INTEGER NOT NULL, createdBy TEXT NOT NULL,
            updatedAt INTEGER NOT NULL, updatedBy TEXT NOT NULL,
            revision INTEGER NOT NULL, deletedAt INTEGER,
            FOREIGN KEY(profileId) REFERENCES profiles(id),
            FOREIGN KEY(profileId, accountId) REFERENCES accounts(profileId, id),
            FOREIGN KEY(profileId, payerId) REFERENCES members(profileId, id),
            FOREIGN KEY(profileId, categoryId) REFERENCES categories(profileId, id)
        )""")
        db.execSQL("CREATE UNIQUE INDEX index_schedules_profileId_id ON schedules(profileId, id)")
        db.execSQL("CREATE INDEX index_schedules_profileId_accountId ON schedules(profileId, accountId)")
        db.execSQL("CREATE INDEX index_schedules_profileId_payerId ON schedules(profileId, payerId)")
        db.execSQL("CREATE INDEX index_schedules_profileId_categoryId ON schedules(profileId, categoryId)")
        db.execSQL("""CREATE TABLE skips (
            id TEXT NOT NULL PRIMARY KEY,
            profileId TEXT NOT NULL,
            scheduleId TEXT NOT NULL,
            localDay INTEGER NOT NULL,
            createdAt INTEGER NOT NULL, createdBy TEXT NOT NULL,
            updatedAt INTEGER NOT NULL, updatedBy TEXT NOT NULL,
            revision INTEGER NOT NULL, deletedAt INTEGER,
            FOREIGN KEY(profileId) REFERENCES profiles(id),
            FOREIGN KEY(profileId, scheduleId) REFERENCES schedules(profileId, id)
        )""")
        db.execSQL("CREATE UNIQUE INDEX index_skips_profileId_id ON skips(profileId, id)")
        db.execSQL("CREATE INDEX index_skips_profileId_scheduleId ON skips(profileId, scheduleId)")
    }
}
