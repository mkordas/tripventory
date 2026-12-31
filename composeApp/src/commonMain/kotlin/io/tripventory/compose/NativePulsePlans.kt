package io.tripventory.compose

import androidx.compose.runtime.*
import io.tripventory.shared.api.PulseStateDto
import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.domain.parseInstantMillis
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
internal data class NativePulsePlan(
    val id: String, val title: String, val detail: String, val departure: Long, val end: Long,
    val expires: Long, val active: Boolean, val reminders: List<Int>,
)

object NativePulsePlans {
    internal data class ActivityRegistration(val flight: String, val id: String, val token: String) {
        override fun toString() = "ActivityRegistration(redacted)"
    }
    internal var registration by mutableStateOf<ActivityRegistration?>(null)
    fun registerActivity(flight: String, id: String, token: String) {
        registration = ActivityRegistration(flight,id,token)
    }
    private var render: ((String) -> Unit)? = null
    private var prompt: (() -> Unit)? = null
    private var permission: CompletableDeferred<Boolean>? = null
    internal val supported get() = render != null

    fun install(apply: (String) -> Unit, request: () -> Unit) {
        render = apply
        prompt = request
    }
    fun complete(granted: Boolean) { permission?.complete(granted) }

    internal suspend fun requestPermission(): Boolean {
        if (permission != null || !supported) return false
        val answer = CompletableDeferred<Boolean>()
        permission = answer
        return try {
            prompt?.invoke()
            withTimeoutOrNull(45000) { answer.await() } == true
        } finally { permission = null }
    }

    internal fun show(plans: List<NativePulsePlan>) { render?.invoke(Json.encodeToString(plans)) }
}

internal fun nativePlan(state: PulseStateDto, flight: SavedFlightOption, now: Long, strings: UiStrings): NativePulsePlan? {
    val p = state.preferences
    if (state.suspended || state.flightId != flight.id || flight.rowVersion != state.segmentVersion || flight.status != "PLANNED" ||
        flight.dateOnly || !p.alerts && p.reminderHours.isEmpty()) return null
    val plan = flight.scheduledDepartureInstant?.let(::parseInstantMillis) ?: return null
    val end = flight.scheduledArrivalInstant?.let(::parseInstantMillis) ?: return null
    val reading = state.reading
    if (end <= now || reading?.operationalStatus in setOf("CANCELLED","DIVERTED","RETURNED","ARRIVED")) return null
    val seen = (reading?.observedAtUtc ?: reading?.receivedAtUtc)?.let(::parseInstantMillis)
    val expires = if (seen == null) end else seen + 300000L
    val gate = reading?.departure?.gate?.takeIf { expires > now && p.disclose }
    val title = if (p.disclose) flight.flightNumber else "Tripventory"
    val detail = if (gate != null) strings.text(UiTextAviation.AIRPORT_GATE) + " " + gate else
        if (p.disclose) strings.text(UiTextAviation.FLIGHT_DETAIL_SCHEDULED) + " · " + flight.scheduledDepartureLocal.orEmpty()
        else strings.text(UiTextAviation.PULSE_ALERTS)
    return NativePulsePlan(flight.id, title, detail, plan, end, expires, p.enabled && p.alerts,
        p.reminderHours.filter { plan - it * 3600000L > now })
}

@Composable
internal fun NativePlanEffect(account: String, session: FlightPulseSession?) {
    if (!NativePulsePlans.supported) return

    val strings = LocalUiStrings.current
    val now = pulseClock()
    val states = session?.states?.toMap().orEmpty()
    val ready = session?.hydrated == true
    val registration = NativePulsePlans.registration
    LaunchedEffect(session, registration, ready) {
        if (registration != null && ready && session?.states?.get(registration.flight)?.preferences?.alerts == true) {
            try {
                if (session.api?.registerPulse(io.tripventory.shared.api.PulseDeviceDto(registration.id,
                        "ACTIVITY",registration.token,strings.language.code,registration.flight)) == true &&
                    NativePulsePlans.registration == registration) NativePulsePlans.registration = null
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { /* APNs alert fallback */ }
        }
    }
    LaunchedEffect(account, session, states, ready, strings, now / 60000L) {
        if (session != null && ready) {
            val plans = session.history.mapNotNull { flight ->
                states[flight.id]?.let { nativePlan(it, flight, now, strings) }
            }.sortedBy { it.departure }
            NativePulsePlans.show(plans)
        }
    }
}
