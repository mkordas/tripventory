package io.tripventory.shared.flight.preview

import io.tripventory.shared.api.PlaceSnapshotEntryDto
import io.tripventory.shared.explore.AutoVisitMode
import io.tripventory.shared.explore.ExploreIndex
import io.tripventory.shared.explore.ExplorePlace
import io.tripventory.shared.explore.Geodesic
import io.tripventory.shared.explore.UnescoKind
import io.tripventory.shared.explore.isSunUp
import kotlinx.datetime.Instant
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

private const val TOP_CITIES = "WORLD_TOP_CITIES_250"

/** Build once per offline catalogue revision. Explore itself only indexes attractions. */
class WindowAdviceCatalogue(attractions: List<ExplorePlace>, rows: List<PlaceSnapshotEntryDto>) {
    private val byId = buildMap<String, ExplorePlace> {
        for (place in attractions) {
            if (catalogueRangeMeters(place) != null) put(place.id, place)
        }
        for (row in rows) {
            if (row.entityType != "CITY" || row.lifecycleStatus != "ACTIVE" || TOP_CITIES !in row.worldSetCodes) continue
            val city = ExplorePlace(
                id = row.geoEntityId, name = row.name, lat = row.latitude, lon = row.longitude,
                categoryCode = null, unescoKind = null, rarity = null, prominence = 1_000,
                countryIso3 = listOfNotNull(row.countryIso3), setCodes = row.worldSetCodes,
                artKey = null, componentCount = 0, componentPoints = emptyList(),
                autoVisit = AutoVisitMode.OFF, canRecordVisit = false,
            )
            if (city.isMappable) put(city.id, city)
        }
    }
    private val encounters = PreviewEncounters(ExploreIndex(byId.values.toList()))

    fun advice(input: PreviewInput): WindowAdviceResult =
        windowAdvice(input, encounters.closestPasses(input), byId)
}

enum class WindowAdviceVerdict { FIRM, LIKELY, DEPENDS, COMPARABLE, NO_SIGHTS }

enum class WindowAdviceSide { LEFT, RIGHT, NONE }

enum class WindowAdviceReason {
    SUNRISE,
    SUNSET,
    ESTIMATED_ROUTE,
    PLANNED_ROUTE,
    DEPENDS_ON_ROUTE,
    BOTH_SIDES_SIMILAR,
    NO_KNOWN_SIGHTS,
    KNOWN_SIGHTS_IN_DARKNESS,
}

data class WindowAdviceSight(
    val place: ExplorePlace,
    val pass: PreviewEncounter,
    val approximatePassUtc: Instant?,
    /** Global fraction over the known route parts, also for the optional solar check. */
    val distanceFraction: Double,
)

data class WindowAdviceResult(
    val verdict: WindowAdviceVerdict,
    val side: WindowAdviceSide,
    val leftSights: List<WindowAdviceSight>,
    val rightSights: List<WindowAdviceSight>,
    val belowSights: List<WindowAdviceSight>,
    val darkSights: List<WindowAdviceSight>,
    val reason: WindowAdviceReason,
    val daylightKnown: Boolean,
    val sunEvents: List<PreviewSunEvent> = emptyList(),
    val nightCitySights: List<WindowAdviceSight> = emptyList(),
)

internal data class WindowSideScores(val left: Double, val right: Double)

internal data class WindowSightScore(
    val placeId: String,
    val side: WindowAdviceSide,
    val score: Double,
)

internal data class WindowAdviceScores(
    val nominal: WindowSideScores,
    val movedLeft: WindowSideScores,
    val movedRight: WindowSideScores,
    val sightScores: List<WindowSightScore>,
)

/**
 * Advice for the canonical closest passes. The optional daylight resolver receives
 * the actual matched sight and its global route fraction, so TV-1208 can evaluate
 * the Sun at that point. With no valid UTC bounds the resolver is not invoked.
 * A null result is unknown, never darkness.
 */
fun windowAdvice(
    input: PreviewInput,
    encounters: List<PreviewEncounter>,
    placesById: Map<String, ExplorePlace>,
    inDaylight: ((WindowAdviceSight) -> Boolean?)? = null,
): WindowAdviceResult {
    val evaluated = evaluateSights(input, encounters, placesById, inDaylight)
    // Unknown daylight is not darkness. Preserve the no-clock advice model for
    // unknown sights, but never claim all relevant daylight is known.
    val visible = evaluated.filter { it.canBeSeen }
    val nightCities = visible.filter { it.isEligible && it.inDaylight == false }
        .sortedWith(sightOrder).map { it.sight }
    val events = PreviewSun.along(input)?.sunriseSunsetEvents.orEmpty()
    val dark = evaluated.filter { it.isEligible && !it.canBeSeen }
    val below = evaluated.filter { it.distanceMeters < MINIMUM_SIDE_METERS }
    val daylightKnown = input.utcBounds != null &&
        evaluated.filter { it.canContributeUnderAnyShift }.all { it.inDaylight != null }
    val left = visible
        .filter { it.isEligible && it.side == WindowAdviceSide.LEFT }
        .sortedWith(sightOrder)
        .map { it.sight }
    val right = visible
        .filter { it.isEligible && it.side == WindowAdviceSide.RIGHT }
        .sortedWith(sightOrder)
        .map { it.sight }

    val scores = windowAdviceScores(evaluated)
    val largerScore = maxOf(scores.nominal.left, scores.nominal.right)
    val gap = largerScore - minOf(scores.nominal.left, scores.nominal.right)
    val side = when {
        scores.nominal.left > scores.nominal.right -> WindowAdviceSide.LEFT
        scores.nominal.right > scores.nominal.left -> WindowAdviceSide.RIGHT
        else -> WindowAdviceSide.NONE
    }

    // Only break a close call when every directional event favours one window.
    val comparable = gap <= COMPARABLE_GAP_RATIO * largerScore + SCORE_TOLERANCE
    val solarSide = events.mapNotNull { it.windowSide }.distinct().singleOrNull()
    if (comparable && solarSide != null) {
        val event = events.first { it.windowSide == solarSide }
        return WindowAdviceResult(
            verdict = WindowAdviceVerdict.LIKELY,
            side = when (solarSide) {
                PreviewSunWindowSide.LEFT -> WindowAdviceSide.LEFT
                PreviewSunWindowSide.RIGHT -> WindowAdviceSide.RIGHT
            },
            leftSights = left,
            rightSights = right,
            belowSights = below.sortedWith(sightOrder).map { it.sight },
            darkSights = dark.sortedWith(sightOrder).map { it.sight },
            reason = if (event.rising) WindowAdviceReason.SUNRISE else WindowAdviceReason.SUNSET,
            daylightKnown = daylightKnown,
            sunEvents = events,
            nightCitySights = nightCities,
        )
    }

    if (largerScore == 0.0) {
        return WindowAdviceResult(
            verdict = WindowAdviceVerdict.NO_SIGHTS,
            side = WindowAdviceSide.NONE,
            leftSights = emptyList(),
            rightSights = emptyList(),
            belowSights = below.sortedWith(sightOrder).map { it.sight },
            darkSights = dark.sortedWith(sightOrder).map { it.sight },
            reason = if (dark.isNotEmpty() && input.utcBounds != null) {
                WindowAdviceReason.KNOWN_SIGHTS_IN_DARKNESS
            } else {
                WindowAdviceReason.NO_KNOWN_SIGHTS
            },
            daylightKnown = daylightKnown,
            sunEvents = events,
        )
    }

    val verdict = when {
        comparable -> WindowAdviceVerdict.COMPARABLE
        movedRouteKeepsSide(scores.movedLeft, side) &&
            movedRouteKeepsSide(scores.movedRight, side) -> WindowAdviceVerdict.FIRM
        movedRouteReversesSide(scores.movedLeft, side) ||
            movedRouteReversesSide(scores.movedRight, side) -> WindowAdviceVerdict.DEPENDS
        else -> WindowAdviceVerdict.LIKELY
    }
    val reason = when (verdict) {
        WindowAdviceVerdict.COMPARABLE -> WindowAdviceReason.BOTH_SIDES_SIMILAR
        WindowAdviceVerdict.DEPENDS -> WindowAdviceReason.DEPENDS_ON_ROUTE
        WindowAdviceVerdict.FIRM,
        WindowAdviceVerdict.LIKELY,
        -> if (input.pathKind == PreviewPathKind.FILED) {
            WindowAdviceReason.PLANNED_ROUTE
        } else {
            WindowAdviceReason.ESTIMATED_ROUTE
        }
        WindowAdviceVerdict.NO_SIGHTS -> WindowAdviceReason.NO_KNOWN_SIGHTS
    }
    return WindowAdviceResult(
        verdict = verdict,
        side = if (comparable) WindowAdviceSide.NONE else side,
        leftSights = left,
        rightSights = right,
        belowSights = below.sortedWith(sightOrder).map { it.sight },
        darkSights = dark.sortedWith(sightOrder).map { it.sight },
        reason = reason,
        daylightKnown = daylightKnown,
        sunEvents = events,
        nightCitySights = nightCities,
    )
}

internal fun windowAdviceScores(
    input: PreviewInput,
    encounters: List<PreviewEncounter>,
    placesById: Map<String, ExplorePlace>,
    inDaylight: ((WindowAdviceSight) -> Boolean?)? = null,
): WindowAdviceScores {
    return windowAdviceScores(evaluateSights(input, encounters, placesById, inDaylight), includeSightEvidence = true)
}

private fun evaluateSights(
    input: PreviewInput,
    encounters: List<PreviewEncounter>,
    placesById: Map<String, ExplorePlace>,
    inDaylight: ((WindowAdviceSight) -> Boolean?)?,
): List<EvaluatedSight> {
    val route = RouteGeometry(input)
    return encounters.mapNotNull { encounter ->
        if (!encounter.pass.isInterior) return@mapNotNull null
        val place = placesById[encounter.pass.placeId] ?: return@mapNotNull null
        val catalogueRange = catalogueRangeMeters(place) ?: return@mapNotNull null
        val along = route.distanceFromStart(encounter)
        val fraction = route.distanceFraction(along)
        val range = min(catalogueRange, Geodesic.horizonMeters(route.assumedHeightMeters(along)))
        val distance = encounter.pass.distanceMeters
        val sight = WindowAdviceSight(place, encounter, route.approximatePassUtc(fraction), fraction)
        EvaluatedSight(
            sight = sight,
            distanceAlongRouteMeters = along,
            inDaylight = when {
                sight.approximatePassUtc == null -> null
                inDaylight != null -> inDaylight(sight)
                else -> isSunUp(encounter.pass.matchedPoint, sight.approximatePassUtc.toEpochMilliseconds())
            },
            side = if (encounter.pass.sideOffsetMeters < 0.0) WindowAdviceSide.LEFT else WindowAdviceSide.RIGHT,
            sideOffsetMeters = encounter.pass.sideOffsetMeters,
            distanceMeters = distance,
            effectiveRangeMeters = range,
            score = if (range > 0.0) place.weight * (1.0 - distance / range) else 0.0,
        )
    }
}

private fun windowAdviceScores(
    evaluated: List<EvaluatedSight>,
    includeSightEvidence: Boolean = false,
): WindowAdviceScores {
    val sight = { shiftMeters: Double ->
        evaluated.mapNotNull { sight ->
            if (!sight.canBeSeen) return@mapNotNull null
            val offset = sight.sideOffsetMeters + shiftMeters
            val distance = if (shiftMeters == 0.0) sight.distanceMeters else sight.distanceAtOffset(offset)
            val range = sight.effectiveRangeMeters
            if (offset.absoluteMeters < MINIMUM_SIDE_METERS || distance >= range) return@mapNotNull null
            sight.copy(
                sideOffsetMeters = offset,
                side = if (offset < 0.0) WindowAdviceSide.LEFT else WindowAdviceSide.RIGHT,
                distanceMeters = distance,
                score = sight.sight.place.weight * (1.0 - distance / range),
            )
        }
    }
    return WindowAdviceScores(
        nominal = sideScores(sight(0.0)),
        movedLeft = sideScores(sight(MOVE_METERS)),
        movedRight = sideScores(sight(-MOVE_METERS)),
        // Per-sight diagnostics are only needed by the internal test entry point.
        sightScores = if (includeSightEvidence) evaluated
            .filter { it.isEligible && it.canBeSeen }
            .sortedWith(sightOrder)
            .map { WindowSightScore(it.sight.place.id, it.side, it.score) }
        else emptyList(),
    )
}

private fun sideScores(sights: List<EvaluatedSight>): WindowSideScores {
    val bySide = sights.groupBy { it.side }
    fun score(side: WindowAdviceSide): Double = bySide[side].orEmpty()
        .sortedWith(sightOrder)
        .take(BEST_SIGHT_COUNT)
        .sumOf { it.score }
    return WindowSideScores(score(WindowAdviceSide.LEFT), score(WindowAdviceSide.RIGHT))
}

private fun movedRouteKeepsSide(scores: WindowSideScores, side: WindowAdviceSide): Boolean = when (side) {
    WindowAdviceSide.LEFT -> scores.left > scores.right + SCORE_TOLERANCE
    WindowAdviceSide.RIGHT -> scores.right > scores.left + SCORE_TOLERANCE
    WindowAdviceSide.NONE -> false
}

private fun movedRouteReversesSide(scores: WindowSideScores, side: WindowAdviceSide): Boolean = when (side) {
    WindowAdviceSide.LEFT -> scores.right > scores.left + SCORE_TOLERANCE
    WindowAdviceSide.RIGHT -> scores.left > scores.right + SCORE_TOLERANCE
    WindowAdviceSide.NONE -> false
}

private val sightOrder = compareByDescending<EvaluatedSight> { it.score }
    .thenBy { it.distanceAlongRouteMeters }
    .thenBy { it.sight.place.id }

private const val MINIMUM_SIDE_METERS = 10_000.0
private const val MOVE_METERS = 10_000.0
private const val COMPARABLE_GAP_RATIO = 0.15
private const val SCORE_TOLERANCE = 1e-12
private const val BEST_SIGHT_COUNT = 5
private const val MAXIMUM_ASSUMED_HEIGHT_METERS = 10_500.0
private const val HEIGHT_FRACTION = 0.05

private data class EvaluatedSight(
    val sight: WindowAdviceSight,
    val distanceAlongRouteMeters: Double,
    val inDaylight: Boolean?,
    val side: WindowAdviceSide,
    val sideOffsetMeters: Double,
    val distanceMeters: Double,
    val effectiveRangeMeters: Double,
    val score: Double,
) {
    val canBeSeen: Boolean
        get() = inDaylight != false || sight.place.isTopCity

    val isEligible: Boolean
        get() = eligibleDistance(sideOffsetMeters, distanceMeters)

    val canContributeUnderAnyShift: Boolean
        get() = isEligible ||
            eligibleDistance(sideOffsetMeters + MOVE_METERS, distanceAtOffset(sideOffsetMeters + MOVE_METERS)) ||
            eligibleDistance(sideOffsetMeters - MOVE_METERS, distanceAtOffset(sideOffsetMeters - MOVE_METERS))

    private fun eligibleDistance(offset: Double, distance: Double): Boolean =
        abs(offset) >= MINIMUM_SIDE_METERS && distance < effectiveRangeMeters

    /**
     * The sensitivity model shifts the local course laterally, not the sight.
     * Preserve the non-lateral component at an internal route turn. The
     * spherical right-triangle identity hav(d) = hav(cross) + cos(cross) × hav(along)
     * avoids inaccurate subtraction of near-one cosines for short distances.
     */
    fun distanceAtOffset(offset: Double): Double {
        val radius = Geodesic.EARTH_RADIUS_M
        val cross = sideOffsetMeters.absoluteMeters / radius
        val total = distanceMeters / radius
        val alongHav = ((haversine(total) - haversine(cross)) / cos(cross)).coerceAtLeast(0.0)
        val movedCross = offset.absoluteMeters / radius
        val movedHav = (haversine(movedCross) + cos(movedCross) * alongHav).coerceIn(0.0, 1.0)
        return 2.0 * radius * asin(sqrt(movedHav))
    }

    private fun haversine(angle: Double): Double = sin(angle / 2.0).let { it * it }
}

private val ExplorePlace.isTopCity: Boolean
    get() = TOP_CITIES in setCodes

// Prominence ranks sights, but does not establish that a building is visible from cruise.
private fun catalogueRangeMeters(place: ExplorePlace): Double? = when {
    place.isTopCity -> 60_000.0
    place.categoryCode.equals("PEAK", ignoreCase = true) ||
        place.categoryCode.equals("VOLCANO", ignoreCase = true) -> 120_000.0
    place.unescoKind == UnescoKind.NATURAL ||
        place.unescoKind == UnescoKind.MIXED ||
        place.categoryCode.equals("ISLAND", ignoreCase = true) ||
        place.categoryCode.equals("PARK", ignoreCase = true) -> 90_000.0
    place.categoryCode.equals("CITY_SITE", ignoreCase = true) -> 30_000.0
    else -> null
}

private val ExplorePlace.weight: Int
    get() = when {
        isTopCity -> 3
        prominence <= 250 -> 3
        prominence < 1_000 -> 2
        else -> 1
    }

private val Double.absoluteMeters: Double
    get() = abs(this)

private class RouteGeometry(private val input: PreviewInput) {
    private val partLengths = input.geometry.map { PreviewPath(it).totalDistanceMeters }
    private val partStartDistances = DoubleArray(partLengths.size)
    private val totalDistanceMeters: Double

    init {
        var cumulative = 0.0
        for (index in partLengths.indices) {
            partStartDistances[index] = cumulative
            cumulative += partLengths[index]
        }
        totalDistanceMeters = cumulative
    }

    fun assumedHeightMeters(distanceFromStart: Double): Double {
        val distanceToNearestAirport = min(distanceFromStart, totalDistanceMeters - distanceFromStart).coerceAtLeast(0.0)
        return min(MAXIMUM_ASSUMED_HEIGHT_METERS, HEIGHT_FRACTION * distanceToNearestAirport)
    }

    fun distanceFraction(distanceFromStart: Double): Double =
        if (totalDistanceMeters <= 0.0) 0.0 else (distanceFromStart / totalDistanceMeters).coerceIn(0.0, 1.0)

    fun approximatePassUtc(fraction: Double): Instant? {
        val bounds = input.utcBounds ?: return null
        val departureMs = bounds.departureUtc.toEpochMilliseconds()
        val arrivalMs = bounds.arrivalUtc.toEpochMilliseconds()
        return Instant.fromEpochMilliseconds(departureMs + ((arrivalMs - departureMs) * fraction).roundToLong())
    }

    fun distanceFromStart(encounter: PreviewEncounter): Double =
        partStartDistances[encounter.pathPartIndex] + encounter.pass.distanceAlongMeters
}
