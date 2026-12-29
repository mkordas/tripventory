package io.tripventory.geography.application

import io.tripventory.geography.domain.Airport
import io.tripventory.shared.api.PublishedSightScore
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.offline.airports.AirportRarityAssessment
import io.tripventory.shared.offline.airports.AirportRarityInputs
import io.tripventory.shared.offline.airports.AirportRarityV2
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.security.MessageDigest
import java.util.UUID

/** All airports usable as flight endpoints, with a content-derived [version] so clients can skip an unchanged download. */
data class AirportSnapshot(
    val version: String,
    val airports: List<Airport>,
    val scores: Map<UUID, PublishedSightScore> = emptyMap()
)

@Service
class AirportSnapshotService(
    private val catalog: AirportCatalog,
    /** How long a built snapshot is reused; 0 disables the cache. Imports and passenger reconciles invalidate it at once. */
    @org.springframework.beans.factory.annotation.Value("\${tripventory.airports.snapshot-cache-seconds:60}")
    private val cacheSeconds: Long = 0,
    private val airportScores: AirportScores = AirportScores { emptyMap() }
) {
    private data class Cached(val snapshot: AirportSnapshot, val builtAtNanos: Long)

    @Volatile
    private var cached: Cached? = null

    /** Drops the reused snapshot, for example after an airport import changed the catalogue. */
    fun invalidate() {
        cached = null
    }

    @Transactional(readOnly = true)
    fun snapshot(): AirportSnapshot {
        val now = System.nanoTime()
        cached?.takeIf { cacheSeconds > 0 && now - it.builtAtNanos < cacheSeconds * 1_000_000_000L }?.let { return it.snapshot }
        val airports = catalog.listIataAirports()
            .filter { !it.iataCode.isNullOrBlank() }
            .sortedWith(compareBy({ it.iataCode }, { it.geoEntityId }))
        val scores = airportScores.published()
        return AirportSnapshot(versionOf(airports, scores), airports, scores).also { cached = Cached(it, now) }
    }

    /** The IATA airports with these IDs, looked up by ID instead of building the full snapshot (`O(touched)`). */
    @Transactional(readOnly = true)
    fun airportsByIds(ids: Set<java.util.UUID>): List<Airport> =
        if (ids.isEmpty()) emptyList() else catalog.findByIds(ids).filter { !it.iataCode.isNullOrBlank() }

    companion object {
        /** AirportRarity v2 for the snapshot (Commercial Gate, Passenger Base, 150 km Hub Cap, Extremity Promotion, VAULTED). */
        fun assess(airport: Airport): AirportRarityAssessment = AirportRarityV2.assess(
            AirportRarityInputs(
                lifecycleStatus = airport.lifecycleStatus,
                annualPassengers = airport.annualPassengers,
                annualEnplanements = airport.annualEnplanements,
                scheduledService = airport.scheduledService,
                within150kmMajorHub = airport.within150kmMajorHub,
                elevationMeters = airport.elevationMeters,
                shortestCommercialRunwayMeters = airport.shortestCommercialRunwayMeters,
                unusualSurfaceCode = airport.unusualSurfaceCode,
                specialApproachCode = airport.specialApproachCode,
                vaultedHistoricTier = airport.vaultedHistoricTier?.let { name -> RarityTier.entries.firstOrNull { it.name == name } }
            )
        )

        /** First 16 hex characters of SHA-256 over every snapshot field, so any change to a listed airport changes the version. */
        fun versionOf(airports: List<Airport>, scores: Map<UUID, PublishedSightScore> = emptyMap()): String {
            val digest = MessageDigest.getInstance("SHA-256")
            // The score-coverage contract is part of the representation, including an empty catalogue.
            digest.update("published-score-coverage-v1\n".toByteArray(Charsets.UTF_8))
            airports.forEach { airport ->
                listOf(
                    airport.geoEntityId, airport.iataCode, airport.icaoCode, airport.name, airport.cityName,
                    airport.countryName, airport.latitude, airport.longitude, airport.timeZoneId, airport.lifecycleStatus,
                    airport.annualPassengers, airport.passengersYear,
                    airport.annualEnplanements, airport.enplanementsYear, airport.enplanementsSource,
                    airport.scheduledService, airport.elevationMeters, airport.shortestCommercialRunwayMeters, airport.unusualSurfaceCode,
                    airport.within150kmMajorHub, airport.specialApproachCode, airport.vaultedHistoricTier,
                    scores[airport.geoEntityId]?.toString()
                ).forEach { field ->
                    // null and "" must differ, and length-prefixing keeps field boundaries unambiguous.
                    val encoded = field?.toString()?.let { "=${it.length}:$it" } ?: "~"
                    digest.update(encoded.toByteArray(Charsets.UTF_8))
                    digest.update(0x1f)
                }
                digest.update('\n'.code.toByte())
            }
            return digest.digest().joinToString("") { "%02x".format(it) }.take(16)
        }
    }
}
