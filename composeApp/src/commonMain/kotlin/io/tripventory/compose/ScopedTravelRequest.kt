package io.tripventory.compose

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal class ExploreRequestBinding(val login: GoogleLoginGeneration?, val connectionEpoch: Long)

internal fun captureExploreRequestBinding(
    accessTokens: AccessTokenProvider?, baseUrl: String, accountNamespace: String, allowed: () -> Boolean,
): ExploreRequestBinding? {
    // No token lookup, request or delayed continuation from a known-offline action.
    if (OfflineMode.disconnected.value || !allowed()) return null
    val connection = OfflineMode.connectionEpoch
    val login = when (val provider = accessTokens) {
        is GoogleAuthProvider -> provider.loginGeneration?.value?.takeIf { it.subject == accountNamespace }
            ?: return null
        null -> {
            if ((previewAccountNamespace(baseUrl) ?: "local") != accountNamespace) return null
            null
        }
        else -> return null
    }
    return ExploreRequestBinding(login, connection)
}

internal fun exploreRequestBindingCurrent(
    accessTokens: AccessTokenProvider?, baseUrl: String, expected: String?, login: GoogleLoginGeneration?,
    allowed: (() -> Boolean)?, connectionEpoch: Long?,
): Boolean {
    if (expected == null || allowed?.invoke() != true || OfflineMode.disconnected.value ||
        connectionEpoch != OfflineMode.connectionEpoch) return false
    return when (val provider = accessTokens) {
        is GoogleAuthProvider -> login != null && provider.loginGeneration?.value === login && login.subject == expected
        null -> login == null && (previewAccountNamespace(baseUrl) ?: "local") == expected
        else -> false
    }
}

internal suspend fun checkSharingAccount(accessTokens: AccessTokenProvider?, baseUrl: String, expected: String) {
    currentCoroutineContext().ensureActive()
    val current = when (val provider = accessTokens) {
        is GoogleAuthProvider -> provider.currentAccountOrNull()?.subject
        null -> previewAccountNamespace(baseUrl) ?: "local"
        else -> null // A dynamic provider without an authenticated subject cannot authorize this private route.
    }
    if (current != expected) throw CancellationException("Sharing account changed")
}

internal suspend fun checkExploreAccount(current: () -> Boolean) {
    currentCoroutineContext().ensureActive()
    if (!current()) throw CancellationException("Explore login, read generation or connection changed")
}

/** Both a success and an error belong to the same account/authority as the request. */
internal suspend fun <T> scopedTravelRequest(
    accessTokens: AccessTokenProvider?,
    checkCurrent: suspend () -> Unit,
    unavailable: String,
    call: suspend (AccessTokenProvider?, suspend (String?) -> T) -> T,
    block: suspend (String?) -> T,
): T {
    checkCurrent()
    val scopedTokens = accessTokens?.let { provider ->
        object : AccessTokenProvider {
            override suspend fun accessTokenOrNull(): String? {
                checkCurrent()
                val token = provider.accessTokenOrNull()
                checkCurrent()
                return token ?: throw CancellationException(unavailable)
            }

            override suspend fun refreshAccessTokenAfterUnauthorized(failedToken: String?): String? {
                checkCurrent()
                val token = provider.refreshAccessTokenAfterUnauthorized(failedToken)
                checkCurrent()
                return token
            }
        }
    }
    try {
        return call(scopedTokens) { token ->
            checkCurrent()
            try { block(token) } finally { checkCurrent() }
        }
    } finally { checkCurrent() }
}

/** Pin the original login (not just subject) across token lookup, refresh and response. */
internal suspend fun <T> boardingPassCall(accessTokens: AccessTokenProvider?, generation: GoogleLoginGeneration, block: suspend (String?) -> T): T {
    val provider = accessTokens as? GoogleAuthProvider ?: throw CancellationException("Import login unavailable")
    suspend fun checkLogin() = ensureBoardingPassLogin(accessTokens, generation)
    checkLogin()
    val scopedTokens = object : AccessTokenProvider {
        override suspend fun accessTokenOrNull(): String? {
            checkLogin()
            val token = provider.accessTokenOrNull()
            checkLogin()
            return token ?: throw CancellationException("Import login unavailable")
        }
        override suspend fun refreshAccessTokenAfterUnauthorized(failedToken: String?): String? {
            checkLogin()
            val token = provider.refreshAccessTokenAfterUnauthorized(failedToken)
            checkLogin()
            return token
        }
    }
    try {
        return withAccessTokenRetry(scopedTokens) { token ->
            checkLogin()
            try { block(token) } finally { checkLogin() }
        }
    } finally { checkLogin() }
}

internal suspend fun ensureBoardingPassLogin(accessTokens: AccessTokenProvider?, generation: GoogleLoginGeneration) {
    currentCoroutineContext().ensureActive()
    if ((accessTokens as? GoogleAuthProvider)?.loginGeneration?.value !== generation)
        throw CancellationException("Import login changed")
}
