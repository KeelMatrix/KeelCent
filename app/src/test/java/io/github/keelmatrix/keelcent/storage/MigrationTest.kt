package io.github.keelmatrix.keelcent.storage

import android.content.Context
import io.github.keelmatrix.keelcent.data.MoneyUnit
import io.github.keelmatrix.keelcent.data.occurrenceId
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MigrationTest {
    @Test
    fun migratePopulatedVersionOne() = migrate(1, MoneyUnit.KWD)

    @Test
    fun migratePopulatedVersionTwo() {
        for (unit in listOf(MoneyUnit.JPY, MoneyUnit.KZT, MoneyUnit.KWD)) migrate(2, unit)
    }

    @Test
    fun migrateVersionThreeWithHistoricalConversion() = migrate(3, MoneyUnit.USD)

    @Test
    fun migrateVersionFourWithPendingLinkedProfile() = migrate(4, MoneyUnit.KWD)

    @Test
    fun migrateVersionFiveWithGrantAndJournal() = migrate(5, MoneyUnit.USD)

    @Test
    fun migrateVersionSixWithScheduleAndSkip() = migrate(6, MoneyUnit.USD)

    @Test
    fun migrateVersionSevenWithImportedProfile() = migrate(7, MoneyUnit.USD)

    @Test
    fun migrateVersionEightWithoutRepricingExistingEntries() = migrate(8, MoneyUnit.USD)

    private fun migrate(version: Int, unit: MoneyUnit) = runBlocking(Dispatchers.IO) {
        val context: Context = RuntimeEnvironment.getApplication()
        val file = "migrate.db"
        val path = "/${KeelDatabase::class.java.name}/$version.json"
        val schema = checkNotNull(javaClass.getResourceAsStream(path)).bufferedReader().use { it.readText() }
        val tables = JSONObject(schema).getJSONObject("database").getJSONArray("entities")
        try {
            context.openOrCreateDatabase(file, Context.MODE_PRIVATE, null).use { sql ->
                for (i in 0 until tables.length()) {
                    val entity = tables.getJSONObject(i)
                    fun ddl(objectJson: JSONObject) = sql.execSQL(objectJson.getString("createSql")
                        .replace("\${TABLE_NAME}", entity.getString("tableName")))
                    ddl(entity)
                    val indices = entity.optJSONArray("indices") ?: continue
                    for (j in 0 until indices.length()) ddl(indices.getJSONObject(j))
                }
                val meta = "1, 'me', 1, 'me', 1, NULL"
                sql.execSQL("INSERT INTO identities VALUES ('me',NULL,$meta)")
                sql.execSQL("INSERT INTO local_actor VALUES (1,'me')")
                val scale = if (version >= 3) "${unit.scale}," else ""
                val quote = if (version >= 3) "${unit.scale},''," + (if (version >= 6) "NULL,NULL," else "") else ""
                sql.execSQL("INSERT INTO profiles VALUES ('p','Travel','${unit.name}','me',${scale}$meta)")
                sql.execSQL("INSERT INTO members VALUES ('m','p','Me','Я','me',NULL,$meta)")
                sql.execSQL("INSERT INTO accounts VALUES ('a','p','Cash',1000,'${unit.name}',NULL,${scale}$meta)")
                sql.execSQL("INSERT INTO categories VALUES ('c','p','Cafe','Кафе','EXPENSE',NULL,'DINING','DINING',NULL,$meta)")
                sql.execSQL("INSERT INTO categories VALUES ('i','p','Pay','Доход','INCOME',NULL,'SALARY','SALARY',NULL,$meta)")
                sql.execSQL("INSERT INTO entries VALUES ('e','p','EXPENSE',125,'${unit.name}','c','a',NULL,'m',20000,0,'UTC','Tea',${quote}$meta)")
                sql.execSQL("INSERT INTO entries VALUES ('d','p','INCOME',999,'${unit.name}','i','a',NULL,'m',19999,1,'UTC','Deleted',${quote}1,'me',2,'me',2,2)")
                sql.execSQL("INSERT INTO budgets VALUES ('b','p','c',750,'${unit.name}',${scale}$meta)")
                sql.execSQL("INSERT INTO favorites VALUES ('f','p','c',0,$meta)")
                if (version == 3) {
                    sql.execSQL("UPDATE entries SET currency='JPY',scale=0,quotes='USD:2:125:0.01' WHERE id='e'")
                }
                if (version == 4) {
                    sql.execSQL("INSERT INTO bindings VALUES ('p','owner',1,5,0,'stamps','token',1,'attempt',10,NULL)")
                }
                if (version >= 5) {
                    sql.execSQL("""INSERT INTO bindings(profileId,uid,linked,generation,acknowledged,stamps,
                        attempted,attemptedStamps,sharedOwner,rights,grantVersion,historyCursor)
                        VALUES ('p','owner',1,7,0,'base',0,'','another','VIEW,CREATE',42,7)""")
                    sql.execSQL("""INSERT INTO journal(eventId,profileId,entryId,actor,label,at,afterJson,generation)
                        VALUES ('event','p','e','owner','',5,'{}',0)""")
                }
                if (version >= 6) {
                    sql.execSQL("""INSERT INTO schedules VALUES (
                        'schedule','p','EXPENSE',250,'USD',2,'c','a','m',19998,0,'UTC','Rent','',
                        'DAILY',1,'','',NULL,3,0,19998,$meta)""")
                    val skipped = occurrenceId("schedule", LocalDate.ofEpochDay(19999))
                    sql.execSQL("INSERT INTO skips VALUES ('$skipped','p','schedule',19999,$meta)")
                }
                if (version >= 7) sql.execSQL("INSERT INTO restore_receipts VALUES ('p','hash','imported')")
                sql.version = version
            }
            val db = KeelDatabase.open(context, file)
            try {
                val profile = LedgerStore(db, if (version >= 4) "owner" else null).profiles.first().single()
                if (version >= 6) {
                    assertEquals(profile.schedules.single().id, profile.skips.single().scheduleId)
                    assertEquals(LocalDate.ofEpochDay(19999), profile.skips.single().date)
                } else assertEquals(0, profile.schedules.size + profile.plans.size + profile.skips.size)
                assertEquals(false, db.restores().duplicate("owner", "unseen"))
                assertEquals(unit, profile.unit)
                assertEquals(unit, profile.accounts.single().unit)
                assertEquals(if (version == 3) MoneyUnit.JPY else unit, profile.entries.single().unit)
                if (version == 3) {
                    assertEquals(125L, profile.entries.single().amount)
                    assertEquals("USD:2:125:0.01", db.ledger().read(requireNotNull(db.sync().profile("p")))
                        .entries.single { it.id == "e" }.quotes)
                }
                if (version == 4) {
                    assertEquals(Binding("p", "owner", true, 5, 0, "stamps", "token", 1, "attempt", 10),
                        db.sync().binding("p"))
                    assertEquals(emptyList<LedgerEvent>(), db.journal().pending("p"))
                } else if (version >= 5) {
                    assertEquals("another", profile.ownerUid)
                    assertEquals(42L, db.sync().binding("p")?.grantVersion)
                    assertEquals(7L, db.sync().binding("p")?.historyCursor)
                    assertEquals("event", db.journal().pending("p").single().eventId)
                } else assertEquals(null, db.sync().binding("p"))
                assertEquals(unit, profile.trash.single().unit)
                assertEquals(2L, profile.trash.single().revision)
                assertEquals(999L, profile.trash.single().amount)
                assertEquals(unit, profile.budgetUnit(profile.favorites.single()))
                assertEquals(750L, profile.budgets.values.single())
                assertEquals(mapOf(unit to 875L), profile.balances)
                assertEquals("Tea", profile.entries.single().note.en)
                assertEquals(profile.members.single().id, profile.entries.single().memberId)
                assertEquals(9, db.openHelper.readableDatabase.version)
                assertEquals(true, db.ledger().requests("p").isEmpty())
                assertEquals(true, db.downloads().list("owner").isEmpty())
                if (version >= 7) assertEquals(true, db.restores().duplicate("owner", "imported"))
            } finally {
                db.close()
            }
        } finally {
            context.deleteDatabase(file)
        }
    }
}
