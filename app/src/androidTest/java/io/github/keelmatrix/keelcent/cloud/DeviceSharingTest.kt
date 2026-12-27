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
            "replaceExport", "archiveSetup", "archiveOwner", "archiveReset", "namesOwner", "resumeOwner", "confirmOwner" -> true
            "interruptMember" -> false
            "delayRevoke", "delayReplace", "delayAllow", "archiveOffline", "archiveLocal", "archiveRemote",
            "namesOffline", "namesReconcile", "confirmMember", "pendingOffline", "verifyDenied", "revokedRestart" -> false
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

private class SharingFixture(private val context: Context, val db: KeelDatabase, val fixture: String) {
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
    private val archiveRights = rights + setOf(Right.ACCOUNTS, Right.CATEGORIES, Right.SETTINGS)
    private enum class Fault { AFTER_COMMIT, SECOND_PAGE }
    private class Interrupted : Exception()
    private var fault: Fault? = null
    private var expectedResume: Cursor? = null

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
            } else if (phase != "revokedRestart") profile()
            val joined = firestore.document("users/$uid/joined/$pid").get(Source.SERVER).await()
            check(joined.getString("profile") == pid)
            val ownerUid = checkNotNull(joined.getString("owner"))
            val ledger = firestore.document("users/$ownerUid/ledgers/$pid")
            val grant = checkNotNull(parseParticipant(ledger.collection("participants").document(uid)
                .get(Source.SERVER).await()))
            check(grant.uid == uid && grant.email == email && grant.owner == ownerUid && grant.profile == pid)
            if (phase == "verifyDenied" || phase == "revokedRestart") {
                check(fixture.startsWith("M9-") && !grant.active)
                val pending = db.journal().pending(pid).single()
                check(pending.afterJson.fields()["note"] == "Pending private" && pending.actor == uid)
                permissionDenied { ledger.get(Source.SERVER).await() }
                if (phase == "verifyDenied") {
                    val stale = profile()
                    check(stale.entries.size == 9 && stale.balances[MoneyUnit.USD] == 9_025L)
                    check(db.authorizeMemberships(uid, listOf(grant)) { auth.currentUser?.uid == uid }.isEmpty())
                    check(runCatching { store.change(stale, Change.Rename("Blocked")) }.isFailure)
                }
                check(db.sync().metadata(pid)?.blocked == true && store.profiles.first().isEmpty())
                check(db.journal().pending(pid).single() == pending && auth.currentUser?.uid == uid)
                return
            }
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
                if (outgoing.exists()) check(outgoing.delete())
            }
            "replaceExport" -> {
                val viewer = participant()
                check(fixture.startsWith("M9-") && Right.EXPORT in viewer.rights)
                val next = if (Right.CREATE in viewer.rights) viewer.rights - Right.CREATE else viewer.rights + Right.CREATE
                sharing.permissions(viewer, next)
                check(participant().let { it.changed > viewer.changed && it.rights == next })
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
            "archiveSetup" -> {
                check(fixture.startsWith("M9-") && profile().entries.single().note.en == "Seed")
                val viewer = participant()
                sharing.link(viewer, profile().members.single { !it.owner }.id)
                sharing.permissions(participant(), archiveRights)
                store.change(profile(), Change.Wallet(null, "Cash", 0L, MoneyUnit.USD))
                sync()
            }
            "archiveOwner" -> {
                oppositeArchives(owner = true)
                sync()
            }
            "archiveReset" -> {
                sync()
                verifyArchives(1, participant())
                val p = profile()
                store.change(p, Change.ArchiveWallet(p.accounts.single { it.archived }.id, false))
                store.change(profile(), Change.Group(p.categories.single { it.archived }.copy(archived = false)))
                sync()
            }
            "namesOwner" -> {
                sync()
                verifyArchives(2, participant())
                matchingNames(owner = true)
                fault = Fault.AFTER_COMMIT
                check(runCatching { engine.sync() }.exceptionOrNull() is Interrupted)
                val token = checkNotNull(db.sync().metadata(pid)?.pendingToken)
                check(transport.head(pid)?.operation == token && db.journal().pending(pid).size == 1)
            }
            "resumeOwner" -> {
                check(fixture.startsWith("M9-"))
                val token = checkNotNull(db.sync().metadata(pid)?.pendingToken)
                val head = checkNotNull(transport.head(pid))
                check(head.operation == token)
                sync()
                check(db.sync().metadata(pid)?.pendingToken == null && transport.head(pid) == head)
                check(profile().entries.single { it.note.en == "Names owner" }.amount == 175L)
            }
            "confirmOwner" -> {
                sync()
                verifyBoth(participant())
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
            "archiveOffline" -> {
                sync()
                check(profile().rights == archiveRights && profile().payerId != null)
                firestore.disableNetwork().await()
                oppositeArchives(owner = false)
                check(db.journal().pending(pid).size == 1)
            }
            "archiveLocal", "archiveRemote" -> {
                check(fixture.startsWith("M9-") && db.journal().pending(pid).size == 1)
                val keepLocal = phase == "archiveLocal"
                val p = profile()
                val expected = p.accounts.map { "accounts_${it.id}" } +
                    p.categories.filter { it.kind == Kind.INCOME }.map { "categories_${it.id}" }
                val conflict = engine.sync().single()
                check(conflict.shared && conflict.keys == expected.toSet() && !conflict.renameRequired)
                engine.resolve(conflict, keepLocal)
                sync()
                verifyArchives(if (keepLocal) 1 else 2, member)
            }
            "namesOffline" -> {
                verifyArchives(2, member)
                firestore.disableNetwork().await()
                matchingNames(owner = false)
                check(db.journal().pending(pid).size == 2)
            }
            "interruptMember" -> {
                check(fixture.startsWith("M9-") && db.journal().pending(pid).size == 2)
                val before = profile()
                fault = Fault.SECOND_PAGE
                check(runCatching { engine.sync() }.exceptionOrNull() is Interrupted)
                val checkpoint = checkNotNull(db.downloads().get(uid, pid))
                check(checkpoint.rows == 2 && !checkpoint.rowsDone && checkpoint.rowKey.isNotEmpty())
                check(profile() == before && db.journal().pending(pid).size == 2)
            }
            "namesReconcile" -> reconcileNames(member)
            "confirmMember" -> {
                verifyBoth(member)
                sync()
                verifyBoth(member)
            }
            "pendingOffline" -> {
                verifyBoth(member)
                firestore.disableNetwork().await()
                expense("Pending private", 50L, "Cash", "Guest payer")
                check(db.journal().pending(pid).size == 1)
            }
            "delayRevoke", "delayReplace", "delayAllow" -> {
                check(fixture.startsWith("M9-"))
                sync()
                val p = profile()
                check(p.mayExport() && p.id == pid && p.ownerUid == member.owner)
                delayedExport(context, fixture, phase, db, uid, p, sharing)
            }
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

    private suspend fun expense(
        label: String, amount: Long, wallet: String, payer: String?, group: String? = null
    ) {
        val p = profile()
        val original = p.entries.single { it.note.en == "Seed" }
        val category = if (group == null) original.category else p.activeCategories.single { it.name.en == group }
        store.change(p, Change.Save(original.copy(
            id = "", revision = 0, note = LocalName(label), amount = amount, category = category,
            accountId = p.activeAccounts.single { it.name.en == wallet }.id,
            memberId = if (payer == null) original.memberId else p.activeMembers.single { it.name.en == payer }.id
        )))
    }

    // Both writers start on the same generation. The member closes its process with
    // an offline edit. The owner then commits the complementary archive and expense.
    private suspend fun oppositeArchives(owner: Boolean) {
        val p = profile()
        check(fixture.startsWith("M9-") && p.activeAccounts.size == 2)
        val round = when (p.entries.size) {
            1 -> 1
            3 -> 2
            else -> error("Unexpected prior round")
        }
        val wallet = p.activeAccounts.single { it.name.en == if (owner) "Card" else "Cash" }
        val symbol = if (owner) Symbol.SALARY else Symbol.OTHER_INCOME
        val category = p.activeCategories.single { it.icon == symbol }
        store.change(p, Change.ArchiveWallet(wallet.id, true))
        store.change(profile(), Change.Group(category.copy(archived = true)))
        if (owner) expense("Owner $round", 75L, "Cash", null)
        else expense("Member $round", 125L, "Card", "Guest payer")
    }

    private suspend fun verifyArchives(round: Int, member: Participant) {
        val p = profile()
        check(fixture.startsWith("M9-") && member.rights == archiveRights)
        check(p.activeAccounts.single().name.en == if (round == 1) "Card" else "Cash")
        val symbol = if (round == 1) Symbol.SALARY else Symbol.OTHER_INCOME
        check(p.activeCategories.single { it.kind == Kind.INCOME }.icon == symbol)
        check(p.entries.size == 1 + round * 2 && p.balances[MoneyUnit.USD] == 9_900L - round * 200L)
        verifyReceipt("Seed", 100L, "Card", member.owner)
        for (n in 1..round) {
            verifyReceipt("Owner $n", 75L, "Cash", member.owner)
            verifyReceipt("Member $n", 125L, "Card", member.uid)
        }
    }

    private suspend fun verifyReceipt(note: String, amount: Long, wallet: String, actor: String): Entry {
        val p = profile()
        val entry = p.entries.single { it.note.en == note }
        check(entry.amount == amount && entry.accountId == p.accounts.single { it.name.en == wallet }.id)
        val receipt = db.journal().history(pid, entry.id).first().single { it.generation > 0 }
        check(receipt.actor == actor && receipt.beforeJson == null && receipt.profileId == pid)
        val row = receipt.afterJson.fields()
        check(row["id"] == entry.id && row["amount"] == amount && row["accountId"] == entry.accountId)
        check(row["categoryId"] == entry.category.id && row["payerId"] == entry.memberId && row["note"] == note)
        return entry
    }

    private suspend fun matchingNames(owner: Boolean) {
        val name = if (owner) "Project" else "PROJECT"
        store.change(profile(), Change.Wallet(null, name, 0L, MoneyUnit.USD))
        store.change(profile(), Change.Payer(null, name))
        store.change(profile(), Change.Group(Category("", Kind.EXPENSE, LocalName(name), Symbol.HOME, Symbol.HOME)))
        if (owner) expense("Names owner", 175L, name, name, name)
        else {
            expense("Names member", 225L, name, name, name)
            expense("Independent", 25L, "Cash", "Guest payer")
        }
    }

    private suspend fun reconcileNames(member: Participant) {
        check(fixture.startsWith("M9-"))
        val checkpoint = checkNotNull(db.downloads().get(uid, pid))
        check(checkpoint.rows == 2 && !checkpoint.rowsDone)
        expectedResume = Cursor(checkpoint.rowAfter, checkpoint.rowKey)
        val pending = db.journal().pending(pid)
        check(pending.size == 2)
        val remaining = mutableSetOf("accounts", "categories", "members")
        val original = profile().entries.single { it.note.en == "Names member" }
        repeat(3) {
            val conflict = engine.sync().single()
            check(conflict.renameRequired && conflict.shared && conflict.keys.size == 2 && expectedResume == null)
            val table = conflict.keys.map { it.substringBefore('_') }.distinct().single()
            check(remaining.remove(table))
            val p = profile()
            val change = when (table) {
                "accounts" -> Change.Wallet(original.accountId, "Guest project", 0L, MoneyUnit.USD)
                "categories" -> Change.Group(original.category.copy(name = LocalName("Guest project")))
                "members" -> Change.Payer(original.memberId, "Guest project")
                else -> error("Unexpected collision")
            }
            store.change(p, change)
            check(db.journal().pending(pid) == pending)
        }
        sync()
        check(db.downloads().get(uid, pid) == null)
        verifyBoth(member)
    }

    private suspend fun verifyBoth(member: Participant) {
        check(fixture.startsWith("M9-"))
        val p = profile()
        check(p.entries.size == 8 && p.trash.isEmpty() && db.journal().pending(pid).isEmpty())
        check(p.balances[MoneyUnit.USD] == 9_075L)
        val balances = p.accounts.associate { it.name.en to p.accountBalance(it.id) }
        check(balances == mapOf("Card" to 9_650L, "Cash" to -175L, "Project" to -175L, "Guest project" to -225L))
        check(p.accounts.single { it.archived }.name.en == "Card")
        check(p.categories.single { it.archived }.icon == Symbol.SALARY)
        verifyReceipt("Seed", 100L, "Card", member.owner)
        for (n in 1..2) {
            verifyReceipt("Owner $n", 75L, "Cash", member.owner)
            verifyReceipt("Member $n", 125L, "Card", member.uid)
        }
        verifyReceipt("Independent", 25L, "Cash", member.uid)
        val owner = verifyReceipt("Names owner", 175L, "Project", member.owner)
        val guest = verifyReceipt("Names member", 225L, "Guest project", member.uid)
        for ((e, label) in listOf(owner to "Project", guest to "Guest project")) {
            check(e.category.name.en == label && e.memberId == p.members.single { it.name.en == label }.id)
        }
        check(db.journal().portableHistory(pid).count { it.generation > 0 } == 8)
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
                expectedResume?.let {
                    check(after == it)
                    expectedResume = null
                }
                if (fault == Fault.SECOND_PAGE && after != null) throw Interrupted()
                val size = if (fault == Fault.SECOND_PAGE) 2 else 6
                return source.rowPage(id, head, since, after, minOf(size, limit)).also { page ->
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
                val result = source.push(id, base, operation, count, changes)
                if (fault == Fault.AFTER_COMMIT) throw Interrupted()
                return result
            }
        }
        return SyncEngine(db, uid, remote) { auth.currentUser?.uid == uid }
    }
}
