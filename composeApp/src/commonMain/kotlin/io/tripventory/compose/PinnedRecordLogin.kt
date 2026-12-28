package io.tripventory.compose

import kotlinx.coroutines.CancellationException

/** Same login-pinned transport used by boarding-pass review and scoped record actions. */
internal suspend fun <T> withPinnedRecordLogin(
    provider: GoogleAuthProvider,
    checkLogin: suspend () -> Unit,
    block: suspend (String?) -> T,
): T {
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
