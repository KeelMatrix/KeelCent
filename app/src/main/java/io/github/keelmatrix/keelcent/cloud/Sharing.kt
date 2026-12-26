package io.github.keelmatrix.keelcent.cloud

import java.security.SecureRandom
import java.util.Locale

/** Payer labels never grant access. The permanent owner is not a participant document. */
enum class Right {
    VIEW, CREATE, EDIT_OWN, DELETE_OWN, RESTORE_OWN, EDIT_OTHERS, DELETE_OTHERS, RESTORE_OTHERS,
    ACCOUNTS, CATEGORIES, BUDGETS, SETTINGS, INVITE, REMOVE, PERMISSIONS, EXPORT, RECURRING
}

data class Participant(
    val uid: String,
    val email: String,
    val owner: String,
    val profile: String,
    val rights: Set<Right>,
    val active: Boolean,
    val payerId: String?,
    val token: String,
    val changed: Long
) {
    override fun toString() = "Participant(redacted)"
}

enum class InviteStatus { PENDING, ACCEPTED, REJECTED, REVOKED }

data class Invitation(
    val token: String,
    val owner: String,
    val profile: String,
    val email: String,
    val by: String,
    val created: Long,
    val status: InviteStatus
) {
    val expires: Long get() = created + 24L * 60 * 60 * 1000
    val expired: Boolean get() = System.currentTimeMillis() >= expires

    internal fun requirePending(now: Long = System.currentTimeMillis(), checkAge: Boolean = true) {
        when (status) {
            InviteStatus.ACCEPTED -> throw SharingException(SharingError.REDEEMED)
            InviteStatus.REJECTED -> throw SharingException(SharingError.REJECTED)
            InviteStatus.REVOKED -> throw SharingException(SharingError.REVOKED)
            InviteStatus.PENDING -> if (checkAge && now >= expires) throw SharingException(SharingError.EXPIRED)
        }
    }

    override fun toString() = "Invitation(redacted)"
}

enum class SharingError {
    INVALID_EMAIL, INVALID_CODE, EXPIRED, REVOKED, REDEEMED, REJECTED, ALREADY_JOINED, STALE
}

class SharingException(val reason: SharingError) : IllegalStateException(reason.name)

private val random = SecureRandom()
private const val HEX = "0123456789abcdef"
private val codePattern = Regex("[a-f0-9]{64}")
private val emailPattern = Regex("[^@/\\s]+@[^@/\\s]+\\.[^@/\\s]+")

internal fun newInviteToken(): String = buildString(64) {
    for (byte in ByteArray(32).also(random::nextBytes)) {
        append(HEX[(byte.toInt() ushr 4) and 15])
        append(HEX[byte.toInt() and 15])
    }
}

internal fun inviteCode(value: String): String = value.trim().also {
    if (!it.matches(codePattern)) throw SharingException(SharingError.INVALID_CODE)
}

internal fun inviteEmail(value: String): String = value.trim().lowercase(Locale.ROOT).also {
    if (it.length > 254 || it.any(Char::isISOControl) || !it.matches(emailPattern)) {
        throw SharingException(SharingError.INVALID_EMAIL)
    }
}
