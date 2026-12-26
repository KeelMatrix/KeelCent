package io.github.keelmatrix.keelcent.cloud

import org.junit.Assert.*
import org.junit.Test

class SharingTest {
    private val invite = Invitation(
        newInviteToken(), "owner", "profile", "recipient@example.invalid", "inviter",
        1_000L, InviteStatus.PENDING
    )

    private fun fails(reason: SharingError, operation: () -> Unit) {
        val failure = assertThrows(SharingException::class.java) { operation() }
        assertEquals(reason, failure.reason)
        assertEquals(reason.name, failure.message)
    }

    @Test
    fun inviteCodesAreCanonicalAndNotPaths() {
        val codes = List(128) { newInviteToken() }
        assertEquals(codes.size, codes.distinct().size)
        for (code in codes) {
            assertTrue(code.matches(Regex("[0-9a-f]{64}")))
            assertEquals(code, inviteCode(" $code\n"))
        }
        for (bad in listOf("", "0".repeat(63), "a".repeat(65), "A".repeat(64), "../" + "c".repeat(61))) {
            fails(SharingError.INVALID_CODE) { inviteCode(bad) }
        }
    }

    @Test
    fun canonicalEmailKeepsDotsAndPlusAddressing() {
        assertEquals("a.b+tag@example.invalid", inviteEmail("  A.B+tag@Example.Invalid "))
        for (bad in listOf("", "a b@x.t", "a/b@x.t", "a@@x.t", "a@x", "a".repeat(251) + "@x.t")) {
            fails(SharingError.INVALID_EMAIL) { inviteEmail(bad) }
        }
    }

    @Test
    fun serverTimeWindowAndSingleUseStatus() {
        assertEquals(86_401_000L, invite.expires)
        invite.requirePending(now = invite.expires - 1)
        fails(SharingError.EXPIRED) { invite.requirePending(now = invite.expires) }
        invite.requirePending(now = invite.expires, checkAge = false) // Revoke a stale pending invitation.
        for ((status, error) in mapOf(
            InviteStatus.ACCEPTED to SharingError.REDEEMED, InviteStatus.REJECTED to SharingError.REJECTED,
            InviteStatus.REVOKED to SharingError.REVOKED
        )) {
            val closed = invite.copy(status = status)
            fails(error) { closed.requirePending(now = 1_001L) }
            fails(error) { closed.requirePending(now = invite.expires, checkAge = false) }
        }
    }

    @Test
    fun accidentalFormattingDoesNotLeakIdentitiesOrTokens() {
        val participant = Participant(
            "recipient", invite.email, invite.owner, invite.profile, setOf(Right.VIEW), true, null, invite.token, 2_000L
        )
        assertEquals("Participant(redacted)", participant.toString())
        assertEquals("Invitation(redacted)", invite.toString())
    }
}
