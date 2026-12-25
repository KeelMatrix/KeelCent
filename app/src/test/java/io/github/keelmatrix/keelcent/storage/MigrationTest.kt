package io.github.keelmatrix.keelcent.storage

import android.content.Context
import io.github.keelmatrix.keelcent.data.MoneyUnit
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
    fun migratePopulatedLedger() = runBlocking(Dispatchers.IO) {
        val context: Context = RuntimeEnvironment.getApplication()
        val file = "migrate.db"
        val path = "/${KeelDatabase::class.java.name}/1.json"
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
                sql.execSQL("INSERT INTO profiles VALUES ('p','Travel','KWD','me',$meta)")
                sql.execSQL("INSERT INTO members VALUES ('m','p','Me','Я','me',NULL,$meta)")
                sql.execSQL("INSERT INTO accounts VALUES ('a','p','Cash',1000,'KWD',NULL,$meta)")
                sql.execSQL("INSERT INTO categories VALUES ('c','p','Cafe','Кафе','EXPENSE',NULL,'DINING','DINING',NULL,$meta)")
                sql.execSQL("INSERT INTO categories VALUES ('i','p','Pay','Доход','INCOME',NULL,'SALARY','SALARY',NULL,$meta)")
                sql.execSQL("INSERT INTO entries VALUES ('e','p','EXPENSE',125,'KWD','c','a',NULL,'m',20000,0,'UTC','Tea',$meta)")
                sql.version = 1
            }
            val db = KeelDatabase.open(context, file)
            try {
                val profile = LedgerStore(db).profiles.first().single()
                assertEquals(MoneyUnit.KWD, profile.unit)
                assertEquals(875L, profile.balance)
                assertEquals("Tea", profile.entries.single().note.en)
                assertEquals(profile.members.single().id, profile.entries.single().memberId)
                assertEquals(2, db.openHelper.readableDatabase.version)
            } finally {
                db.close()
            }
        } finally {
            context.deleteDatabase(file)
        }
    }
}
