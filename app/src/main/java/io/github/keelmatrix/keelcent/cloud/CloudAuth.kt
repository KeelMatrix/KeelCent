package io.github.keelmatrix.keelcent.cloud

import android.app.Activity
import android.content.Context
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import io.github.keelmatrix.keelcent.R
import java.io.Closeable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await

internal class NoGoogleAccount : Exception()

/** Firebase owns session persistence and token renewal. No credentials are stored by KeelCent. */
class CloudAuth(private val auth: FirebaseAuth = FirebaseAuth.getInstance()) : Closeable {
    private val changes = Mutex()
    private val session = MutableStateFlow(googleUser())
    val user: StateFlow<FirebaseUser?> = session.asStateFlow()

    private fun googleUser() = auth.currentUser?.takeIf { account ->
        account.providerData.any { it.providerId == GoogleAuthProvider.PROVIDER_ID }
    }

    private val listener = FirebaseAuth.AuthStateListener { session.value = googleUser() }

    init {
        auth.addAuthStateListener(listener)
    }

    /** Invoke from a user-initiated Google button. The chooser also supports switching accounts. */
    suspend fun signIn(activity: Activity) {
        changes.withLock {
            val client = activity.getString(R.string.default_web_client_id)
            check(client.isNotBlank())
            val request = GetCredentialRequest.Builder()
                .addCredentialOption(GetSignInWithGoogleOption.Builder(client).build())
                .build()
            val credential = try {
                CredentialManager.create(activity).getCredential(activity, request).credential
            } catch (_: NoCredentialException) {
                throw NoGoogleAccount()
            }
            check(credential is CustomCredential &&
                credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL)
            val token = GoogleIdTokenCredential.createFrom(credential.data).idToken
            currentCoroutineContext().ensureActive()
            auth.signInWithCredential(GoogleAuthProvider.getCredential(token, null)).await()
            session.value = checkNotNull(googleUser())
        }
    }

    suspend fun signOut(context: Context) {
        changes.withLock {
            auth.signOut()
            session.value = null
            CredentialManager.create(context.applicationContext)
                .clearCredentialState(ClearCredentialStateRequest())
        }
    }

    override fun close() {
        auth.removeAuthStateListener(listener)
    }
}
