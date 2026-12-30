package io.tripventory.shared.flight.preview

import io.tripventory.shared.api.PlaceSnapshotEntryDto
import io.tripventory.shared.explore.AutoVisitMode
import io.tripventory.shared.explore.ExploreIndex
import io.tripventory.shared.explore.ExplorePlace
import io.tripventory.shared.explore.Geodesic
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
private const val CAPITALS = "NATIONAL_CAPITALS"

/** Build once per offline catalogue revision. Explore itself only indexes attractions. */
class WindowAdviceCatalogue(attractions: List<ExplorePlace>, rows: List<PlaceSnapshotEntryDto>) {
    private val byId = buildMap<String, ExplorePlace> {
        for (place in attractions) {
            if (catalogueRangeMeters(place) != null) put(place.id, place)
        }
        for (row in rows) {
            if (!row.isCuratedCity || row.lifecycleStatus != "ACTIVE") continue
            val city = ExplorePlace(
                id = row.geoEntityId, name = row.name, lat = row.latitude, lon = row.longitude,
                categoryCode = null, unescoKind = null, rarity = null, prominence = 1_000,
                countryIso3 = listOfNotNull(row.countryIso3), setCodes = row.worldSetCodes,
                artKey = null, componentCount = 0, componentPoints = emptyList(),
                autoVisit = AutoVisitMode.OFF, canRecordVisit = false,
            )
            if (city.isMappable && city.id !in this) put(city.id, city)
        }
    }
    private val encounters = PreviewEncounters(ExploreIndex(byId.values.toList()))

    fun advice(input: PreviewInput): WindowAdviceResult =
        windowAdvice(input, encounters.closestPasses(input), byId)

    /** Top five recorded-track passes ranked by the contract's sight score using observed heights only. */
    fun flownPast(
        input: PreviewInput,
        observedHeightAt: (PreviewEncounter) -> Double?,
        observedUtcAt: ((PreviewEncounter) -> Instant?)? = null,
    ): List<FlownPastSight> =
        flownPastSights(input, encounters.closestPasses(input), byId, observedHeightAt, observedUtcAt)
}

data class FlownPastSight(
    val place: ExplorePlace,
    val pass: PreviewEncounter,
    val side: WindowAdviceSide,
    val observedHeightMeters: Double,
    val score: Double,
)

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

/** Night-only recommendation; never substitutes city lights for a daylight sight. */
data class WindowNightAdvice(
    val verdict: WindowAdviceVerdict,
    val side: WindowAdviceSide,
    val reason: WindowAdviceReason,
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
    val nightAdvice: WindowNightAdvice? = null,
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
    return windowAdviceWithRanges(input, encounters, placesById, ::catalogueRangeMeters, inDaylight)
}

/** Internal numerical test seam; real callers always use the reviewed catalogue policy. */
internal fun windowAdviceWithRanges(
    input: PreviewInput,
    encounters: List<PreviewEncounter>,
    placesById: Map<String, ExplorePlace>,
    rangeFor: (ExplorePlace) -> Double?,
    inDaylight: ((WindowAdviceSight) -> Boolean?)? = null,
): WindowAdviceResult {
    val all = evaluateSights(input, encounters, placesById, rangeFor, inDaylight)
    val evaluated = all.filter { !it.sight.place.isNightCity || it.sight.place.isTopCity }
    // Unknown daylight is not darkness. Preserve no-clock ordinary sight advice.
    val visible = evaluated.filter { it.inDaylight != false }
    val night = all.filter { it.sight.place.isNightCity && it.inDaylight == false }.map { sight ->
        sight.copy(weight = 1, score = if (sight.effectiveRangeMeters > 0.0) 1.0 - sight.distanceMeters / sight.effectiveRangeMeters else 0.0)
    }
    val nightCities = night.filter { it.isEligible }.sortedWith(sightOrder).take(BEST_NIGHT_CITY_COUNT).map { it.sight }
    val events = PreviewSun.along(input)?.sunriseSunsetEvents.orEmpty()
    val dark = evaluated.filter { it.isEligible && it.inDaylight == false && !it.sight.place.isNightCity }
    val below = evaluated.filter {
        (!it.sight.place.isNightCity || it.inDaylight != false) &&
            it.distanceMeters < MINIMUM_SIDE_METERS && it.distanceMeters < it.effectiveRangeMeters
    }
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

    val scores = windowAdviceScores(visible)
    val nightRecommendation = if (scores.nominal.left == 0.0 && scores.nominal.right == 0.0 && nightCities.isNotEmpty()) {
        val nightScores = windowAdviceScores(night)
        verdictForScores(input, nightScores)
    } else null
    val largerScore = maxOf(scores.nominal.left, scores.nominal.right)
    val gap = largerScore - minOf(scores.nominal.left, scores.nominal.right)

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
            nightAdvice = nightRecommendation,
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
            nightCitySights = nightCities,
            nightAdvice = nightRecommendation,
        )
    }

    val recommendation = checkNotNull(verdictForScores(input, scores))
    return WindowAdviceResult(
        verdict = recommendation.verdict,
        side = recommendation.side,
        leftSights = left,
        rightSights = right,
        belowSights = below.sortedWith(sightOrder).map { it.sight },
        darkSights = dark.sortedWith(sightOrder).map { it.sight },
        reason = recommendation.reason,
        daylightKnown = daylightKnown,
        sunEvents = events,
        nightCitySights = nightCities,
    )
}

private fun verdictForScores(input: PreviewInput, scores: WindowAdviceScores): WindowNightAdvice? {
    val larger = maxOf(scores.nominal.left, scores.nominal.right)
    if (larger == 0.0) return null
    val comparable = larger - minOf(scores.nominal.left, scores.nominal.right) <= COMPARABLE_GAP_RATIO * larger + SCORE_TOLERANCE
    val side = if (scores.nominal.left > scores.nominal.right) WindowAdviceSide.LEFT else WindowAdviceSide.RIGHT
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
    return WindowNightAdvice(verdict, if (comparable) WindowAdviceSide.NONE else side, reason)
}

internal fun flownPastSights(
    input: PreviewInput,
    encounters: List<PreviewEncounter>,
    placesById: Map<String, ExplorePlace>,
    observedHeightAt: (PreviewEncounter) -> Double?,
    observedUtcAt: ((PreviewEncounter) -> Instant?)? = null,
    rangeFor: (ExplorePlace) -> Double? = ::catalogueRangeMeters,
): List<FlownPastSight> {
    val route = RouteGeometry(input)
    data class Ranked(val sight: FlownPastSight, val distanceAlongMeters: Double)
    return encounters.mapNotNull { encounter ->
        if (!encounter.pass.isInterior) return@mapNotNull null
        val place = placesById[encounter.pass.placeId] ?: return@mapNotNull null
        val catalogueRange = rangeFor(place) ?: return@mapNotNull null
        val capitalOnly = place.isNightCity && !place.isTopCity
        val weight = if (capitalOnly) {
            val utc = observedUtcAt?.invoke(encounter) ?: return@mapNotNull null
            if (isSunUp(encounter.pass.matchedPoint, utc.toEpochMilliseconds()) != false) return@mapNotNull null
            1
        } else {
            place.daylightWeight
        }
        val height = observedHeightAt(encounter)?.takeIf { it.isFinite() && it > 0.0 } ?: return@mapNotNull null
        val effectiveRange = min(catalogueRange, Geodesic.horizonMeters(height))
        val sideOffset = encounter.pass.sideOffsetMeters
        val distance = encounter.pass.distanceMeters
        if (abs(sideOffset) < MINIMUM_SIDE_METERS || distance >= effectiveRange) return@mapNotNull null
        val score = weight * (1.0 - distance / effectiveRange)
        val side = if (sideOffset < 0.0) WindowAdviceSide.LEFT else WindowAdviceSide.RIGHT
        Ranked(
            sight = FlownPastSight(place, encounter, side, height, score),
            distanceAlongMeters = route.distanceFromStart(encounter),
        )
    }.sortedWith(
        compareByDescending<Ranked> { it.sight.score }
            .thenBy { it.distanceAlongMeters }
            .thenBy { it.sight.place.id },
    ).take(BEST_SIGHT_COUNT).map { it.sight }
}

internal fun windowAdviceScores(
    input: PreviewInput,
    encounters: List<PreviewEncounter>,
    placesById: Map<String, ExplorePlace>,
    rangeFor: (ExplorePlace) -> Double? = ::catalogueRangeMeters,
    inDaylight: ((WindowAdviceSight) -> Boolean?)? = null,
): WindowAdviceScores {
    val visible = evaluateSights(input, encounters, placesById, rangeFor, inDaylight)
        .filter { (!it.sight.place.isNightCity || it.sight.place.isTopCity) && it.inDaylight != false }
    return windowAdviceScores(visible, includeSightEvidence = true)
}

private fun evaluateSights(
    input: PreviewInput,
    encounters: List<PreviewEncounter>,
    placesById: Map<String, ExplorePlace>,
    rangeFor: (ExplorePlace) -> Double?,
    inDaylight: ((WindowAdviceSight) -> Boolean?)?,
): List<EvaluatedSight> {
    val route = RouteGeometry(input)
    return encounters.mapNotNull { encounter ->
        if (!encounter.pass.isInterior) return@mapNotNull null
        val place = placesById[encounter.pass.placeId] ?: return@mapNotNull null
        val catalogueRange = rangeFor(place) ?: return@mapNotNull null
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
            weight = place.daylightWeight,
            score = if (range > 0.0) place.daylightWeight * (1.0 - distance / range) else 0.0,
        )
    }
}

private fun windowAdviceScores(
    evaluated: List<EvaluatedSight>,
    includeSightEvidence: Boolean = false,
): WindowAdviceScores {
    val sight = { shiftMeters: Double ->
        evaluated.mapNotNull { sight ->
            val offset = sight.sideOffsetMeters + shiftMeters
            val distance = if (shiftMeters == 0.0) sight.distanceMeters else sight.distanceAtOffset(offset)
            val range = sight.effectiveRangeMeters
            if (offset.absoluteMeters < MINIMUM_SIDE_METERS || distance >= range) return@mapNotNull null
            sight.copy(
                sideOffsetMeters = offset,
                side = if (offset < 0.0) WindowAdviceSide.LEFT else WindowAdviceSide.RIGHT,
                distanceMeters = distance,
                score = sight.weight * (1.0 - distance / range),
            )
        }
    }
    return WindowAdviceScores(
        nominal = sideScores(sight(0.0)),
        movedLeft = sideScores(sight(MOVE_METERS)),
        movedRight = sideScores(sight(-MOVE_METERS)),
        // Per-sight diagnostics are only needed by the internal test entry point.
        sightScores = if (includeSightEvidence) evaluated
            .filter { it.isEligible }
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
private const val BEST_NIGHT_CITY_COUNT = 3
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
    val weight: Int,
    val score: Double,
) {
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
    get() = categoryCode == null && TOP_CITIES in setCodes

private val ExplorePlace.isNightCity: Boolean
    get() = isTopCity || (categoryCode == null && CAPITALS in setCodes)

// A small explicit audited policy, not a geographical-name heuristic. Canonical identities
// and source references are documented in EARTH_PREVIEW.md; unknown extent stays ineligible.
private val largeLandformIds = setOf(
    "3d54488e-364c-3469-9b9a-bc106be09bf9", // UNESCO 1179, Sardona
    "18c2ecc9-b51a-3f21-b6ba-2e3f23d04042", // UNESCO 1090, Monte San Giorgio
    "df4a1669-d8d9-98fd-ecf8-66ce5d622703", // curated:fann-mountains
    "e61eda12-7a99-01e6-41c5-fcd320caba3c", // curated:jostedalsbreen
    "e3fcf0c1-a6df-1edc-996d-1953a7ce521d", // UNESCO 75 linked to curated:grand-canyon
    "c7abe415-350e-ea23-8728-30b937dcc231", // curated:namib (not UNESCO 1430)
    "d474c13c-7845-000b-3608-ae2b553e53aa", // curated:haleakala-national-park
)
private val largeUrbanSiteIds = setOf(
    "1497aa7c-6dc9-3bfc-a498-618e9ec9efb8", // UNESCO 1538, Ivrea industrial city
    "85b566ef-9cd6-3e03-8f16-e85934269f97", // UNESCO 1635, Nice resort town
)

// Prominence and UNESCO status do not establish that a building, cave or reef is visible from cruise.
internal fun catalogueRangeMeters(place: ExplorePlace): Double? = when {
    place.categoryCode.equals("CAVE", ignoreCase = true) -> null
    place.isNightCity -> 60_000.0
    place.categoryCode.equals("PEAK", ignoreCase = true) ||
        place.categoryCode.equals("VOLCANO", ignoreCase = true) -> 120_000.0
    place.id in largeLandformIds -> 90_000.0
    place.id in largeUrbanSiteIds -> 30_000.0
    else -> null
}

private val ExplorePlace.daylightWeight: Int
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
