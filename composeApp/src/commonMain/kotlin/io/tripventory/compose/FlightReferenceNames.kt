package io.tripventory.compose

import io.tripventory.compose.resources.readBundledResourceBytes
import io.tripventory.shared.resources.Utf8Properties
import kotlinx.coroutines.CancellationException
import kotlinx.datetime.LocalDate

/**
 * Offline names for airline designators and aircraft type codes, bundled as flat `.properties` maps
 * (`composeResources/files/catalogue/`). An unknown code simply has no name: the UI then shows the bare code and never guesses.
 */
internal object FlightReferenceNames {
    private var airlines: Map<String, String> = emptyMap()
    private var aircraft: Map<String, String> = emptyMap()
    private var identities = FlightAirlineIdentities(emptyList())
    private var loaded = false

    private suspend fun <T> loadOrDefault(default: T, load: suspend () -> T): T = try {
        load()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        default
    }

    suspend fun ensureLoaded() {
        if (loaded) return
        airlines = loadOrDefault(emptyMap()) { Utf8Properties.parseStrict(readBundledResourceBytes("files/catalogue/airlines.properties").decodeToString()) }
        airlines = airlines + loadOrDefault(emptyMap()) { Utf8Properties.parseStrict(readBundledResourceBytes("files/catalogue/airline-icao-names.properties").decodeToString()) }
        aircraft = loadOrDefault(emptyMap()) { Utf8Properties.parseStrict(readBundledResourceBytes("files/catalogue/aircraft-types.properties").decodeToString()) }
        identities = loadOrDefault(FlightAirlineIdentities(emptyList())) { parseFlightAirlineIdentities(readBundledResourceBytes(AIRLINE_IDENTITY_PACK).decodeToString()) }
        val extra = loadOrDefault(FlightAirlineIdentities(emptyList())) {
            parseFlightAirlineIdentities(readBundledResourceBytes("files/catalogue/airline-brand-extra-identities.tsv").decodeToString())
        }
        identities = FlightAirlineIdentities(identities.carriers + extra.carriers)
        loaded = true
    }

    fun airlineIdentity(carrierCode: String?, flightNumber: String, departure: LocalDate?): ResolvedFlightCarrier? =
        identities.resolve(carrierCode, flightNumber, departure, airlines)

    /** The overview aggregates by code, without an individual flight date. Preserve the existing label where known. */
    fun airlineName(carrierCode: String?, flightNumber: String): String? {
        val code = airlineBrandCode(carrierCode, flightNumber) ?: return null
        return airlines[code] ?: identities.resolve(code, "", null)?.name
    }

    fun aircraftName(typeCode: String?): String? = typeCode?.uppercase()?.let { aircraft[it] }
}
