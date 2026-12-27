package io.github.keelmatrix.keelcent.cloud

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreSettings
import com.google.firebase.firestore.MemoryCacheSettings
import com.google.firebase.firestore.Source
import io.github.keelmatrix.keelcent.BuildConfig
import io.github.keelmatrix.keelcent.data.*
import io.github.keelmatrix.keelcent.portability.*
import java.io.ByteArrayOutputStream
import io.github.keelmatrix.keelcent.storage.*
import io.github.keelmatrix.keelcent.ui.QR_SIDE
import io.github.keelmatrix.keelcent.ui.decodeInvitationPixels
import io.github.keelmatrix.keelcent.ui.invitationPixels
import java.io.File
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Explicit, one-phase instrumentation. Use the same fresh synthetic name for all phases.
 * Exchange only the two app-private files via a direct pipe. Never put identities or tokens
 * in instrumentation arguments, shell command arguments, shared storage or test output.
 */
@RunWith(AndroidJUnit4::class)
class DeviceSharingTest {
    @Test
    fun validate() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.containsKey("phase"))
        val phase = requireNotNull(args.getString("phase"))
        val fixture = requireNotNull(args.getString("profile"))
        val project = requireNotNull(args.getString("project"))
        val id = args.getString("id")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val owner = when (phase) {
            "allowExport", "revokeExport", "endExport", "plan", "dueOwner", "convergeOwner", "finishOwner", "seed", "invite", "qr", "grant", "parallel", "clash", "downgrade", "remove" -> true
            "export", "refuseExport", "loadPlan", "dueMember", "convergeMember", "finishMember", "recipient", "accept", "acceptQr", "offline", "resume", "resolve", "pending", "denied" -> false
            else -> error("Unknown sharing phase")
        }
        val variant = if (owner) "debug" else "debug2"
        require(BuildConfig.DEBUG && BuildConfig.CLOUD_CONFIGURED)
        require(context.packageName == "io.github.keelmatrix.keelcent.$variant")
        require(context.packageName == BuildConfig.APPLICATION_ID)
        require(fixture.matches(Regex("M[569]-validation-[0-9a-f]{16}")))
        require(project.matches(Regex("[a-z][a-z0-9-]*-dev(-[a-z0-9-]+)?")))
        require(FirebaseApp.getInstance().options.projectId == project)
        if (phase == "seed") require(id == null) else require(id != null && UUID.fromString(id).toString() == id)

        try {
            runBlocking(Dispatchers.IO) {
                withTimeout(90_000L) {
                    val db = KeelDatabase.open(context, "$fixture.db")
                    try {
                        SharingFixture(context, db, fixture).run(phase, id, owner)
                    } finally {
                        db.close()
                    }
                }
            }
        } catch (failure: Exception) {
            val line = failure.stackTrace.firstOrNull { it.fileName == "DeviceSharingTest.kt" }?.lineNumber
            val code = (failure as? FirebaseFirestoreException)?.code?.name.orEmpty()
            throw AssertionError("Sharing validation $phase failed at $line (${failure.javaClass.simpleName} $code)")
        }
    }
}

private class SharingFixture(context: Context, val db: KeelDatabase, val fixture: String) {
    private val auth = FirebaseAuth.getInstance()
    private val user = checkNotNull(auth.currentUser)
    private val uid = user.uid
    private val email = checkNotNull(user.email).lowercase()
    private val store = LedgerStore(db, uid, email)
    private val firestore = FirebaseFirestore.getInstance().apply {
        firestoreSettings = FirebaseFirestoreSettings.Builder()
            .setLocalCacheSettings(MemoryCacheSettings.newBuilder().build()).build()
    }
    private val transport = FirestoreRemote(firestore, auth, uid)
    private val sharing = Collaboration(firestore, auth, uid)
    private val incoming = File(context.filesDir, "$fixture.in")
    private val outgoing = File(context.filesDir, "$fixture.out")
    private val qr = File(context.filesDir, "$fixture.png")

    private fun readInvitationPng(): String {
        require(qr.length() in 1L..1_048_576L)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(qr.path, bounds)
        require(bounds.outMimeType == "image/png" && bounds.outWidth == QR_SIDE && bounds.outHeight == QR_SIDE)
        val bitmap = checkNotNull(BitmapFactory.decodeFile(qr.path))
        try {
            val pixels = IntArray(QR_SIDE * QR_SIDE)
            bitmap.getPixels(pixels, 0, QR_SIDE, 0, 0, QR_SIDE, QR_SIDE)
            return decodeInvitationPixels(QR_SIDE, QR_SIDE, pixels)
        } finally {
            bitmap.recycle()
        }
    }

    private val rights = setOf(Right.VIEW, Right.CREATE, Right.EDIT_OWN, Right.DELETE_OWN, Right.RESTORE_OWN)
    private lateinit var pid: String
    private lateinit var engine: SyncEngine

    private suspend fun profile(): Profile = store.profiles.first().single().also {
        check(it.id == pid && it.name.en == fixture && !it.deleted)
    }

    private suspend fun sync() {
        check(engine.sync().isEmpty())
        val binding = checkNotNull(db.sync().binding(pid))
        check(binding.acknowledged == profile().revision && binding.conflictAt == null)
        check(db.journal().pending(pid).isEmpty())
    }

    private suspend fun add(label: String, amount: Long) {
        val p = profile()
        store.change(p, Change.Save(Entry(
            id = "", kind = Kind.EXPENSE, amount = amount, unit = MoneyUnit.USD,
            category = p.categories.first { it.icon == Symbol.GROCERIES },
            accountId = p.accounts.single().id, toAccountId = null,
            memberId = p.payerId ?: p.members.single { it.owner }.id,
            date = LocalDate.of(2026, 4, 4), note = LocalName(label)
        )))
    }

    private suspend fun guest() = profile().entries.single { it.note.en == "Guest" }

    private suspend fun edit(amount: Long) {
        store.change(profile(), Change.Save(guest().copy(amount = amount)))
    }

    private suspend fun verify(amount: Long) {
        val p = profile()
        check(p.entries.size == 3 && p.trash.isEmpty() && guest().amount == amount)
        check(p.entries.associate { it.note.en to it.amount } ==
            mapOf("Seed" to 100L, "Guest" to amount, "Parallel" to 400L))
        check(guest().memberId == p.members.single { !it.owner }.id)
        check(p.accountBalance(p.accounts.single().id) == 9_500L - amount)
    }

    private suspend fun participant() = sharing.roster(uid, pid).first().single().also {
        val selected = sharing.invitations(uid, pid).first().single()
        check(selected.status == InviteStatus.ACCEPTED && it.token == selected.token && it.email == selected.email)
        check(it.uid != uid && it.owner == uid && it.profile == pid && it.active)
    }

    private suspend fun history(member: Participant) {
        val events = db.journal().history(pid, guest().id).first().filter { it.generation > 0 }
            .sortedBy { it.generation }
        check(events.map { it.actor } == listOf(member.uid, member.uid, member.owner, member.uid, member.uid))
        check(events.map { it.afterJson.fields()["amount"] } == listOf(200L, 225L, 250L, 250L, 250L))
        check(events.first().beforeJson == null && events.first().label == member.email)
        check(events[3].afterJson.fields()["deletedAt"] != null && events[4].afterJson.fields()["deletedAt"] == null)
        check(events.zipWithNext().all { (a, b) -> a.afterJson.fields() == b.beforeJson?.fields() })
    }

    suspend fun run(phase: String, key: String?, owner: Boolean) {
        check(user.isEmailVerified && auth.currentUser?.uid == uid)
        if (phase == "seed") {
            check(db.ledger().profiles().isEmpty() && transport.admin())
            pid = store.create(fixture, MoneyUnit.USD, "Card", 10_000L)
            InstrumentationRegistry.getInstrumentation().sendStatus(1, Bundle().apply {
                putString("stream", "\nM5_ID=$pid\n")
            })
        } else pid = requireNotNull(key)
        if (phase == "recipient") {
            check(db.ledger().profiles().isEmpty() && !outgoing.exists())
            outgoing.writeText(email)
            return
        }
        if (owner) {
            profile()
            check(db.sync().binding(pid)?.uid == uid)
            engine = scoped(transport, uid)
            ownerPhase(phase)
        } else {
            if (phase == "accept" || phase == "acceptQr") {
                check(db.ledger().profiles().isEmpty() && outgoing.readText() == email)
                val image = phase == "acceptQr"
                val code = if (image) readInvitationPng() else incoming.readText().trim()
                val invite = sharing.inspect(code)
                check(invite.profile == pid && invite.owner != uid)
                sharing.accept(code)
                val consumed = if (image) qr else incoming
                check(consumed.delete() && outgoing.delete())
            } else profile()
            val joined = firestore.document("users/$uid/joined/$pid").get(Source.SERVER).await()
            check(joined.getString("profile") == pid)
            val ownerUid = checkNotNull(joined.getString("owner"))
            val ledger = firestore.document("users/$ownerUid/ledgers/$pid")
            val grant = checkNotNull(parseParticipant(ledger.collection("participants").document(uid)
                .get(Source.SERVER).await()))
            check(grant.uid == uid && grant.email == email && grant.owner == ownerUid && grant.profile == pid)
            if (phase == "denied") {
                check(!grant.active)
                permissionDenied { ledger.get(Source.SERVER).await() }
                db.sync().block(uid, ownerUid, pid)
                check(store.profiles.first().isEmpty() && db.journal().pending(pid).size == 1)
                return
            }
            engine = scoped(transport.forMember(grant), ownerUid)
            memberPhase(phase, grant)
        }
        check(auth.currentUser?.uid == uid && LedgerStore(db).profiles.first().isEmpty())
    }

    // Both installations evaluate this same leap-year horizon without changing system time.
    private val horizon = java.time.Instant.parse("2096-04-01T00:00:00Z")
    private val anchor = LocalDate.of(2096, 1, 31)

    private suspend fun publishPlan() {
        check(fixture.startsWith("M6-"))
        val p = profile()
        check(p.entries.single().note.en == "Seed" && p.schedules.isEmpty())
        sharing.permissions(participant(), rights + Right.RECURRING + Right.BUDGETS)
        val template = p.entries.single().copy(id = "", revision = 0, amount = 250L, date = anchor,
            note = LocalName("Scheduled"), zone = "UTC", quotes = mapOf(MoneyUnit.EUR to Quote(200L, "0.8")))
        store.change(p, Change.Schedule(Schedule("", template, Frequency.MONTHLY, count = 3)))
        val series = profile().schedules.single()
        store.change(profile(), Change.Skip(series.id, LocalDate.of(2096, 2, 29)))
        val key = UUID.randomUUID().toString()
        store.change(profile(), Change.Plan(BudgetPlan(key, key, null, 2000L, MoneyUnit.EUR, BudgetPeriod.YEARLY,
            LocalDate.of(2096, 1, 1), LocalDate.of(2096, 12, 31), true, true)))
        sync()
        check(profile().entries.size == 1)
    }

    private suspend fun processDue() {
        check(fixture.startsWith("M6-"))
        val p = profile()
        check(p.schedules.size == 1 && p.skips.size == 1 && p.entries.size == 1)
        firestore.disableNetwork().await()
        check(store.postDue(horizon) == 2 && store.postDue(horizon) == 0)
        check(profile().entries.size == 3 && db.journal().pending(pid).size == 2)
    }

    private suspend fun converge() {
        check(fixture.startsWith("M6-"))
        // A racing header can advance while reading the other phone's generation.
        for (attempt in 1..4) {
            try {
                sync()
                break
            } catch (changed: IllegalStateException) {
                if (attempt == 4 || changed.message != "Remote revision changed") throw changed
                kotlinx.coroutines.delay(500L * attempt)
            }
        }
        val p = profile()
        val generated = p.entries.filter { it.scheduleId != null }
        check(generated.map { it.date }.toSet() == setOf(anchor, LocalDate.of(2096, 3, 31)))
        check(generated.size == 2 && p.balances[MoneyUnit.USD] == 9400L)
        check(p.plans.single().rollover && p.plans.single().unit == MoneyUnit.EUR)
        for (entry in generated) {
            check(entry.amountIn(MoneyUnit.EUR) == 200L)
            check(db.journal().history(pid, entry.id).first().count { it.generation > 0 } == 1)
        }
        check(store.postDue(horizon) == 0)
    }

    private suspend fun ownerPhase(phase: String) {
        when (phase) {
            "allowExport" -> {
                val viewer = participant()
                check(fixture.startsWith("M9-") && viewer.rights == setOf(Right.VIEW))
                sharing.permissions(viewer, setOf(Right.VIEW, Right.EXPORT))
                check(outgoing.delete())
            }
            "revokeExport" -> {
                val viewer = participant()
                check(fixture.startsWith("M9-") && Right.EXPORT in viewer.rights)
                sharing.permissions(viewer, setOf(Right.VIEW))
            }
            "endExport" -> {
                check(fixture.startsWith("M9-"))
                sharing.remove(participant())
            }
            "plan" -> publishPlan()
            "dueOwner" -> processDue()
            "convergeOwner" -> converge()
            "finishOwner" -> {
                converge()
                check(profile().schedules.single().paused)
                sharing.remove(participant())
            }
            "seed" -> {
                check(!firestore.document("users/$uid/ledgers/$pid").get(Source.SERVER).await().exists())
                store.change(profile(), Change.Payer(null, "Guest payer"))
                add("Seed", 100)
                engine.link(profile())
                sync()
            }
            "invite" -> {
                check(!outgoing.exists() && sharing.invitations(uid, pid).first().isEmpty())
                val recipient = incoming.readText().trim()
                check(recipient != email)
                outgoing.writeText(sharing.invite(uid, pid, recipient))
                check(incoming.delete())
            }
            "qr" -> {
                // Encode only the single issued invitation for this isolated fixture.
                val code = outgoing.readText()
                val invitation = sharing.invitations(uid, pid).first().single()
                check(invitation.token == code && invitation.status == InviteStatus.PENDING && !invitation.expired)
                check(!qr.exists())
                val bitmap = Bitmap.createBitmap(invitationPixels(code), QR_SIDE, QR_SIDE, Bitmap.Config.ARGB_8888)
                try {
                    qr.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                    check(readInvitationPng() == code)
                } finally {
                    bitmap.recycle()
                }
            }
            "grant" -> {
                val viewer = participant()
                check(viewer.rights == setOf(Right.VIEW) && outgoing.readText() == viewer.token)
                sharing.link(viewer, profile().members.single { !it.owner }.id)
                sharing.permissions(participant(), rights)
                check(participant().rights == rights && outgoing.delete())
                if (qr.exists()) check(qr.delete())
            }
            "parallel" -> {
                check(profile().entries.size == 1)
                add("Parallel", 400)
                sync()
            }
            "clash" -> {
                sync()
                verify(225)
                edit(250)
                sync()
            }
            "downgrade", "remove" -> {
                sync()
                verify(250)
                val member = participant()
                history(member)
                if (phase == "downgrade") {
                    check(member.rights == rights)
                    sharing.permissions(member, setOf(Right.VIEW))
                } else {
                    check(member.rights == setOf(Right.VIEW))
                    sharing.remove(member)
                    check(!sharing.roster(uid, pid).first().single().active)
                }
            }
            else -> error("Unknown owner phase")
        }
    }

    private suspend fun memberPhase(phase: String, member: Participant) {
        when (phase) {
            "export", "refuseExport" -> {
                check(fixture.startsWith("M9-"))
                val revoked = phase == "refuseExport"
                if (!revoked) sync()
                check((Right.EXPORT in member.rights) != revoked)
                // Deliberately keep the cached grant until after the server preflight.
                val p = profile()
                check(p.mayExport())
                var verified = false
                val gate = PortableStore(db, uid, p, { auth.currentUser?.uid == uid }) { link ->
                    verified = true
                    sharing.exportAllowed(member.owner, pid, link.grantVersion, link.generation)
                }
                for (format in listOf(null, ExportFormat.JSON)) {
                    val out = ByteArrayOutputStream()
                    val result = runCatching { gate.write(out, HistoryFilter(), format) }
                    if (revoked) check(result.exceptionOrNull() is FileBlocked && out.size() == 0)
                    else {
                        result.getOrThrow()
                        check(out.size() > 0)
                        if (format == null) check(BackupJson.read(out.toByteArray().inputStream()).snapshot.entries.size == 1)
                    }
                    check(verified)
                    verified = false
                }
                if (revoked) {
                    sync()
                    check(!profile().mayExport())
                }
            }
            "loadPlan" -> {
                sync()
                check(Right.RECURRING in profile().rights && profile().skips.size == 1)
                check(profile().entries.size == 1 && profile().plans.single().amount == 2000L)
            }
            "dueMember" -> processDue()
            "convergeMember" -> converge()
            "finishMember" -> {
                converge()
                val p = profile()
                store.change(p, Change.Schedule(p.schedules.single().copy(paused = true)))
                sync()
            }
            "accept", "acceptQr" -> {
                sync()
                check(profile().rights == setOf(Right.VIEW) && profile().entries.single().amount == 100L)
                check(runCatching { add("Forbidden", 10) }.exceptionOrNull() is IllegalArgumentException)
                check(db.journal().pending(pid).isEmpty())
            }
            "offline" -> {
                sync()
                check(profile().rights == rights && profile().payerId != null)
                firestore.disableNetwork().await()
                add("Guest", 200)
                edit(225)
                check(db.journal().pending(pid).size == 2)
            }
            "resume" -> {
                check(guest().amount == 225L && db.journal().pending(pid).size == 2)
                sync()
                verify(225)
            }
            "resolve" -> {
                verify(225)
                edit(275)
                val conflict = engine.sync().single()
                check(conflict.shared && conflict.keys == setOf("entries_${guest().id}"))
                engine.resolve(conflict, keepLocal = false)
                sync()
                verify(250)
                val original = profile().entries.single { it.note.en == "Seed" }
                check(runCatching { store.change(profile(), Change.Trash(original, true)) }
                    .exceptionOrNull() is IllegalArgumentException)
                store.change(profile(), Change.Trash(guest(), true))
                sync()
                store.change(profile(), Change.Trash(profile().trash.single(), false))
                sync()
                verify(250)
                history(member)
                firestore.disableNetwork().await()
                edit(300)
                check(db.journal().pending(pid).size == 1)
            }
            "pending" -> {
                check(member.rights == setOf(Right.VIEW))
                permissionDenied { engine.sync() }
                check(profile().rights == member.rights && db.journal().pending(pid).size == 1)
                verify(300)
                check(runCatching { edit(325) }.exceptionOrNull() is IllegalArgumentException)
            }
            else -> error("Unknown member phase")
        }
    }

    private suspend fun permissionDenied(block: suspend () -> Unit) {
        val error = runCatching { block() }.exceptionOrNull()
        check(error is FirebaseFirestoreException && error.code == FirebaseFirestoreException.Code.PERMISSION_DENIED)
    }

    /** Fetch the one known header, never a collection of unrelated profiles. */
    private fun scoped(source: PagedRemote, owner: String): SyncEngine {
        val remote = object : PagedRemote by source {
            override suspend fun head(id: String): Head? {
                require(id == pid)
                return source.head(id)
            }

            override suspend fun rowPage(id: String, head: Head, since: Long, after: Cursor?, limit: Int): Page<Records> {
                require(id == pid)
                // Exercise real generation ties on a tiny fixture without large live traffic.
                return source.rowPage(id, head, since, after, minOf(6, limit)).also { page ->
                    page.items["profiles_$pid"]?.let { check(it["name"] == fixture) }
                }
            }

            override suspend fun eventPage(id: String, since: Long, through: Long, after: Cursor?, limit: Int):
                Page<List<LedgerEvent>> {
                require(id == pid)
                return source.eventPage(id, since, through, after, minOf(6, limit))
            }

            override suspend fun pushFresh(id: String, base: Long, operation: String, count: Int, changes: Records): Head {
                require(id == pid && changes.getValue("profiles_$pid")["name"] == fixture)
                return source.pushFresh(id, base, operation, count, changes)
            }

            override suspend fun heads(): Map<String, Head> {
                check(auth.currentUser?.uid == uid)
                val doc = firestore.document("users/$owner/ledgers/$pid").get(Source.SERVER).await()
                if (!doc.exists()) return emptyMap()
                check(doc.getString("ownerId") == owner && doc.getLong("format") == 3L)
                return mapOf(pid to Head(checkNotNull(doc.getLong("generation")), checkNotNull(doc.getString("operation")),
                    checkNotNull(doc.getLong("count")).toInt(), source.member))
            }

            override fun watch() = flow { emit(heads()) }

            override suspend fun rows(id: String, head: Head, since: Long): Records {
                require(id == pid)
                return source.rows(id, head, since).also {
                    check(it.getValue("profiles_$pid")["name"] == fixture)
                }
            }

            override suspend fun events(id: String, since: Long, through: Long): List<LedgerEvent> {
                require(id == pid)
                return source.events(id, since, through)
            }

            override suspend fun push(id: String, base: Long, operation: String, count: Int, changes: Records): Head {
                require(id == pid && changes.getValue("profiles_$pid")["name"] == fixture)
                return source.push(id, base, operation, count, changes)
            }
        }
        return SyncEngine(db, uid, remote) { auth.currentUser?.uid == uid }
    }
}
