package io.tripventory.compose

import androidx.compose.runtime.*
import io.tripventory.shared.api.PulseDeviceDto
import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.domain.SavedFlightOption
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/** OS permission requests originate only in a user action. No tokens in navigation or saved app state. */
object FlightPulseDevice {
    private var request: (() -> Unit)? = null
    private var pending: CompletableDeferred<PulseDeviceDto?>? = null
    internal var link by mutableStateOf<String?>(null)
    internal val supported get() = request != null

    fun install(start: () -> Unit) { request = start }
    fun open(id: String) {
        if (id.matches(Regex("[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}"))) link = id
    }

    fun complete(id: String, platform: String, token: String) {
        pending?.complete(if (token.isBlank()) null else PulseDeviceDto(id, platform, token, "en"))
    }

    internal suspend fun subscribe(api: FlightApi, locale: String): Boolean {
        val start = request ?: return false
        if (pending != null) return false
        val result = CompletableDeferred<PulseDeviceDto?>()
        pending = result
        return try {
            start()
            val device = withTimeoutOrNull(45000) { result.await() } ?: return false
            api.registerPulse(device.copy(locale = locale))
        } finally { pending = null }
    }
}

@Composable
internal fun PulseNavigation(allowed: Boolean, flights: List<SavedFlightOption>, navigate: (AppRoute) -> Unit) {
    val id = FlightPulseDevice.link
    LaunchedEffect(id, allowed, flights) {
        if (id != null && allowed && flights.isNotEmpty()) {
            FlightPulseDevice.link = null
            if (flights.any { it.id == id && it.status == "PLANNED" }) navigate(AppRoute.FlightDetail(id))
        }
    }
}
