package io.tripventory.compose.story

import androidx.compose.runtime.staticCompositionLocalOf
import io.tripventory.compose.AccessTokenProvider
import io.tripventory.compose.GoogleAuthProvider
import io.tripventory.compose.GoogleLoginGeneration
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.RoadTripApi
import io.tripventory.compose.timeline.LogbookApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** One rendered story login. A same-subject re-login never reauthorizes an older recorder or API call. */
internal class StoryScope(
    private val provider: GoogleAuthProvider,
    private val generation: GoogleLoginGeneration?,
    private val accountNamespace: String,
) {
    val loginChanges get() = provider.loginGeneration
    // In-memory, single-use intent from the actual voice-entry control. A route
    // flag retained across relogin/deep-linking is not new microphone consent.
    private var voiceEntryRequested = false
    /** Browser-demo editing never grants use of the viewer's microphone. */
    fun canRecordVoice(): Boolean = current() && provider.currentAccountOrNull()?.isDemo == false

    fun requestVoiceEntry(): Boolean {
        if (!canRecordVoice()) return false
        voiceEntryRequested = true
        return true
    }
    fun consumeVoiceEntry(): Boolean {
        val requested = voiceEntryRequested
        voiceEntryRequested = false
        return requested && canRecordVoice()
    }

    fun owns(tokens: AccessTokenProvider?) = tokens === provider
    fun current(): Boolean = generation != null && generation.subject == accountNamespace &&
        provider.loginGeneration?.value === generation

    suspend fun ensureCurrent() {
        currentCoroutineContext().ensureActive()
        if (!current()) throw CancellationException("Story login changed")
    }

    /** Reuse the exact #1138 login-pinned transport for the review's place queries.
     * Its existing factory name reflects its first caller; the guard covers every request. */
    fun reviewApi(api: TravelDataApi): TravelDataApi? = generation?.takeIf { current() }?.let(api::forBoardingPassLogin)
    fun recordActionApi(api: TravelDataApi, currentAction: () -> Boolean): TravelDataApi? =
        generation?.takeIf { current() && currentAction() }?.let { api.forRecordActionLogin(it, currentAction) }

    suspend fun recordRoadTrips(api: RoadTripApi) = generation?.takeIf { current() }?.let { api.listForRecordLogin(it) }
    suspend fun recordEras(api: LogbookApi) = generation?.takeIf { current() }?.let { api.erasForRecordLogin(it) }

    val tokens = object : AccessTokenProvider {
        override suspend fun accessTokenOrNull(): String? {
            ensureCurrent()
            val token = provider.accessTokenOrNull()
            ensureCurrent()
            return token ?: throw CancellationException("Story login unavailable")
        }
        override suspend fun refreshAccessTokenAfterUnauthorized(failedToken: String?): String? {
            ensureCurrent()
            val token = provider.refreshAccessTokenAfterUnauthorized(failedToken)
            ensureCurrent()
            return token
        }
    }
}

/** A retained route flag is never enough to start authenticated recording. */
internal fun automaticStoryVoiceStart(startVoice: Boolean, scope: StoryScope?): Boolean =
    if (scope == null) startVoice else scope.consumeVoiceEntry() && startVoice

/** Null is the existing local/preview path without a Google provider, not an authenticated fallback. */
internal val LocalStoryScope = staticCompositionLocalOf<StoryScope?> { null }
