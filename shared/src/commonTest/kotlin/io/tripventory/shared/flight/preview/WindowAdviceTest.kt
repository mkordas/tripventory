package io.tripventory.shared.flight.preview

import io.tripventory.shared.explore.AutoVisitMode
import io.tripventory.shared.explore.ExploreIndex
import io.tripventory.shared.explore.ExplorePlace
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.explore.PassHit
import io.tripventory.shared.explore.UnescoKind
import kotlinx.datetime.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WindowAdviceTest {
    @Test
    fun goldenFixtureIsFirmRightAndReverseIsFirmLeft() {
        val places = goldenPlaces()
        val input = previewInput(
            origin = GeoPoint(47.4647, 8.5492),
            destination = GeoPoint(43.6584, 7.2159),
            utcBounds = PreviewUtcBounds(
                Instant.parse("2026-12-24T08:30:00Z"),
                Instant.parse("2026-12-24T10:40:00Z"),
            ),
        )
        val result = advice(input, places)
        val scores = scoreEvidence(input, places)

        assertEquals(WindowAdviceVerdict.FIRM, result.verdict)
        assertEquals(WindowAdviceSide.RIGHT, result.side)
        assertEquals(WindowAdviceReason.ESTIMATED_ROUTE, result.reason)
        assertEquals(listOf("Eiger", "Jungfrau", "Matterhorn", "Mont Blanc"), result.rightSights.map { it.place.id })
        assertEquals(listOf("Sardona", "Monte San Giorgio"), result.leftSights.map { it.place.id })
        assertEquals(setOf("Ivrea", "Nice"), result.belowSights.map { it.place.id }.toSet())
        assertEquals(0.48, scores.nominal.left, 0.01)
        assertEquals(8.44, scores.nominal.right, 0.01)
        assertEquals(0.70, scores.movedLeft.left, 0.01)
        assertEquals(7.44, scores.movedLeft.right, 0.01)
        assertEquals(1.36, scores.movedRight.left, 0.01)
        assertEquals(3.80, scores.movedRight.right, 0.01)
        assertTrue(result.rightSights.all { it.approximatePassUtc != null })
        assertEquals(false, result.daylightKnown)

        val reverse = advice(previewInput(input.destination.point, input.origin.point), places)
        assertEquals(WindowAdviceVerdict.FIRM, reverse.verdict)
        assertEquals(WindowAdviceSide.LEFT, reverse.side)
        assertEquals(listOf("Eiger", "Jungfrau", "Matterhorn", "Mont Blanc"), reverse.leftSights.map { it.place.id })
    }

    @Test
    fun syntheticLongRouteCoversComparableLikelyDependsAndBelow() {
        val origin = GeoPoint(0.0, 0.0)
        val destination = GeoPoint(0.0, 20.0)
        val input = previewInput(origin, destination)

        val comparable = advice(
            input,
            listOf(
                peak("left-peak", 40_000.0, 250),
                peak("right-peak", -40_000.0, 250),
            ),
        )
        assertEquals(WindowAdviceVerdict.COMPARABLE, comparable.verdict)
        assertEquals(WindowAdviceReason.BOTH_SIDES_SIMILAR, comparable.reason)

        val likelyPlaces = listOf(natural("right-natural", -12_000.0))
        val likely = advice(input, likelyPlaces)
        assertEquals(WindowAdviceVerdict.LIKELY, likely.verdict)
        assertEquals(WindowAdviceSide.RIGHT, likely.side)
        assertEquals(WindowAdviceReason.ESTIMATED_ROUTE, likely.reason)

        val depends = advice(input, likelyPlaces + natural("left-natural", 60_000.0))
        val dependsScores = scoreEvidence(input, likelyPlaces + natural("left-natural", 60_000.0))
        assertEquals(WindowAdviceVerdict.DEPENDS, depends.verdict)
        assertEquals(WindowAdviceSide.RIGHT, depends.side)
        assertEquals(WindowAdviceReason.DEPENDS_ON_ROUTE, depends.reason)
        assertEquals(0.8666666666666667, dependsScores.nominal.right, 1e-10)
        assertEquals(0.3333333333333333, dependsScores.nominal.left, 1e-10)
        assertEquals(0.7555555555555555, dependsScores.movedLeft.right, 1e-10)
        assertEquals(0.4444444444444444, dependsScores.movedLeft.left, 1e-10)
        assertEquals(0.0, dependsScores.movedRight.right, 1e-10)
        assertEquals(0.2222222222222222, dependsScores.movedRight.left, 1e-10)

        val below = advice(input, listOf(peak("below", -9_000.0, 250)))
        assertEquals(WindowAdviceVerdict.NO_SIGHTS, below.verdict)
        assertEquals(WindowAdviceSide.NONE, below.side)
        assertEquals(listOf("below"), below.belowSights.map { it.place.id })
    }

    @Test
    fun exactFifteenPercentGapIsComparable() {
        val input = previewInput(GeoPoint(0.0, 0.0), GeoPoint(0.0, 20.0))
        val places = listOf(
            natural("right"),
            natural("left"),
        )
        val encounters = listOf(
            syntheticEncounter("right", -10_000.0),
            syntheticEncounter("left", 22_000.0),
        )
        val byId = places.associateBy { it.id }
        val result = windowAdvice(input, encounters, byId)
        val scores = windowAdviceScores(input, encounters, byId)

        assertEquals(WindowAdviceVerdict.COMPARABLE, result.verdict)
        assertEquals(0.8888888888888888, scores.nominal.right, 1e-10)
        assertEquals(0.7555555555555555, scores.nominal.left, 1e-10)
    }

    @Test
    fun allKnownSightsInDaylightCallbackDarknessAreDark() {
        val input = previewInput(GeoPoint(0.0, 0.0), GeoPoint(0.0, 20.0))
        val places = listOf(natural("dark-right", -12_000.0), natural("dark-left", 60_000.0))
        val result = advice(input, places, inDaylight = { false })

        assertEquals(WindowAdviceVerdict.NO_SIGHTS, result.verdict)
        assertEquals(WindowAdviceReason.KNOWN_SIGHTS_IN_DARKNESS, result.reason)
        assertEquals(emptyList(), result.leftSights)
        assertEquals(emptyList(), result.rightSights)
        assertEquals(listOf("dark-right", "dark-left"), result.darkSights.map { it.place.id })
        assertEquals(true, result.daylightKnown)
    }

    @Test
    fun permutedCatalogueInputGivesSameAdvice() {
        val places = goldenPlaces()
        val input = previewInput(
            origin = GeoPoint(47.4647, 8.5492),
            destination = GeoPoint(43.6584, 7.2159),
        )
        val expected = advice(input, places)
        val permuted = places.shuffled(seed = 42)

        assertEquals(expected, advice(input, permuted))
    }

    @Test
    fun fortyFiveKilometreRerouteCanReverseAFirmModelSide() {
        val place = peak("stable-left", 25_000.0, 250)
        val nominalInput = previewInput(GeoPoint(0.0, 0.0), GeoPoint(0.0, 20.0))
        val nominal = advice(nominalInput, listOf(place))
        val rerouteInput = previewInput(GeoPoint(0.4043, 0.0), GeoPoint(0.4043, 20.0))
        val reroute = advice(rerouteInput, listOf(place))

        assertEquals(WindowAdviceVerdict.FIRM, nominal.verdict)
        assertEquals(WindowAdviceSide.LEFT, nominal.side)
        assertEquals(WindowAdviceVerdict.FIRM, reroute.verdict)
        assertEquals(WindowAdviceSide.RIGHT, reroute.side)
    }

    @Test
    fun shortRouteHorizonReducesCatalogueRange() {
        val input = previewInput(GeoPoint(0.0, 0.0), GeoPoint(0.0, 0.09))
        val result = advice(
            input,
            listOf(
                place(
                    "beyond-horizon",
                    latitudeForMeters(70_000.0),
                    "PEAK",
                    250,
                    lon = 0.045,
                ),
            ),
        )

        assertEquals(WindowAdviceVerdict.NO_SIGHTS, result.verdict)
        assertEquals(emptyList(), result.leftSights)
        assertEquals(emptyList(), result.rightSights)
        assertEquals(emptyList(), result.belowSights)
    }

    private fun advice(
        input: PreviewInput,
        places: List<ExplorePlace>,
        inDaylight: ((PreviewEncounter) -> Boolean)? = null,
    ): WindowAdviceResult {
        val index = ExploreIndex(places)
        val encounters = PreviewEncounters(index).closestPasses(input)
        return windowAdvice(input, encounters, places.associateBy { it.id }, inDaylight)
    }

    private fun scoreEvidence(input: PreviewInput, places: List<ExplorePlace>): WindowAdviceScores {
        val index = ExploreIndex(places)
        val encounters = PreviewEncounters(index).closestPasses(input)
        return windowAdviceScores(input, encounters, places.associateBy { it.id })
    }

    private fun previewInput(
        origin: GeoPoint,
        destination: GeoPoint,
        utcBounds: PreviewUtcBounds? = null,
    ) = PreviewInput(
        flightId = "SYNTHETIC-FLIGHT",
        origin = PreviewAirport("AAA", origin),
        destination = PreviewAirport("BBB", destination),
        geometry = listOf(PreviewPathPart(listOf(origin, destination))),
        pathKind = PreviewPathKind.GREAT_CIRCLE,
        utcBounds = utcBounds,
    )

    private fun syntheticEncounter(placeId: String, sideOffsetMeters: Double) = PreviewEncounter(
        pass = PassHit(
            placeId = placeId,
            distanceMeters = kotlin.math.abs(sideOffsetMeters),
            initialBearingDegrees = 0.0,
            matchedPoint = GeoPoint(0.0, 10.0),
            distanceAlongMeters = 1_111_000.0,
            sideOffsetMeters = sideOffsetMeters,
            isInterior = true,
        ),
        pathPartIndex = 0,
    )

    private fun peak(id: String, northOffsetMeters: Double, prominence: Int): ExplorePlace =
        place(id, latitudeForMeters(northOffsetMeters), "PEAK", prominence, lon = 10.0)

    private fun natural(id: String, northOffsetMeters: Double = 0.0, prominence: Int = 1_000): ExplorePlace =
        place(
            id,
            latitudeForMeters(northOffsetMeters),
            "SITE",
            prominence,
            unescoKind = UnescoKind.NATURAL,
            lon = 10.0,
        )

    private fun place(
        id: String,
        lat: Double,
        category: String,
        prominence: Int,
        unescoKind: UnescoKind? = null,
        lon: Double = 0.0,
    ) = ExplorePlace(
        id = id,
        name = id,
        lat = lat,
        lon = lon,
        categoryCode = category,
        unescoKind = unescoKind,
        rarity = null,
        prominence = prominence,
        countryIso3 = emptyList(),
        setCodes = emptyList(),
        artKey = null,
        componentCount = 0,
        componentPoints = emptyList(),
        autoVisit = AutoVisitMode.OFF,
    )

    private fun latitudeForMeters(meters: Double): Double = meters / 111_320.0

    private fun goldenPlaces(): List<ExplorePlace> = listOf(
        place("Eiger", 46.5775, "PEAK", 202),
        place("Jungfrau", 46.5369, "PEAK", 203),
        place("Matterhorn", 45.9766, "PEAK", 13),
        place("Mont Blanc", 45.8326, "PEAK", 197),
        place("Sardona", 46.91667, "SITE", 2179, UnescoKind.NATURAL),
        place("Monte San Giorgio", 45.8889, "SITE", 2090, UnescoKind.NATURAL),
        place("Ivrea", 45.4575, "CITY_SITE", 2558, UnescoKind.CULTURAL),
        place("Nice", 43.70169, "CITY_SITE", 2600, UnescoKind.CULTURAL),
    )
}
