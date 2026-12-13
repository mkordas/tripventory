package io.tripventory.shared.domain.wrapped

import io.tripventory.shared.domain.CountryRarity
import io.tripventory.shared.domain.RarityTier

/** The five domains of the Worldmark, outermost ring first. The order is fixed so the same emblem always reads the same way. */
enum class AtlasRingDomain { COUNTRIES, AIRPORTS, PLACES, SETS, AIRCRAFT }

/**
 * One ring of the Worldmark (TV-351). [collected] is null when the figure is unknown and [total] is null when the domain has no
 * known denominator; both draw an outlined ring, which is never the same picture as a known zero (an empty track). [tier] is the
 * user's rarest item in the domain; it only picks the colour and is never printed.
 */
data class AtlasRing(val domain: AtlasRingDomain, val collected: Int?, val total: Int?, val tier: RarityTier?) {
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

    fun of(input: WrappedInput): List<AtlasRing> {
        val countryCount = input.countries.size.takeIf { it > 0 } ?: input.countriesVisited
        val countryTier = input.countries.mapNotNull { CountryRarity.of(it.annualVisitors)?.tier }.maxOrNull()
        val airports = input.airports.size.takeIf { it > 0 || input.flights.isNotEmpty() }
        val sights = input.sights
        val visitedSights = sights.count { it.visited }
        val placeIds = input.places.map { it.id }.toSet().size
        // The curated top list is the only place denominator; visits outside it are not counted against it.
        val places = if (sights.isNotEmpty()) visitedSights else placeIds.takeIf { it > 0 }
        val sets = input.setProgress
        val completed = sets.filter { it.total > 0 && it.collected >= it.total }
        val types = input.flights.mapNotNull { it.aircraftType }.toSet().size
        return listOf(
            AtlasRing(AtlasRingDomain.COUNTRIES, countryCount, input.countriesTotal?.takeIf { it > 0 }, countryTier),
            AtlasRing(AtlasRingDomain.AIRPORTS, airports, null, input.airports.mapNotNull { it.tier }.maxOrNull()),
            AtlasRing(AtlasRingDomain.PLACES, places, sights.size.takeIf { it > 0 }, input.places.mapNotNull { it.tier }.maxOrNull()),
            AtlasRing(AtlasRingDomain.SETS, if (sets.isEmpty()) null else completed.size, sets.size.takeIf { it > 0 }, completed.mapNotNull { it.tier }.maxOrNull()),
            AtlasRing(AtlasRingDomain.AIRCRAFT, types.takeIf { it > 0 || input.flights.isNotEmpty() }, null, input.flights.mapNotNull { it.aircraftTier }.maxOrNull())
        )
    }

    /** True when at least one ring has something to show, so an empty history gets no emblem. */
    fun hasAnything(rings: List<AtlasRing>): Boolean = rings.any { (it.collected ?: 0) > 0 }
}
