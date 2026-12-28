package io.tripventory.compose

import io.tripventory.shared.api.AuthSessionResponseDto
import io.tripventory.shared.api.SessionClientPlatform
import io.tripventory.shared.api.SessionDeliveryMode
import io.tripventory.shared.auth.SessionTokenRules
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Clock

data class GoogleSignInCredential(
    val idToken: String,
    val account: GoogleAccount
)

/** Platform-specific Google Sign-In adapter returning an unexchanged Google ID token. */
interface GoogleIdentitySource {
    suspend fun restoreCredential(): GoogleSignInCredential?
    suspend fun signIn(languageTag: String = "en"): GoogleSignInCredential
    suspend fun signOut()
}

/** Platform-specific storage for a native refresh token. Web keeps refresh tokens in HttpOnly cookies. */
interface RefreshTokenStore {
    fun read(): String?
    fun write(refreshToken: String)
    fun clear()
}

object NoOpRefreshTokenStore : RefreshTokenStore {
    override fun read(): String? = null
    override fun write(refreshToken: String) = Unit
    override fun clear() = Unit
}

class InMemoryRefreshTokenStore(initial: String? = null) : RefreshTokenStore {
    private var token: String? = initial
    override fun read(): String? = token
    override fun write(refreshToken: String) { token = refreshToken }
    override fun clear() { token = null }
}

/**
 * Coordinates Google Sign-In with Tripventory's first-party rotating refresh-token session API.
 * Access tokens stay in memory only; refresh tokens live either in an HttpOnly cookie (Web)
 * or encrypted platform storage (Android). A mutex serializes rotations across concurrent requests.
 */
class FirstPartySessionAuthProvider(
    private val identitySource: GoogleIdentitySource,
    private val sessionClient: AuthSessionClient,
    private val refreshTokenStore: RefreshTokenStore,
    private val clientPlatform: SessionClientPlatform,
    private val deliveryMode: SessionDeliveryMode,
    private val nowEpochMillis: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val refreshSkewMillis: Long = SessionTokenRules.DEFAULT_REFRESH_SKEW_MILLIS
) : GoogleAuthProvider {
    private val mutex = Mutex()
    private var account: GoogleAccount? = null
    private var loginSessionId: String? = null
    private val _loginGeneration = MutableStateFlow<GoogleLoginGeneration?>(null)
    override val loginGeneration = _loginGeneration.asStateFlow()
    private var accessToken: String? = null
    private var accessTokenExpiresAtMillis: Long? = null
    private val onSessionExpired = MutableStateFlow<(suspend () -> Unit)?>(null)

    override fun setOnSessionExpired(listener: (suspend () -> Unit)?) {
        onSessionExpired.value = listener
    }

    override fun currentAccountOrNull(): GoogleAccount? = account

    override suspend fun restoreSession(): GoogleAccount? = mutex.withLock {
        val currentAccount = account
        val currentToken = accessToken
        if (currentAccount != null && currentToken != null &&
            !SessionTokenRules.shouldRefreshAccessToken(nowEpochMillis(), accessTokenExpiresAtMillis, refreshSkewMillis)
        ) {
            return@withLock currentAccount
        }

        val canTryRefresh = deliveryMode == SessionDeliveryMode.COOKIE || !refreshTokenStore.read().isNullOrBlank()
        if (canTryRefresh) {
            try {
                val refreshed = sessionClient.refresh(
                    refreshToken = if (deliveryMode == SessionDeliveryMode.BODY) refreshTokenStore.read() else null,
                    deliveryMode = deliveryMode
                )
                return@withLock applySession(refreshed)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: ApiCallException) {
                if (error.statusCode == 401 || error.statusCode == 403) {
                    clearLocalSession(clearStoredRefreshToken = true)
                } else {
                    // Keep persisted refresh token on transient server failure so connectivity recovery works.
                    clearLocalSession(clearStoredRefreshToken = false)
                    return@withLock null
                }
            } catch (_: Exception) {
                // Offline startup: preserve persisted refresh token instead of logging the user out permanently.
                clearLocalSession(clearStoredRefreshToken = false)
                return@withLock null
            }
        }

        val restoredCredential = try {
            identitySource.restoreCredential()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        } ?: return@withLock null

        return@withLock try {
            val exchanged = sessionClient.exchangeGoogleIdToken(
                idToken = restoredCredential.idToken,
                clientPlatform = clientPlatform,
                deliveryMode = deliveryMode
            )
            applySession(exchanged, newLogin = true)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            clearLocalSession(clearStoredRefreshToken = false)
            null
        }
    }

    override suspend fun signIn(languageTag: String): GoogleAccount {
        val credential = identitySource.signIn(languageTag)
        val exchanged = sessionClient.exchangeGoogleIdToken(
            idToken = credential.idToken,
            clientPlatform = clientPlatform,
            deliveryMode = deliveryMode
        )
        return mutex.withLock { applySession(exchanged, newLogin = true) }
    }

    override suspend fun accessTokenOrNull(): String? {
        val snapshotToken = accessToken
        val snapshotExpiry = accessTokenExpiresAtMillis
        if (snapshotToken != null && !SessionTokenRules.shouldRefreshAccessToken(nowEpochMillis(), snapshotExpiry, refreshSkewMillis)) {
            return snapshotToken
        }

        var expiredCallback: (suspend () -> Unit)? = null
        val resolved = mutex.withLock {
            val currentToken = accessToken
            if (currentToken != null && !SessionTokenRules.shouldRefreshAccessToken(nowEpochMillis(), accessTokenExpiresAtMillis, refreshSkewMillis)) {
                return@withLock currentToken
            }
            val result = refreshLocked()
            if (result.expired) {
                expiredCallback = onSessionExpired.value
                null
            } else {
                result.accessToken ?: currentToken
            }
        }
        expiredCallback?.invoke()
        return resolved
    }

    override suspend fun refreshAccessTokenAfterUnauthorized(failedToken: String?): String? {
        var expiredCallback: (suspend () -> Unit)? = null
        val resolved = mutex.withLock {
            val currentToken = accessToken
            if (currentToken != null && currentToken != failedToken &&
                !SessionTokenRules.shouldRefreshAccessToken(nowEpochMillis(), accessTokenExpiresAtMillis, refreshSkewMillis)
            ) {
                return@withLock currentToken
            }
            val result = refreshLocked()
            if (result.expired) {
                expiredCallback = onSessionExpired.value
                null
            } else {
                result.accessToken
            }
        }
        expiredCallback?.invoke()
        return resolved
    }

    override suspend fun signOut() {
        val (storedRefresh, currentAccess) = mutex.withLock {
            val pair = (if (deliveryMode == SessionDeliveryMode.BODY) refreshTokenStore.read() else null) to accessToken
            clearLocalSession(clearStoredRefreshToken = true)
            pair
        }
        try {
            sessionClient.logout(storedRefresh, currentAccess, allSessions = false)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Local session state is already cleared; network failure must not trap the user signed in.
        }
        try {
            identitySource.signOut()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Best-effort delegate sign-out.
        }
    }

    private suspend fun refreshLocked(): RefreshOutcome {
        val storedRefresh = if (deliveryMode == SessionDeliveryMode.BODY) refreshTokenStore.read() else null
        if (deliveryMode == SessionDeliveryMode.BODY && storedRefresh.isNullOrBlank()) {
            clearLocalSession(clearStoredRefreshToken = true)
            return RefreshOutcome(accessToken = null, expired = true)
        }
        return try {
            val refreshed = sessionClient.refresh(storedRefresh, deliveryMode)
            applySession(refreshed)
            RefreshOutcome(accessToken = refreshed.accessToken, expired = false)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: ApiCallException) {
            if (error.statusCode == 401 || error.statusCode == 403) {
                clearLocalSession(clearStoredRefreshToken = true)
                RefreshOutcome(accessToken = null, expired = true)
            } else {
                RefreshOutcome(accessToken = null, expired = false)
            }
        } catch (_: Exception) {
            RefreshOutcome(accessToken = null, expired = false)
        }
    }

    private fun applySession(session: AuthSessionResponseDto, newLogin: Boolean = false): GoogleAccount {
        val signedIn = GoogleAccount(
            subject = session.account.subject,
            displayName = session.account.displayName,
            email = session.account.email
        )
        val previous = _loginGeneration.value
        val replaceLogin = newLogin || previous?.subject != signedIn.subject || loginSessionId != session.sessionId
        if (replaceLogin) _loginGeneration.value = null
        accessToken = session.accessToken
        accessTokenExpiresAtMillis = SessionTokenRules.parseIsoUtcEpochMillis(session.accessTokenExpiresAt)
        account = signedIn
        if (deliveryMode == SessionDeliveryMode.BODY) {
            val rotatedRefresh = session.refreshToken?.takeIf(String::isNotBlank)
                ?: error("Session response omitted refresh token in BODY delivery mode")
            refreshTokenStore.write(rotatedRefresh)
        }
        loginSessionId = session.sessionId
        if (replaceLogin) _loginGeneration.value = GoogleLoginGeneration(signedIn.subject)
        return signedIn
    }

    private fun clearLocalSession(clearStoredRefreshToken: Boolean) {
        _loginGeneration.value = null
        loginSessionId = null
        accessToken = null
        accessTokenExpiresAtMillis = null
        account = null
        if (clearStoredRefreshToken) {
            refreshTokenStore.clear()
        }
    }

    private data class RefreshOutcome(val accessToken: String?, val expired: Boolean)
}
