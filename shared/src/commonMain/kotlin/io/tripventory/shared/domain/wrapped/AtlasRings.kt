package io.tripventory.shared.domain.wrapped

import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.offline.airports.FlightEndpoints
import io.tripventory.shared.offline.airports.VisitedAirports
import io.tripventory.shared.domain.CountryRarity
import io.tripventory.shared.domain.RarityTier

/** The five domains of the Worldmark, outermost ring first. The order is fixed so the same emblem always reads the same way. */
enum class AtlasRingDomain { COUNTRIES, AIRPORTS, PLACES, SETS, AIRCRAFT }

/**
 * One ring of the Worldmark (TV-351). [collected] is null when the figure is unknown and [total] is null when the domain has no
 * known denominator; both draw an outlined ring, which is never the same picture as a known zero (an empty track). [tier] is the
 * user's rarest item in the domain; it only picks the colour and is never printed.
 */
data class AtlasRing(
    val domain: AtlasRingDomain, val collected: Int?, val total: Int?, val tier: RarityTier?,
    /** Positive evidence may exist even when an exact total cannot be established. */
    val observed: Boolean = (collected ?: 0) > 0
) {
    /** Collected share of the denominator, capped at 100 %; null for an outlined ring (unknown figure or denominator). */
    val fraction: Float?
        get() = if (collected == null || total == null || total <= 0) null
        else (collected.toFloat() / total).coerceIn(0f, 1f)

    /** Degrees of the filled arc, 0..360; an outlined ring has none. */
    val sweepDegrees: Float get() = (fraction ?: 0f) * FULL_TURN

    companion object { const val FULL_TURN = 360f }
}

/** Pure, read-time (Tier B) projection of [WrappedInput] to the Worldmark rings; same counts always give the same geometry. */
object AtlasRings {
    /** Ring radii as fractions of the emblem radius, outermost first, so the geometry is shared by the preview and the export. */
    fun radiusFraction(index: Int, count: Int = AtlasRingDomain.entries.size): Float = 1f - index * (0.62f / count.coerceAtLeast(1))

    fun recordedTypes(input: WrappedInput): Set<String> = input.flights.mapNotNullTo(linkedSetOf()) {
        it.aircraftType?.trim()?.uppercase()?.takeIf(String::isNotEmpty)
    }

    fun of(input: WrappedInput): List<AtlasRing> {
        val countryCount = if (input.motionCoverage.countries != WrappedReadCoverage.UNAVAILABLE || input.countries.isNotEmpty()) {
            input.countries.size
        } else input.countriesVisited
        val countryTier = input.countries.mapNotNull { CountryRarity.of(it.annualVisitors)?.tier }.maxOrNull()
        // Count distinct recorded endpoints, not catalogue rows (IATA codes can be reused).
        val codes = input.flights.flatMap { listOf(it.originCode, it.destinationCode) }
            .map { it.trim().uppercase() }.filter { it.isNotEmpty() }.toSet()
        val airports = codes.size.takeIf { input.motionCoverage.timedFlights != WrappedReadCoverage.UNAVAILABLE || codes.isNotEmpty() }
        val airportTier = input.airports.filter { it.code.trim().uppercase() in codes }
            .groupBy { it.code.trim().uppercase() }.values.filter { it.size == 1 }
            .mapNotNull { it.single().tier }.maxOrNull()
        val sights = input.sights
        val visitedSights = sights.count { it.visited }
        // The curated list defines the entire ring, including its rarity. Never substitute arbitrary attractions.
        val places = visitedSights.takeIf { sights.isNotEmpty() }
        val sets = input.setProgress
        val completed = sets.filter { it.collectedKnown && it.total > 0 && it.collected >= it.total }
        val setsKnown = input.worldmarkSetsComplete != false && sets.isNotEmpty() && sets.all { it.collectedKnown && it.total > 0 }
        val catalogue = input.aircraftCatalogue
        val recorded = recordedTypes(input)
        val types = when {
            catalogue == null -> recorded.size
            catalogue.isEmpty() -> null
            else -> recorded.count { it in catalogue }
        }
        // Count documented types only. An available history with no codes has zero documented types.
        val hasFlightData = input.motionCoverage.timedFlights != WrappedReadCoverage.UNAVAILABLE || recorded.isNotEmpty()
        return listOf(
            AtlasRing(AtlasRingDomain.COUNTRIES, countryCount, input.countriesTotal?.takeIf { it > 0 }, countryTier),
            input.worldmarkAirportRing ?: AtlasRing(AtlasRingDomain.AIRPORTS, airports, null, airportTier),
            AtlasRing(AtlasRingDomain.PLACES, places, sights.size.takeIf { it > 0 }, sights.filter { it.visited }.mapNotNull { it.tier }.maxOrNull()),
            AtlasRing(AtlasRingDomain.SETS, completed.size.takeIf { setsKnown }, sets.size.takeIf { setsKnown }, completed.mapNotNull { it.tier }.maxOrNull(), observed = completed.isNotEmpty()),
            AtlasRing(AtlasRingDomain.AIRCRAFT, types.takeIf { hasFlightData }, catalogue?.size?.takeIf { it > 0 },
                input.flights.filter { catalogue == null || it.aircraftType?.trim()?.uppercase() in catalogue }
                    .mapNotNull { it.aircraftTier }.maxOrNull(), observed = recorded.isNotEmpty())
        )
    }

    /**
     * Resolve recorded flight endpoints and explicit ground visits to airport identities. Missing or ambiguous
     * historical codes cannot establish an exact identity count. Never count unrelated city/country visits.
     */
    fun airportRing(
        catalogue: List<AirportSnapshotEntryDto>, flights: List<FlightEndpoints>, groundIds: Set<String>, complete: Boolean
    ): AtlasRing = airportEvidence(catalogue, flights, groundIds, complete).ring

    data class AirportEvidence(val ring: AtlasRing, val ids: Set<String>)

    /** The detail list and the counter share one resolution, including ground-only and diverted visits. */
    fun airportEvidence(
        catalogue: List<AirportSnapshotEntryDto>, flights: List<FlightEndpoints>, groundIds: Set<String>, complete: Boolean
    ): AirportEvidence {
        val completed = flights.filter { it.status == "COMPLETED" || it.status == "DIVERTED" }
        val byCode = catalogue.groupBy { it.iataCode.trim().uppercase() }
        val codes = completed.flatMap { listOf(it.originIata, it.actualDestinationIata ?: it.destinationIata) }
            .map { it.trim().uppercase() }.toSet()
        // Direct visit identities are already known even if a catalogue row is missing.
        val uniqueCodes = byCode.filterValues { rows -> rows.map { it.geoEntityId }.distinct().size == 1 }
        val exact = complete && codes.all { it.isNotEmpty() && it in uniqueCodes }
        val uniqueCatalogue = uniqueCodes.values.flatten()
        val ids = VisitedAirports.ids(uniqueCatalogue, completed, groundIds)
        val tier = catalogue.filter { it.geoEntityId in ids && !it.isVaulted }
            .mapNotNull { row -> RarityTier.entries.firstOrNull { it.name == row.rarityTier } }.maxOrNull()
        val ring = AtlasRing(AtlasRingDomain.AIRPORTS, ids.size.takeIf { exact }, null, tier,
            observed = completed.isNotEmpty() || groundIds.isNotEmpty())
        return AirportEvidence(ring, ids)
    }

    /** True when at least one ring has something to show, so an empty history gets no emblem. */
    fun hasAnything(rings: List<AtlasRing>): Boolean = rings.any { it.observed }
}
