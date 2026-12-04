package io.tripventory.compose

import android.app.Activity
import android.util.Base64
import org.json.JSONObject
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential

class AndroidGoogleAuthProvider(
    private val activity: Activity,
    private val serverClientId: String
) : GoogleAuthProvider {
    private val credentialManager = CredentialManager.create(activity)
    private var idToken: String? = null
    private var account: GoogleAccount? = null

    override fun currentAccountOrNull(): GoogleAccount? = account

    override suspend fun restoreSession(): GoogleAccount? {
        if (account != null && idToken != null) return account
        return try {
            val result = credentialManager.getCredential(activity, credentialRequest(authorizedOnly = true))
            acceptCredential(result.credential)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: androidx.credentials.exceptions.GetCredentialException) {
            // No previously authorized account is normal; the Compose login screen stays visible.
            null
        }
    }

    override suspend fun signIn(languageTag: String): GoogleAccount {
        require(serverClientId.endsWith(".apps.googleusercontent.com")) {
            "Set GOOGLE_WEB_CLIENT_ID to the Web OAuth client ID from Google Cloud Console."
        }
        val result = credentialManager.getCredential(activity, credentialRequest(authorizedOnly = false))
        return acceptCredential(result.credential)
    }

    private fun credentialRequest(authorizedOnly: Boolean): GetCredentialRequest {
        val option = GetGoogleIdOption.Builder()
            .setFilterByAuthorizedAccounts(authorizedOnly)
            .setServerClientId(serverClientId)
            .setAutoSelectEnabled(authorizedOnly)
            .build()
        return GetCredentialRequest.Builder()
            .addCredentialOption(option)
            .build()
    }

    private fun acceptCredential(rawCredential: androidx.credentials.Credential): GoogleAccount {
        val credential = rawCredential as? CustomCredential
            ?: error("Google did not return an ID-token credential")
        require(credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
            "The selected credential is not a Google ID token"
        }
        val googleCredential = GoogleIdTokenCredential.createFrom(credential.data)
        idToken = googleCredential.idToken
        // This payload decode is only for local outbox namespacing. API authorization never
        // trusts client-decoded claims; the backend verifies the ID-token signature and claims.
        val subject = decodeUnverifiedSubject(googleCredential.idToken)
        return GoogleAccount(
            subject = subject,
            displayName = googleCredential.displayName,
            email = googleCredential.id
        ).also { account = it }
    }

    private fun decodeUnverifiedSubject(idToken: String): String {
        val payload = idToken.split('.').getOrNull(1)
            ?: error("Google returned an invalid ID token")
        val decoded = Base64.decode(payload, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
        return JSONObject(decoded.toString(Charsets.UTF_8)).optString("sub", "")
            .takeIf(String::isNotBlank)
            ?: error("Google ID token has no subject")
    }

    override suspend fun accessTokenOrNull(): String? = idToken

    override suspend fun signOut() {
        runCatching { credentialManager.clearCredentialState(ClearCredentialStateRequest()) }
        idToken = null
        account = null
    }
}

actual fun platformGoogleAuthProvider(context: Any?, serverClientId: String?): GoogleAuthProvider? {
    val activity = context as? Activity ?: return null
    val clientId = serverClientId?.trim()?.takeIf { it.endsWith(".apps.googleusercontent.com") } ?: return null
    return AndroidGoogleAuthProvider(activity, clientId)
}
