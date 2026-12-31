package io.tripventory.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import io.tripventory.shared.api.FlightDetailTimesDto
import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.domain.parseInstantMillis

/** Private, memory-only projection. Drop the whole projection when the account or saved history changes. */
internal class FlightPulseSession {
    private val byFlight = mutableStateMapOf<String, PulseReading>()

    fun arrivals(history: List<SavedFlightOption>, now: Long): Map<String, Long> {
        if (byFlight.isEmpty()) return emptyMap()
        return history.mapNotNull { flight ->
            get(flight)?.takeIf { it.fresh(now) && flight.actualArrivalLocal == null }
                ?.revisedArrival?.let { flight.id to it }
        }.toMap()
    }

    operator fun get(flight: SavedFlightOption): PulseReading? =
        byFlight[flight.id]?.takeIf { it.rowVersion == flight.rowVersion && flight.status == "PLANNED" }

    fun record(flight: SavedFlightOption, data: FlightDetailTimesDto?) {
        if (flight.status != "PLANNED") return
        val received = data?.receivedAtUtc?.let(::parseInstantMillis)
        if (data == null || received == null) {
            byFlight.remove(flight.id)
            return
        }
        val prior = get(flight)
        if (prior != null && received <= prior.received) return
        if (data.departure?.let { it.iata != flight.originIata } == true ||
            data.arrival?.let { it.iata != flight.destinationIata } == true) return
        byFlight[flight.id] = PulseReading(flight.rowVersion, received, data.departure?.gate,
            data.revisedArrivalUtc?.let(::parseInstantMillis))
    }
}

internal data class PulseReading(val rowVersion: Long, val received: Long, val gate: String?, val revisedArrival: Long?) {
    fun fresh(now: Long) = now - received in 0L until 300_000L
}

internal val LocalPulseSession = compositionLocalOf<FlightPulseSession?> { null }

@Composable
internal fun rememberPulseSession(account: String, allowed: Boolean, history: List<SavedFlightOption>, pending: Boolean) =
    remember(account, allowed, history, pending) { if (allowed && !pending) FlightPulseSession() else null }

@Composable
internal fun pulseConnections(
    flights: List<SavedFlightOption>,
    airports: Map<String, io.tripventory.shared.api.AirportSnapshotEntryDto>,
): Map<String, FlightConnection> {
    val session = LocalPulseSession.current
    val now = pulseClock()
    val arrivals = remember(session, flights, now) { session?.arrivals(flights, now).orEmpty() }
    return remember(flights, airports, arrivals) { flightConnections(flights, airports, arrivals) }
}
