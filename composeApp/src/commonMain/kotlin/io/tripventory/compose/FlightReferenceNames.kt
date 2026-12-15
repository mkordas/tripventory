package io.tripventory.compose

import io.tripventory.compose.resources.readBundledResourceBytes
import io.tripventory.shared.resources.Utf8Properties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.LocalDate

/** Offline immutable reference snapshot; retry if loading fails, without mixing partial catalogues. */
internal object FlightReferenceNames {
    private data class Snapshot(
        val airlines: Map<String, String>,
        val aircraft: Map<String, String>,
        val identities: FlightAirlineIdentities
    )
    private val lock = Mutex()
    private var snapshot: Snapshot? = null

    suspend fun ensureLoaded() = lock.withLock {
        if (snapshot != null) return@withLock
        try {
            suspend fun read(path: String) = readBundledResourceBytes(path).decodeToString()
            val airlines = Utf8Properties.parseStrict(read("files/catalogue/airlines.properties")) +
                Utf8Properties.parseStrict(read("files/catalogue/airline-icao-names.properties"))
            val aircraft = Utf8Properties.parseStrict(read("files/catalogue/aircraft-types.properties"))
            val base = parseFlightAirlineIdentities(read(AIRLINE_IDENTITY_PACK))
            val extra = parseFlightAirlineIdentities(read("files/catalogue/airline-brand-extra-identities.tsv"))
            val identities = base.carriers + extra.carriers
            val market = parseMarketCarriers(read("files/catalogue/airline-polish-market.tsv")) +
                parseMarketCarriers(read("files/catalogue/airline-remote-market.tsv"))
            require(identities.map { it.slug }.distinct().size == identities.size)
            val historical = parseHistoricalCarriers(read("files/catalogue/airline-recent-history.tsv"))
            snapshot = Snapshot(airlines, aircraft, FlightAirlineIdentities(identities, market, historical))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Bare designators remain visible; a subsequent load can retry the whole snapshot.
        }
    }

    fun airlineIdentity(carrierCode: String?, flightNumber: String, departure: LocalDate?): ResolvedFlightCarrier? =
        snapshot?.let { it.identities.resolve(carrierCode, flightNumber, departure, it.airlines) }
            ?: airlineBrandCode(carrierCode, flightNumber)?.let { ResolvedFlightCarrier(it, it, null) }

    fun airlineName(carrierCode: String?, flightNumber: String): String? {
        val code = airlineBrandCode(carrierCode, flightNumber) ?: return null
        val data = snapshot ?: return code
        return data.airlines[code] ?: data.identities.resolve(code, "", null)?.name
    }

    fun aircraftName(typeCode: String?): String? = typeCode?.uppercase()?.let { snapshot?.aircraft?.get(it) }
}
