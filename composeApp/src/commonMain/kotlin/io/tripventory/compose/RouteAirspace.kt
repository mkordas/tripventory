package io.tripventory.compose

import io.tripventory.compose.resources.readBundledResourceBytes
import io.tripventory.shared.api.FlightCandidateDto
import io.tripventory.shared.flight.FlightAirspace
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

// Manual and imported timed entries store only a number. Never substitute a provider's marketing
// carrier for a missing operating carrier on a possible codeshare.
internal fun FlightCandidateDto.routeOperator(): String? =
    operatingCarrierCode?.takeIf { it.isNotBlank() }
        ?: when (providerCode) {
            "MANUAL", "CSV_IMPORT", "ICS_IMPORT" -> airlineBrandCode(null, flightNumber)
            else -> null
        }

internal object RouteAirspace {
    private val lock = Mutex()
    var current: FlightAirspace? = null
        private set

    suspend fun load(): FlightAirspace? = lock.withLock {
        current?.let { return@withLock it }
        try {
            suspend fun read(file: String) = readBundledResourceBytes("files/catalogue/$file.tsv").decodeToString()
            FlightAirspace.parse(read("flight-airspace"), read("flight-operators"), read("flight-restrictions")).also { current = it }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null // Missing optional drawing data must never hide flights.
        }
    }
}
