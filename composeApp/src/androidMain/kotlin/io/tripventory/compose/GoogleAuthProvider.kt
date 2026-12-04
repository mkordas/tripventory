package io.tripventory.compose

import android.app.Activity
import android.util.Base64
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import io.tripventory.shared.api.SessionClientPlatform
import io.tripventory.shared.api.SessionDeliveryMode
import org.json.JSONObject

internal class AndroidGoogleIdentitySource(
    private val activity: Activity,
    private val serverClientId: String
) : GoogleIdentitySource {
    private val credentialManager = CredentialManager.create(activity)

    override suspend fun restoreCredential(): GoogleSignInCredential? {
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

    override suspend fun signIn(languageTag: String): GoogleSignInCredential {
        require(serverClientId.endsWith(".apps.googleusercontent.com")) {
            "Set GOOGLE_WEB_CLIENT_ID to the Web OAuth client ID from Google Cloud Console."
        }
        val result = credentialManager.getCredential(activity, credentialRequest(authorizedOnly = false))
        return acceptCredential(result.credential)
    }

    override suspend fun signOut() {
        try {
            credentialManager.clearCredentialState(ClearCredentialStateRequest())
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Best-effort Credential Manager state cleanup.
        }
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

    private fun acceptCredential(rawCredential: androidx.credentials.Credential): GoogleSignInCredential {
        val credential = rawCredential as? CustomCredential
            ?: error("Google did not return an ID-token credential")
        require(credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
            "The selected credential is not a Google ID token"
        }
        val googleCredential = GoogleIdTokenCredential.createFrom(credential.data)
        // This payload decode is only for local metadata prior to exchange. API authorization
        // always verifies the Google ID token on the backend.
        val subject = decodeUnverifiedSubject(googleCredential.idToken)
        return GoogleSignInCredential(
            idToken = googleCredential.idToken,
            account = GoogleAccount(
                subject = subject,
                displayName = googleCredential.displayName,
                email = googleCredential.id
            )
        )
    }

    private fun decodeUnverifiedSubject(idToken: String): String {
        val payload = idToken.split('.').getOrNull(1)
            ?: error("Google returned an invalid ID token")
        val decoded = Base64.decode(payload, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
        return JSONObject(decoded.toString(Charsets.UTF_8)).optString("sub", "")
            .takeIf(String::isNotBlank)
            ?: error("Google ID token has no subject")
    }
}

class AndroidGoogleAuthProvider internal constructor(
    activity: Activity,
    serverClientId: String,
    sessionClient: AuthSessionClient,
    refreshTokenStore: RefreshTokenStore
) : GoogleAuthProvider by FirstPartySessionAuthProvider(
    identitySource = AndroidGoogleIdentitySource(activity, serverClientId),
    sessionClient = sessionClient,
    refreshTokenStore = refreshTokenStore,
    clientPlatform = SessionClientPlatform.ANDROID,
    deliveryMode = SessionDeliveryMode.BODY
) {
    constructor(activity: Activity, serverClientId: String) : this(
        activity = activity,
        serverClientId = serverClientId,
        sessionClient = KtorAuthSessionClient.create(),
        refreshTokenStore = AndroidEncryptedRefreshTokenStore(activity.applicationContext)
    )
}

actual fun platformGoogleAuthProvider(context: Any?, serverClientId: String?): GoogleAuthProvider? {
    val activity = context as? Activity ?: return null
    val clientId = serverClientId?.trim()?.takeIf { it.endsWith(".apps.googleusercontent.com") } ?: return null
    return AndroidGoogleAuthProvider(activity, clientId)
}
