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
    private var icaoNames: Map<String, String>? = null

    suspend fun aircraftCatalogue(): Map<String, String>? = lock.withLock {
        icaoNames ?: cancellableRunCatching {
            val text = readBundledResourceBytes("files/catalogue/aircraft-icao.properties").decodeToString()
            Utf8Properties.parseStrict(text).takeIf { it.isNotEmpty() }
        }.getOrNull()?.also { icaoNames = it }
    }

    fun icaoName(code: String): String? = icaoNames?.get(code)

    suspend fun ensureLoaded() = lock.withLock {
        if (snapshot != null) return@withLock
        try {
            suspend fun read(path: String): String {
                check(!OfflineMode.disconnected.value) { "Browser offline before reference read" }
                return readBundledResourceBytes(path).decodeToString()
            }
            val aircraft = Utf8Properties.parseStrict(read("files/catalogue/aircraft-types.properties"))
            val identities = parseFlightAirlineIdentities(read(AIRLINE_IDENTITY_PACK)).carriers
            val names = parseAirlineNameExceptions(read(AIRLINE_NAME_PACK), identities)
            snapshot = Snapshot(names.legacy, aircraft, FlightAirlineIdentities(identities, names.market, names.historical))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Bare designators remain visible; a subsequent load can retry the whole snapshot.
        }
    }

    fun airlineIdentity(carrierCode: String?, flightNumber: String, departure: LocalDate?): ResolvedFlightCarrier? =
        snapshot?.let { it.identities.resolve(carrierCode, flightNumber, departure, it.airlines) }
            ?: airlineBrandCode(carrierCode, flightNumber)?.let { ResolvedFlightCarrier(it, it, null) }

    /** Every airline with an identity of its own, or nothing while the catalogue cannot be read. */
    suspend fun carriers(): List<AirlineIdentity> {
        ensureLoaded()
        return snapshot?.identities?.carriers.orEmpty()
    }

    fun airlineName(carrierCode: String?, flightNumber: String): String? =
        airlineIdentity(carrierCode, flightNumber, null)?.name

    fun aircraftName(typeCode: String?): String? = typeCode?.uppercase()?.let { snapshot?.aircraft?.get(it) }
}
