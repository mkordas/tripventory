package io.tripventory.compose

import kotlinx.coroutines.flow.StateFlow

/** Profile data is display-only. The backend identifies an account by Google's verified `sub` claim. */
data class GoogleAccount(
    /** Google ID-token `sub`; used only to partition local offline data. The backend verifies it. */
    val subject: String,
    val displayName: String?,
    val email: String?,
    val isDemo: Boolean = false,
) {
    init { require(subject.isNotBlank()) { "Google account subject must not be blank" } }
}

/** Opaque in-memory identity of one authenticated login. Same-subject re-login is a new object. */
class GoogleLoginGeneration(val subject: String)

/** Platform SDK adapter. Implementations return a verified session or Google ID token, never an email-based identity. */
interface GoogleAuthProvider : AccessTokenProvider {
    suspend fun restoreSession(): GoogleAccount?
    suspend fun signIn(languageTag: String = "en"): GoogleAccount
    suspend fun signOut()
    fun currentAccountOrNull(): GoogleAccount?
    /** Unknown implementations cannot authorize an account-bound boarding pass. */
    val loginGeneration: StateFlow<GoogleLoginGeneration?>? get() = null
    fun setOnSessionExpired(listener: (suspend () -> Unit)?) = Unit
}

/** The client ID is public configuration. Native platforms receive the shared Web/server client ID. */
expect fun platformGoogleAuthProvider(context: Any? = null, serverClientId: String? = null): GoogleAuthProvider?

internal interface DemoCodeEntry {
    suspend fun watchDemoSession()
    val demoAvailable: Boolean
    suspend fun enterDemo(strings: UiStrings): GoogleAccount?
}

/** Pending work keeps its original account even if the browser switches sign-in methods. */
internal class AccountBoundTokens(
    private val source: GoogleAuthProvider,
    private val expected: String?,
    private val expectedGeneration: GoogleLoginGeneration?,
) : GoogleAuthProvider by source {
    override fun currentAccountOrNull() = source.currentAccountOrNull()?.takeIf { it.subject == expected && expectedGeneration != null && source.loginGeneration?.value === expectedGeneration }

    private fun verify() {
        check(currentAccountOrNull() != null) { "Account changed" }
    }
    override suspend fun accessTokenOrNull(): String? {
        verify()
        return source.accessTokenOrNull().also { verify() }
    }
    override suspend fun refreshAccessTokenAfterUnauthorized(failedToken: String?): String? {
        verify()
        return source.refreshAccessTokenAfterUnauthorized(failedToken).also {
            if (it != null) verify()
        }
    }
}
