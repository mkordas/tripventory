package io.tripventory.compose.founder

import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import io.tripventory.compose.AccessTokenProvider
import io.tripventory.compose.ApiCallException
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.OfflineMode
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextFounder
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.common.EmptyState
import io.tripventory.compose.common.LoadingState
import io.tripventory.compose.common.RetryState
import io.tripventory.compose.common.ScreenStateNotice
import io.tripventory.compose.common.UserFacingError
import io.tripventory.compose.common.userFacingError
import io.tripventory.shared.api.FounderMarkedPlacesDto
import io.tripventory.shared.api.FounderViewerPreferenceDto
import io.tripventory.shared.domain.AppRoute
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal enum class FounderSection(val segment: String, val apiPath: String = "") {
    JOURNEY("journey", "journeys"), COLLECTION("collection", "collections"), STORY("story", "stories"), COMPARE("compare"), STUDIO("studio");

    companion object {
        fun of(route: AppRoute.Founder): FounderSection? = entries.firstOrNull { it.segment == route.section }
    }
}

/** What founder surfaces need, wherever they sit in the app. */
internal class FounderScope(val api: FounderApi, val navigate: (AppRoute) -> Unit, val back: () -> Unit) {
    /** Only scroll positions are retained; published content always needs a new authorized read. */
    val scrolls = mutableMapOf<AppRoute.Founder, ScrollState>()
    /** Order of the Studio's review queue, for "Next place". */
    var studioQueue: List<String> = emptyList()
    /** False for an invited editor. It only hides buttons; the server decides. */
    var canPublish by mutableStateOf(true)

    /** The traveller's own choice from their account. Null until it is known; nothing of his is hidden or hinted before that. */
    var preference by mutableStateOf<FounderViewerPreferenceDto?>(null)
        private set
    val hidden: Boolean get() = preference?.hidden == true

    suspend fun loadPreference() { cancellableRunCatching { api.preference() }.onSuccess { preference = it } }
    suspend fun loadMarked(): FounderMarkedPlacesDto = cancellableRunCatching { api.markedPlaces() }.getOrDefault(FounderMarkedPlacesDto())
    suspend fun savePreference(value: FounderViewerPreferenceDto) { preference = api.savePreference(value) }
}

/** Null in isolated previews and tests: the byline still names the author, without a link to the profile. */
internal val LocalFounder = staticCompositionLocalOf<FounderScope?> { null }

@Composable
internal fun rememberFounderScope(
    tokens: AccessTokenProvider?, language: String, accountNamespace: String, navigate: (AppRoute) -> Unit, back: () -> Unit,
): FounderScope {
    val api = remember(tokens, language, accountNamespace) { KtorFounderApi.create(tokens, language) }
    DisposableEffect(api) { onDispose { api.close() } }
    val go by rememberUpdatedState(navigate)
    val leave by rememberUpdatedState(back)
    val scope = remember(api) { FounderScope(api, { go(it) }, { leave() }) }
    LaunchedEffect(scope) { scope.loadPreference() }
    return scope
}

internal sealed interface FounderLoad<out T> {
    data object Loading : FounderLoad<Nothing>
    data object Missing : FounderLoad<Nothing>
    data class Failed(val error: UserFacingError) : FounderLoad<Nothing>
    data class Ready<T>(val value: T) : FounderLoad<T>
}

/** Loads one page and shows its loading, missing and failed states. [content] can replace the value after an edit. */
@Composable
internal fun <T : Any> FounderLoader(key: Any?, load: suspend () -> T, onlineOnly: Boolean = false, before: @Composable () -> Unit = {}, onLoadRejected: () -> Unit = {}, content: @Composable (value: T, replace: (T) -> Unit, reload: () -> Unit) -> Unit) {
    val strings = LocalUiStrings.current
    if (onlineOnly) {
        val disconnected by OfflineMode.disconnected.collectAsState()
        if (disconnected) {
            before()
            ScreenStateNotice(strings.text(UiText.STATE_OFFLINE), tag = "founder-offline")
            return
        }
    }
    var attempt by remember(key) { mutableIntStateOf(0) }
    var state by remember(key) { mutableStateOf<FounderLoad<T>>(FounderLoad.Loading) }
    val reject by rememberUpdatedState(onLoadRejected)
    LaunchedEffect(key, attempt) {
        val result = cancellableRunCatching { load() }
        currentCoroutineContext().ensureActive()
        if (onlineOnly && OfflineMode.disconnected.value) return@LaunchedEffect
        result.fold(
            { state = FounderLoad.Ready(it) },
            { error ->
                reject()
                state = if ((error as? ApiCallException)?.statusCode == 404) FounderLoad.Missing
                else FounderLoad.Failed(userFacingError(error, strings.text(UiTextFounder.LOAD_FAILED)))
            },
        )
    }
    if (state !is FounderLoad.Ready) before()
    when (val current = state) {
        FounderLoad.Loading -> LoadingState(tag = "founder-loading")
        FounderLoad.Missing -> EmptyState(Modifier, message = strings.text(UiTextFounder.UNPUBLISHED))
        is FounderLoad.Failed -> RetryState(current.error, onRetry = { state = FounderLoad.Loading; attempt++ }, quiet = true)
        is FounderLoad.Ready -> content(current.value, { state = FounderLoad.Ready(it) }, { if (onlineOnly) state = FounderLoad.Loading; attempt++ })
    }
}
