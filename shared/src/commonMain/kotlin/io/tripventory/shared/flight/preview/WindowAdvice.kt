package io.tripventory.shared.flight.preview

import io.tripventory.shared.explore.ExplorePlace
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.explore.Geodesic
import io.tripventory.shared.explore.UnescoKind
import kotlinx.datetime.Instant
import kotlin.math.abs
import kotlin.math.min

enum class WindowAdviceVerdict { FIRM, LIKELY, DEPENDS, COMPARABLE, NO_SIGHTS }

enum class WindowAdviceSide { LEFT, RIGHT, NONE }

enum class WindowAdviceReason {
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
)

internal data class WindowSideScores(val left: Double, val right: Double)

internal data class WindowAdviceScores(
    val nominal: WindowSideScores,
    val movedLeft: WindowSideScores,
    val movedRight: WindowSideScores,
)

fun windowAdvice(
    input: PreviewInput,
    encounters: List<PreviewEncounter>,
    placesById: Map<String, ExplorePlace>,
    inDaylight: ((PreviewEncounter) -> Boolean)? = null,
): WindowAdviceResult {
    val route = RouteGeometry(input)
    val evaluated = encounters
        .mapNotNull { encounter ->
            val place = placesById[encounter.pass.placeId] ?: return@mapNotNull null
            EvaluatedSight(place, encounter, route, inDaylight)
        }
        .filter { it.encounter.pass.isInterior }

    val daylight = evaluated.filter { it.isDaylight }
    val dark = evaluated.filterNot { it.isDaylight }
    val below = daylight.filter { it.distanceMeters < MINIMUM_SIDE_METERS }
    val left = daylight
        .filter { it.isEligible && it.side == WindowAdviceSide.LEFT }
        .sortedWith(sightOrder)
        .map { it.toResult() }
    val right = daylight
        .filter { it.isEligible && it.side == WindowAdviceSide.RIGHT }
        .sortedWith(sightOrder)
        .map { it.toResult() }

    val scores = windowAdviceScores(input, encounters, placesById, inDaylight)
    val largerScore = maxOf(scores.nominal.left, scores.nominal.right)
    val gap = largerScore - minOf(scores.nominal.left, scores.nominal.right)
    val side = when {
        scores.nominal.left > scores.nominal.right -> WindowAdviceSide.LEFT
        scores.nominal.right > scores.nominal.left -> WindowAdviceSide.RIGHT
        else -> WindowAdviceSide.NONE
    }

    if (largerScore == 0.0) {
        return WindowAdviceResult(
            verdict = WindowAdviceVerdict.NO_SIGHTS,
            side = WindowAdviceSide.NONE,
            leftSights = emptyList(),
            rightSights = emptyList(),
            belowSights = below.sortedWith(sightOrder).map { it.toResult() },
            darkSights = dark.sortedWith(sightOrder).map { it.toResult() },
            reason = if (dark.isNotEmpty() && inDaylight != null) {
                WindowAdviceReason.KNOWN_SIGHTS_IN_DARKNESS
            } else {
                WindowAdviceReason.NO_KNOWN_SIGHTS
            },
            daylightKnown = inDaylight != null,
        )
    }

    val verdict = when {
        gap <= COMPARABLE_GAP_RATIO * largerScore + SCORE_TOLERANCE -> WindowAdviceVerdict.COMPARABLE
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
        side = side,
        leftSights = left,
        rightSights = right,
        belowSights = below.sortedWith(sightOrder).map { it.toResult() },
        darkSights = dark.sortedWith(sightOrder).map { it.toResult() },
        reason = reason,
        daylightKnown = inDaylight != null,
    )
}

internal fun windowAdviceScores(
    input: PreviewInput,
    encounters: List<PreviewEncounter>,
    placesById: Map<String, ExplorePlace>,
    inDaylight: ((PreviewEncounter) -> Boolean)? = null,
): WindowAdviceScores {
    val route = RouteGeometry(input)
    val sight = { shiftMeters: Double ->
        encounters.mapNotNull { encounter ->
            val place = placesById[encounter.pass.placeId] ?: return@mapNotNull null
            val evaluated = EvaluatedSight(place, encounter, route, inDaylight)
            if (!evaluated.encounter.pass.isInterior || !evaluated.isDaylight) return@mapNotNull null
            val offset = evaluated.encounter.pass.sideOffsetMeters + shiftMeters
            val distance = offset.absoluteMeters
            val range = evaluated.effectiveRangeMeters
            if (distance < MINIMUM_SIDE_METERS || distance >= range) return@mapNotNull null
            evaluated.copy(
                sideOffsetMeters = offset,
                side = if (offset < 0.0) WindowAdviceSide.LEFT else WindowAdviceSide.RIGHT,
                distanceMeters = distance,
                score = evaluated.place.weight * (1.0 - distance / evaluated.effectiveRangeMeters),
            )
        }
    }
    return WindowAdviceScores(
        nominal = sideScores(sight(0.0)),
        movedLeft = sideScores(sight(MOVE_METERS)),
        movedRight = sideScores(sight(-MOVE_METERS)),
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
    WindowAdviceSide.LEFT -> scores.left > scores.right
    WindowAdviceSide.RIGHT -> scores.right > scores.left
    WindowAdviceSide.NONE -> false
}

private fun movedRouteReversesSide(scores: WindowSideScores, side: WindowAdviceSide): Boolean = when (side) {
    WindowAdviceSide.LEFT -> scores.right > scores.left
    WindowAdviceSide.RIGHT -> scores.left > scores.right
    WindowAdviceSide.NONE -> false
}

private val sightOrder = compareByDescending<EvaluatedSight> { it.score }
    .thenBy { it.encounter.pass.distanceAlongMeters }
    .thenBy { it.place.id }

private const val MINIMUM_SIDE_METERS = 10_000.0
private const val MOVE_METERS = 10_000.0
private const val COMPARABLE_GAP_RATIO = 0.15
private const val SCORE_TOLERANCE = 1e-12
private const val BEST_SIGHT_COUNT = 5
private const val MAXIMUM_ASSUMED_HEIGHT_METERS = 10_500.0
private const val HEIGHT_FRACTION = 0.05

private data class EvaluatedSight(
    val place: ExplorePlace,
    val encounter: PreviewEncounter,
    val route: RouteGeometry,
    val isDaylight: Boolean,
    val side: WindowAdviceSide,
    val sideOffsetMeters: Double,
    val distanceMeters: Double,
    val assumedHeightMeters: Double,
    val effectiveRangeMeters: Double,
    val score: Double,
) {
    constructor(
        place: ExplorePlace,
        encounter: PreviewEncounter,
        route: RouteGeometry,
        inDaylight: ((PreviewEncounter) -> Boolean)?,
    ) : this(
        place = place,
        encounter = encounter,
        route = route,
        isDaylight = inDaylight?.invoke(encounter) ?: true,
        side = if (encounter.pass.sideOffsetMeters < 0.0) {
            WindowAdviceSide.LEFT
        } else {
            WindowAdviceSide.RIGHT
        },
        sideOffsetMeters = encounter.pass.sideOffsetMeters,
        distanceMeters = encounter.pass.sideOffsetMeters.absoluteMeters,
        assumedHeightMeters = route.assumedHeightMeters(encounter),
        effectiveRangeMeters = min(catalogueRangeMeters(place), Geodesic.horizonMeters(route.assumedHeightMeters(encounter))),
        score = place.weight * (1.0 - encounter.pass.sideOffsetMeters.absoluteMeters / min(
            catalogueRangeMeters(place),
            Geodesic.horizonMeters(route.assumedHeightMeters(encounter)),
        )),
    )

    val isEligible: Boolean
        get() = distanceMeters >= MINIMUM_SIDE_METERS && distanceMeters < effectiveRangeMeters

    fun toResult(): WindowAdviceSight = WindowAdviceSight(
        place = place,
        pass = encounter,
        approximatePassUtc = route.approximatePassUtc(encounter),
    )
}

private fun catalogueRangeMeters(place: ExplorePlace): Double = when {
    place.categoryCode.equals("PEAK", ignoreCase = true) ||
        place.categoryCode.equals("VOLCANO", ignoreCase = true) -> 120_000.0
    place.unescoKind == UnescoKind.NATURAL ||
        place.unescoKind == UnescoKind.MIXED ||
        place.categoryCode.equals("ISLAND", ignoreCase = true) ||
        place.categoryCode.equals("PARK", ignoreCase = true) -> 90_000.0
    else -> 30_000.0
}

private val ExplorePlace.weight: Int
    get() = when {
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

    fun assumedHeightMeters(encounter: PreviewEncounter): Double {
        val distanceFromStart = distanceFromStart(encounter)
        val distanceToNearestAirport = min(distanceFromStart, totalDistanceMeters - distanceFromStart)
        return min(MAXIMUM_ASSUMED_HEIGHT_METERS, HEIGHT_FRACTION * distanceToNearestAirport)
    }

    fun approximatePassUtc(encounter: PreviewEncounter): Instant? {
        val bounds = input.utcBounds ?: return null
        if (totalDistanceMeters <= 0.0) return bounds.departureUtc
        val fraction = (distanceFromStart(encounter) / totalDistanceMeters).coerceIn(0.0, 1.0)
        val departureMs = bounds.departureUtc.toEpochMilliseconds()
        val arrivalMs = bounds.arrivalUtc.toEpochMilliseconds()
        return Instant.fromEpochMilliseconds(departureMs + ((arrivalMs - departureMs) * fraction).toLong())
    }

    private fun distanceFromStart(encounter: PreviewEncounter): Double =
        (partStartDistances.getOrNull(encounter.pathPartIndex) ?: 0.0) +
            encounter.pass.distanceAlongMeters
}
