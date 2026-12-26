package io.github.keelmatrix.keelcent.cloud

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.keelmatrix.keelcent.BuildConfig
import io.github.keelmatrix.keelcent.storage.KeelDatabase
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Opt in only for an installation populated with the known 0.2.0 acceptance fixture.
 * Check predicates on the phone. No names, amounts, records or account IDs leave it.
 */
@RunWith(AndroidJUnit4::class)
class DeviceUpgradeTest {
    @Test
    fun persistedGoogleSession() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("checkSession") == "true")
        require(BuildConfig.DEBUG && BuildConfig.CLOUD_CONFIGURED)
        CloudAuth().use { auth -> check(auth.user.value != null) { "Google sign-in required" } }
    }

    @Test
    fun legacyLedger() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.containsKey("legacyFixture"))
        val fixture = requireNotNull(args.getString("legacyFixture"))
        require(fixture.matches(Regex("[a-zA-Z0-9_-]{1,24}Test")))
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        require(BuildConfig.DEBUG && context.packageName == "io.github.keelmatrix.keelcent.debug2")
        check(context.getDatabasePath("keelcent.db").exists())
        val db = KeelDatabase.instance(context).openHelper.readableDatabase
        check(db.version == 6)
        val query = """
            SELECT EXISTS (
              SELECT 1 FROM profiles p
              WHERE p.name = ? AND p.currency='USD' AND p.scale=2
              AND NOT EXISTS (SELECT 1 FROM bindings b WHERE b.profileId=p.id)
              AND EXISTS (SELECT 1 FROM budgets b WHERE b.profileId=p.id AND b.amount=20000 AND b.currency='USD')
              AND EXISTS (SELECT 1 FROM entries e WHERE e.profileId=p.id AND e.kind='INCOME'
                  AND e.amount=10000 AND e.currency='USD' AND e.scale=2 AND e.deletedAt IS NULL)
              AND EXISTS (SELECT 1 FROM entries e WHERE e.profileId=p.id AND e.kind='TRANSFER'
                  AND e.amount=3000 AND e.currency='USD' AND e.scale=2 AND e.deletedAt IS NULL)
              AND (SELECT sum(amount) FROM entries e WHERE e.profileId=p.id AND e.kind='EXPENSE'
                  AND e.currency='USD' AND e.scale=2 AND e.deletedAt IS NULL) = 3000
              AND (SELECT sum(opening) FROM accounts a WHERE a.profileId=p.id AND a.currency='USD') = 100000
            )
        """.trimIndent()
        db.query(query, arrayOf(fixture)).use { check(it.moveToFirst() && it.getInt(0) == 1) }
    }
}
