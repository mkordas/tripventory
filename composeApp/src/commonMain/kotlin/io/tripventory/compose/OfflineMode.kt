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
import io.tripventory.compose.common.ScreenStateNotice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.io.IOException

// Device-wide connectivity only. Never keep requests, account identifiers or responses here.
internal object OfflineMode {
    val disconnected = MutableStateFlow(false)
    val unreachable = MutableStateFlow(false)
    private val connectionChanges = MutableStateFlow(0L)
    val connectionEpoch: Long get() = connectionChanges.value

    fun browserOnline(online: Boolean) {
        if (disconnected.value == online) connectionChanges.update { it + 1 }
        unreachable.value = false
        disconnected.value = !online
    }
}

internal val LocalOffline = compositionLocalOf { false }

// An HTTP error still means the service is reachable. Cancellation and decoding errors say nothing about connectivity.
internal fun HttpClientConfig<*>.observeConnectivity() {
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
