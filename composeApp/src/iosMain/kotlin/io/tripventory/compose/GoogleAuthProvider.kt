package io.tripventory.compose

import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.Foundation.NSBundle
import platform.Foundation.NSNotificationCenter
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private const val RESTORE_REQUEST = "Tripventory.GoogleSignIn.RestoreRequested"
private const val SIGN_IN_REQUEST = "Tripventory.GoogleSignIn.SignInRequested"
private const val SIGN_OUT_REQUEST = "Tripventory.GoogleSignIn.SignOutRequested"

/** Callback surface used by the tiny Swift host to bridge Google's native iOS SDK into Kotlin. */
object IosGoogleAuthCallbacks {
    private var restoreContinuation: CancellableContinuation<GoogleAccount?>? = null
    private var signInContinuation: CancellableContinuation<GoogleAccount>? = null
    private var idToken: String? = null
    private var account: GoogleAccount? = null
    private val _loginGeneration = MutableStateFlow<GoogleLoginGeneration?>(null)
    val loginGeneration = _loginGeneration.asStateFlow()

    suspend fun restoreSession(): GoogleAccount? = suspendCancellableCoroutine { continuation ->
        restoreContinuation = continuation
        continuation.invokeOnCancellation { if (restoreContinuation === continuation) restoreContinuation = null }
        NSNotificationCenter.defaultCenter.postNotificationName(RESTORE_REQUEST, null)
    }

    suspend fun signIn(): GoogleAccount = suspendCancellableCoroutine { continuation ->
        signInContinuation = continuation
        continuation.invokeOnCancellation { if (signInContinuation === continuation) signInContinuation = null }
        NSNotificationCenter.defaultCenter.postNotificationName(SIGN_IN_REQUEST, null)
    }

    fun completeRestore(idToken: String?, subject: String?, email: String?, displayName: String?, errorMessage: String?) {
        if (errorMessage != null || idToken.isNullOrBlank() || subject.isNullOrBlank()) {
            _loginGeneration.value = null
            this.idToken = null
            account = null
        } else {
            val current = _loginGeneration.value
            val replaceLogin = current?.subject != subject
            if (replaceLogin) _loginGeneration.value = null
            this.idToken = idToken
            account = GoogleAccount(subject!!, displayName, email)
            if (replaceLogin) _loginGeneration.value = GoogleLoginGeneration(requireNotNull(subject))
        }
        val continuation = restoreContinuation
        restoreContinuation = null
        if (continuation?.isActive == true) continuation.resume(account)
    }

    fun completeSignIn(idToken: String?, subject: String?, email: String?, displayName: String?, errorMessage: String?) {
        val continuation = signInContinuation
        signInContinuation = null
        if (errorMessage != null || idToken.isNullOrBlank() || subject.isNullOrBlank()) {
            if (continuation?.isActive == true) {
                continuation.resumeWithException(IllegalStateException(errorMessage ?: "Google did not return an ID token"))
            }
            return
        }
        _loginGeneration.value = null
        this.idToken = idToken
        val signedIn = GoogleAccount(subject!!, displayName, email)
        account = signedIn
        _loginGeneration.value = GoogleLoginGeneration(signedIn.subject)
        if (continuation?.isActive == true) continuation.resume(signedIn)
    }

    fun currentAccountOrNull(): GoogleAccount? = account
    fun currentIdTokenOrNull(): String? = idToken

    fun clearSession() {
        _loginGeneration.value = null
        idToken = null
        account = null
        NSNotificationCenter.defaultCenter.postNotificationName(SIGN_OUT_REQUEST, null)
    }
}

private class IosGoogleAuthProvider : GoogleAuthProvider {
    override val loginGeneration get() = IosGoogleAuthCallbacks.loginGeneration
    override fun currentAccountOrNull(): GoogleAccount? = IosGoogleAuthCallbacks.currentAccountOrNull()
    override suspend fun restoreSession(): GoogleAccount? = IosGoogleAuthCallbacks.restoreSession()
    override suspend fun signIn(languageTag: String): GoogleAccount = IosGoogleAuthCallbacks.signIn()
    override suspend fun accessTokenOrNull(): String? = IosGoogleAuthCallbacks.currentIdTokenOrNull()
    override suspend fun signOut() = IosGoogleAuthCallbacks.clearSession()
}

actual fun platformGoogleAuthProvider(context: Any?, serverClientId: String?): GoogleAuthProvider? {
    val bundle = NSBundle.mainBundle
    val iosClientId = bundle.objectForInfoDictionaryKey("GIDClientID") as? String
    val configuredServerClientId = bundle.objectForInfoDictionaryKey("GIDServerClientID") as? String
    return if (!iosClientId.isNullOrBlank() && !configuredServerClientId.isNullOrBlank()) {
        IosGoogleAuthProvider()
    } else null
}
