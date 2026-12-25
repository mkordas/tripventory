package io.tripventory.shared.flight.preview

import io.tripventory.shared.api.PlaceSnapshotEntryDto
import io.tripventory.shared.explore.AutoVisitMode
import io.tripventory.shared.explore.ExploreIndex
import io.tripventory.shared.explore.ExplorePlace
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.explore.Geodesic
import io.tripventory.shared.explore.PassHit
import io.tripventory.shared.explore.UnescoKind
import io.tripventory.shared.explore.isSunUp
import kotlinx.datetime.Instant
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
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
        val goldenScoreById = scores.sightScores.associateBy { it.placeId }
        assertGoldenSight(
            result.rightSights.associateBy { it.place.id }.getValue("Eiger"),
            expectedOffsetMeters = 16_000.0,
            expectedScore = 2.60,
            actualScore = goldenScoreById.getValue("Eiger").score,
        )
        assertGoldenSight(
            result.rightSights.associateBy { it.place.id }.getValue("Jungfrau"),
            expectedOffsetMeters = 18_100.0,
            expectedScore = 2.55,
            actualScore = goldenScoreById.getValue("Jungfrau").score,
        )
        assertGoldenSight(
            result.rightSights.associateBy { it.place.id }.getValue("Matterhorn"),
            expectedOffsetMeters = 26_100.0,
            expectedScore = 2.35,
            actualScore = goldenScoreById.getValue("Matterhorn").score,
        )
        assertGoldenSight(
            result.rightSights.associateBy { it.place.id }.getValue("Mont Blanc"),
            expectedOffsetMeters = 82_100.0,
            expectedScore = 0.95,
            actualScore = goldenScoreById.getValue("Mont Blanc").score,
        )
        assertGoldenSight(
            result.leftSights.associateBy { it.place.id }.getValue("Sardona"),
            expectedOffsetMeters = 66_500.0,
            expectedScore = 0.26,
            actualScore = goldenScoreById.getValue("Sardona").score,
        )
        assertGoldenSight(
            result.leftSights.associateBy { it.place.id }.getValue("Monte San Giorgio"),
            expectedOffsetMeters = 70_500.0,
            expectedScore = 0.22,
            actualScore = goldenScoreById.getValue("Monte San Giorgio").score,
        )
        assertTrue(result.rightSights.all { it.approximatePassUtc != null })
        assertTrue(result.daylightKnown)

        val reverseInput = previewInput(input.destination.point, input.origin.point)
        val reverse = advice(reverseInput, places)
        val reverseScores = scoreEvidence(reverseInput, places)
        assertEquals(scores.nominal.right, reverseScores.nominal.left, 0.01)
        assertEquals(scores.nominal.left, reverseScores.nominal.right, 0.01)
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
            syntheticEncounter("right", 10_000.0),
            syntheticEncounter("left", -22_000.0),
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
        val input = previewInput(GeoPoint(0.0, 0.0), GeoPoint(0.0, 20.0), knownBounds())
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
        val permuted = places.reversed()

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

    @Test
    fun unknownClockNeverCallsDaylightCallbackOrPretendsSightsAreDark() {
        val input = previewInput(GeoPoint(0.0, 0.0), GeoPoint(0.0, 20.0))
        var calls = 0
        val result = advice(input, listOf(natural("right", -40_000.0))) {
            calls++
            false
        }

        assertEquals(0, calls)
        assertFalse(result.daylightKnown)
        assertEquals(listOf("right"), result.rightSights.map { it.place.id })
        assertTrue(result.darkSights.isEmpty())
        assertNull(result.rightSights.single().approximatePassUtc)
    }

    @Test
    fun nullableDaylightAndGeometryAreSeparatedAndSolarInputRunsOncePerPass() {
        val input = previewInput(GeoPoint(0.0, 0.0), GeoPoint(0.0, 20.0), knownBounds())
        val places = listOf(
            natural("dark-right", -12_000.0),
            natural("unknown-left", 60_000.0),
            natural("day-right", -40_000.0),
            natural("out-of-range", 110_000.0),
            natural("below", 9_000.0),
        )
        val calls = mutableListOf<String>()
        val result = advice(input, places) { sight ->
            calls += sight.place.id
            assertEquals(0.5, sight.distanceFraction, 1e-10)
            assertEquals(Instant.parse("2026-12-25T00:30:00Z"), sight.approximatePassUtc)
            when (sight.place.id) {
                "unknown-left" -> null
                "day-right" -> true
                else -> false
            }
        }

        assertEquals(places.map { it.id }.sorted(), calls.sorted())
        assertFalse(result.daylightKnown)
        assertEquals(listOf("unknown-left"), result.leftSights.map { it.place.id })
        assertEquals(listOf("day-right"), result.rightSights.map { it.place.id })
        assertEquals(listOf("below"), result.belowSights.map { it.place.id })
        assertEquals(listOf("dark-right"), result.darkSights.map { it.place.id })

        val onlyFar = advice(input, listOf(natural("out-of-range", 110_000.0))) { false }
        assertEquals(WindowAdviceVerdict.NO_SIGHTS, onlyFar.verdict)
        assertEquals(WindowAdviceReason.NO_KNOWN_SIGHTS, onlyFar.reason)
        assertTrue(onlyFar.darkSights.isEmpty())
    }

    @Test
    fun equalScoresAreOrderedByGlobalRouteDistanceAndThenIdAcrossGaps() {
        val input = previewInput(GeoPoint(0.0, 0.0), GeoPoint(0.0, 30.0), knownBounds()).copy(
            pathKind = PreviewPathKind.FILED,
            geometry = listOf(
                PreviewPathPart(listOf(GeoPoint(0.0, 0.0), GeoPoint(0.0, 10.0))),
                PreviewPathPart(listOf(GeoPoint(0.0, 20.0), GeoPoint(0.0, 30.0))),
            ),
        )
        val places = listOf(natural("z-early"), natural("a-late"), natural("a-early"))
        val encounters = listOf(
            syntheticEncounter("a-late", -40_000.0, part = 1, along = 200_000.0),
            syntheticEncounter("z-early", -40_000.0, along = 300_000.0),
            syntheticEncounter("a-early", -40_000.0, along = 300_000.0),
        )
        val result = windowAdvice(input, encounters, places.associateBy { it.id }) { true }

        assertEquals(WindowAdviceReason.PLANNED_ROUTE, result.reason)
        assertEquals(listOf("a-early", "z-early", "a-late"), result.leftSights.map { it.place.id })
        assertTrue(result.leftSights.first().distanceFraction < result.leftSights.last().distanceFraction)
        assertTrue(result.leftSights.first().approximatePassUtc!! < result.leftSights.last().approximatePassUtc!!)
    }

    @Test
    fun bestFiveAndGeometricRangeBoundariesAreNotChangedByOrdering() {
        val input = previewInput(GeoPoint(0.0, 0.0), GeoPoint(0.0, 20.0))
        val places = (1..7).map { natural("sight-$it") } +
            listOf(natural("below"), natural("range-edge"))
        val encounters = (1..7).map { syntheticEncounter("sight-$it", -(it * 5_000.0 + 10_000.0)) } +
            listOf(syntheticEncounter("below", 9_999.0), syntheticEncounter("range-edge", 90_000.0))
        val result = windowAdvice(input, encounters.reversed(), places.associateBy { it.id })
        val scores = windowAdviceScores(input, encounters, places.associateBy { it.id })

        assertEquals((1..7).map { "sight-$it" }, result.leftSights.map { it.place.id })
        assertEquals(listOf("below"), result.belowSights.map { it.place.id })
        assertEquals((1..5).sumOf { 1.0 - (it * 5_000.0 + 10_000.0) / 90_000.0 }, scores.nominal.left, 1e-12)
        assertEquals(0.0, scores.nominal.right)
    }

    @Test
    fun actualMatchedSightHasDifferentSolarEligibilityInSummerAndWinter() {
        val places = listOf(place("polar-sight", 80.5, "SITE", 1_000, UnescoKind.NATURAL, lon = 10.0))
        fun onDate(monthDay: String): WindowAdviceResult {
            val input = previewInput(
                GeoPoint(80.0, 0.0), GeoPoint(80.0, 20.0),
                PreviewUtcBounds(
                    Instant.parse("2026-${monthDay}T11:00:00Z"),
                    Instant.parse("2026-${monthDay}T13:00:00Z"),
                ),
            )
            return advice(input, places) { sight ->
                isSunUp(sight.pass.pass.matchedPoint, sight.approximatePassUtc!!.toEpochMilliseconds())
            }
        }

        val summer = onDate("06-21")
        assertTrue(summer.daylightKnown)
        assertEquals(listOf("polar-sight"), summer.leftSights.map { it.place.id })
        val winter = onDate("12-21")
        assertTrue(winter.daylightKnown)
        assertEquals(WindowAdviceVerdict.NO_SIGHTS, winter.verdict)
        assertEquals(WindowAdviceReason.KNOWN_SIGHTS_IN_DARKNESS, winter.reason)
        assertEquals(listOf("polar-sight"), winter.darkSights.map { it.place.id })
    }

    @Test
    fun closestPassAcrossOppositePartsCountsTheCanonicalSightOnlyOnce() {
        val input = previewInput(GeoPoint(0.0, 0.0), GeoPoint(0.2, 0.0)).copy(
            pathKind = PreviewPathKind.FILED,
            geometry = listOf(
                PreviewPathPart(listOf(GeoPoint(0.0, 0.0), GeoPoint(0.0, 20.0))),
                PreviewPathPart(listOf(GeoPoint(0.2, 20.0), GeoPoint(0.2, 0.0))),
            ),
        )
        val places = listOf(natural("once", 30_000.0))
        val encounters = PreviewEncounters(ExploreIndex(places)).closestPasses(input)
        assertEquals(1, encounters.size)
        assertEquals(1, encounters.single().pathPartIndex)
        val result = windowAdvice(input, encounters, places.associateBy { it.id })

        assertEquals(listOf("once"), result.belowSights.map { it.place.id })
        assertEquals(WindowAdviceVerdict.NO_SIGHTS, result.verdict)
        assertTrue(result.leftSights.isEmpty())
        assertTrue(result.rightSights.isEmpty())
    }

    @Test
    fun filedRouteCornersUseActualRangeAndDoNotTurnDistantSightsIntoViews() {
        for (direction in listOf(-1.0, 1.0)) {
            val origin = GeoPoint(0.0, direction * 10.0)
            val corner = GeoPoint(0.0, 0.0)
            val destination = GeoPoint(10.0, 0.0)
            val input = previewInput(origin, destination, knownBounds()).copy(
                pathKind = PreviewPathKind.FILED,
                geometry = listOf(PreviewPathPart(listOf(origin, corner, destination))),
            )
            val places = listOf(place("corner-sight", -0.9, "SITE", 1_000, UnescoKind.NATURAL, lon = -direction * 0.2))
            val encounters = PreviewEncounters(ExploreIndex(places)).closestPasses(input)
            val pass = encounters.single().pass
            assertTrue(pass.isInterior)
            assertTrue(kotlin.math.abs(pass.sideOffsetMeters) in 10_000.0..90_000.0)
            assertTrue(pass.distanceMeters > 90_000.0)
            assertEquals(-direction, kotlin.math.sign(pass.sideOffsetMeters))

            val result = windowAdvice(input, encounters, places.associateBy { it.id }) { true }
            val scores = windowAdviceScores(input, encounters, places.associateBy { it.id }) { true }
            assertEquals(WindowAdviceVerdict.NO_SIGHTS, result.verdict)
            assertTrue(result.leftSights.isEmpty() && result.rightSights.isEmpty() && result.belowSights.isEmpty())
            assertEquals(WindowSideScores(0.0, 0.0), scores.nominal)
            assertEquals(WindowSideScores(0.0, 0.0), scores.movedLeft)
            assertEquals(WindowSideScores(0.0, 0.0), scores.movedRight)
        }
    }

    @Test
    fun nonLateralDistanceIsPreservedByBothSensitivityShifts() {
        val input = previewInput(GeoPoint(0.0, 0.0), GeoPoint(0.0, 20.0))
        val places = listOf(natural("corner"), natural("ahead"))
        val encounters = listOf(
            syntheticEncounter("corner", 20_000.0, distance = 80_000.0),
            syntheticEncounter("ahead", 5_000.0, distance = 100_000.0),
        )
        val byId = places.associateBy { it.id }
        val result = windowAdvice(input, encounters, byId)
        val scores = windowAdviceScores(input, encounters, byId)

        assertEquals(listOf("corner"), result.rightSights.map { it.place.id })
        assertTrue(result.belowSights.isEmpty())
        assertEquals(1.0 - 80_000.0 / 90_000.0, scores.nominal.right, 1e-12)
        // The shifted lateral component becomes 30 and 10 km. Even on
        // either side of the nominal route the 77-km non-lateral component remains.
        assertTrue(scores.movedLeft.right in 0.07..0.09)
        assertTrue(scores.movedRight.right in 0.12..0.14)
        assertEquals(0.0, scores.movedLeft.left)
        assertEquals(0.0, scores.movedRight.left)
    }

    @Test
    fun shiftedTieDoesNotBecomeAWinFromRoundoff() {
        val input = previewInput(GeoPoint(0.0, 0.0), GeoPoint(0.0, 20.0))
        val places = listOf(peak("peak", -24_000.0, 1_000), natural("park", 35_500.0))
        for (sign in listOf(1.0, -1.0)) {
            val hits = listOf(
                syntheticEncounter("peak", sign * 24_000.0),
                syntheticEncounter("park", -sign * 35_500.0),
            )
            val result = windowAdvice(input, hits, places.associateBy { it.id })
            assertEquals(WindowAdviceVerdict.LIKELY, result.verdict)
        }
    }

    @Test
    fun topCityLightsSurviveNightWhileSmallSightsNeverVote() {
        val city = PlaceSnapshotEntryDto(
            geoEntityId = "metro", entityType = "CITY", name = "Metro",
            latitude = -0.25, longitude = 10.0, worldSetCodes = listOf("WORLD_TOP_CITIES_250"),
        )
        val small = place("museum", 0.12, "MUSEUM", 1, UnescoKind.CULTURAL, lon = 10.0)
        val rows = listOf(city, city.copy(geoEntityId = "village", worldSetCodes = emptyList()),
            city.copy(geoEntityId = "retired", lifecycleStatus = "INACTIVE"))
        val catalogue = WindowAdviceCatalogue(listOf(small, peak("ridge", 25_000.0, 1)), rows)
        val input = previewInput(GeoPoint(0.0, 0.0), GeoPoint(0.0, 20.0), knownBounds())
        val result = catalogue.advice(input)
        assertEquals(WindowAdviceSide.RIGHT, result.side)
        assertEquals(listOf("metro"), result.nightCitySights.map { it.place.id })
        assertEquals(listOf("ridge"), result.darkSights.map { it.place.id })
        assertEquals(WindowAdviceVerdict.NO_SIGHTS, advice(input.copy(utcBounds = null), listOf(small)).verdict)
    }

    @Test
    fun dawnAndDuskCanDecideAnOtherwiseEmptyRoute() {
        for (morning in listOf(true, false)) {
            val hour = if (morning) "05" else "17"
            val end = if (morning) "07" else "19"
            val input = previewInput(
                GeoPoint(-5.0, 0.0), GeoPoint(5.0, 0.0),
                PreviewUtcBounds(
                    Instant.parse("2026-03-20T${hour}:00:00Z"),
                    Instant.parse("2026-03-20T${end}:00:00Z"),
                ),
            )
            val result = windowAdvice(input, emptyList(), emptyMap())
            assertEquals(morning, result.sunEvents.single().rising)
            assertEquals(if (morning) WindowAdviceSide.RIGHT else WindowAdviceSide.LEFT, result.side)
            assertEquals(if (morning) WindowAdviceReason.SUNRISE else WindowAdviceReason.SUNSET, result.reason)
            assertEquals(WindowAdviceVerdict.LIKELY, result.verdict)
        }
    }

    private fun knownBounds() = PreviewUtcBounds(
        Instant.parse("2026-12-24T23:30:00Z"), Instant.parse("2026-12-25T01:30:00Z"),
    )

    private fun assertGoldenSight(
        sight: WindowAdviceSight,
        expectedOffsetMeters: Double,
        expectedScore: Double,
        actualScore: Double,
    ) {
        assertEquals(expectedOffsetMeters, kotlin.math.abs(sight.pass.pass.sideOffsetMeters), 100.0)
        assertEquals(expectedScore, actualScore, 0.01)
    }

    private fun advice(
        input: PreviewInput,
        places: List<ExplorePlace>,
        inDaylight: ((WindowAdviceSight) -> Boolean?)? = null,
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

    private fun syntheticEncounter(
        placeId: String,
        sideOffsetMeters: Double,
        part: Int = 0,
        along: Double = 1_111_000.0,
        distance: Double = kotlin.math.abs(sideOffsetMeters),
    ) = PreviewEncounter(
        pass = PassHit(
            placeId = placeId,
            distanceMeters = distance,
            initialBearingDegrees = 0.0,
            matchedPoint = GeoPoint(0.0, 10.0),
            distanceAlongMeters = along,
            sideOffsetMeters = sideOffsetMeters,
            isInterior = true,
        ),
        pathPartIndex = part,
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

    private fun latitudeForMeters(meters: Double): Double = meters * 180.0 / (Geodesic.EARTH_RADIUS_M * PI)

    private fun goldenPlaces(): List<ExplorePlace> = listOf(
        place("Eiger", 46.5775, "PEAK", 202, lon = 8.0053),
        place("Jungfrau", 46.5369, "PEAK", 203, lon = 7.9625),
        place("Matterhorn", 45.9766, "PEAK", 13, lon = 7.6585),
        place("Mont Blanc", 45.8326, "PEAK", 197, lon = 6.8652),
        place("Sardona", 46.91667, "SITE", 2179, UnescoKind.NATURAL, lon = 9.25),
        place("Monte San Giorgio", 45.8889, "SITE", 2090, UnescoKind.NATURAL, lon = 8.9139),
        place("Ivrea", 45.4575, "CITY_SITE", 2558, UnescoKind.CULTURAL, lon = 7.86917),
        place("Nice", 43.70169, "CITY_SITE", 2600, UnescoKind.CULTURAL, lon = 7.27231),
    )
}
