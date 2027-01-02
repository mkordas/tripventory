package io.tripventory.compose

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.ktor.client.HttpClientConfig
import io.ktor.client.plugins.HttpResponseValidator
import io.ktor.client.plugins.ResponseException
import io.ktor.client.plugins.api.Send
import io.ktor.client.plugins.api.createClientPlugin
import io.tripventory.compose.flight.journey.isRejectedJourneyTransport
import io.tripventory.compose.common.ScreenStateNotice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.io.IOException

// Device-wide connectivity only. Never keep requests, account identifiers or responses here.
internal object OfflineMode {
    val disconnected = MutableStateFlow(false)
    val unreachable = MutableStateFlow(false)

    fun browserOnline(online: Boolean) {
        unreachable.value = false
        disconnected.value = !online
    }
}

internal val LocalOffline = compositionLocalOf { false }

/** A technical message: a screen that shows an exception's text must replace this one. */
internal const val REJECTED_FETCH = "Fetch rejected"

// A browser reports an unreachable server as a Kotlin Error, which passes every `catch (Exception)` and takes
// the whole screen down. Make it the same IOException that Android and iOS throw.
private val RejectedFetchAsIOException = createClientPlugin("RejectedFetchAsIOException") {
    on(Send) { request ->
        try {
            proceed(request)
        } catch (error: Error) {
            if (!isRejectedJourneyTransport(error)) throw error
            throw IOException(REJECTED_FETCH, error)
        }
    }
}

/** For clients of other services, which must not change this app's own connectivity state. */
internal fun HttpClientConfig<*>.failLikeNativeWhenRejected() {
    install(RejectedFetchAsIOException)
}

// An HTTP error still means the service is reachable. Cancellation and decoding errors say nothing about connectivity.
internal fun HttpClientConfig<*>.observeConnectivity() {
    failLikeNativeWhenRejected()
    HttpResponseValidator {
        validateResponse { OfflineMode.unreachable.value = false }
        handleResponseExceptionWithRequest { cause, _ ->
            when (cause) {
                is CancellationException -> Unit
                is ResponseException -> OfflineMode.unreachable.value = false
                is IOException -> OfflineMode.unreachable.value = true
            }
        }
    }
}

@Composable
internal fun OfflineModeNotice() {
    if (!LocalOffline.current) return
    Surface(color = MaterialTheme.colorScheme.secondaryContainer) {
        ScreenStateNotice(
            LocalUiStrings.current.text(UiText.STATE_OFFLINE),
            Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            tag = "offline-mode"
        )
    }
}

// Token acquisition can suspend after the caller's last connectivity check.
internal fun requireOnlineAfterToken() {
    if (OfflineMode.disconnected.value) throw kotlinx.io.IOException("Browser offline")
}
