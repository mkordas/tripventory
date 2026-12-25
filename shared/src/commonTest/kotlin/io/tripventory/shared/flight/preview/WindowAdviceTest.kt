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

        // The golden numbers also run through the production identity classifier;
        // synthetic descriptive names alone cannot elect a real catalogue sight.
        val canonicalIds = mapOf(
            "Sardona" to "3d54488e-364c-3469-9b9a-bc106be09bf9",
            "Monte San Giorgio" to "18c2ecc9-b51a-3f21-b6ba-2e3f23d04042",
            "Ivrea" to "1497aa7c-6dc9-3bfc-a498-618e9ec9efb8",
            "Nice" to "85b566ef-9cd6-3e03-8f16-e85934269f97",
        )
        val canonical = places.map { place -> canonicalIds[place.id]?.let { place.copy(id = it, categoryCode = "LANDMARK") } ?: place }
        val canonicalResult = WindowAdviceCatalogue(canonical, emptyList()).advice(input)
        assertEquals(result.verdict, canonicalResult.verdict)
        assertEquals(result.side, canonicalResult.side)
        assertEquals(result.leftSights.map { it.place.name }, canonicalResult.leftSights.map { it.place.name })
        assertEquals(result.rightSights.map { it.place.name }, canonicalResult.rightSights.map { it.place.name })
        assertEquals(result.belowSights.map { it.place.name }.toSet(), canonicalResult.belowSights.map { it.place.name }.toSet())
        val canonicalHits = PreviewEncounters(ExploreIndex(canonical)).closestPasses(input)
        val canonicalScores = windowAdviceScores(input, canonicalHits, canonical.associateBy { it.id })
        assertEquals(scores.nominal, canonicalScores.nominal)
        assertEquals(scores.movedLeft, canonicalScores.movedLeft)
        assertEquals(scores.movedRight, canonicalScores.movedRight)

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
        val result = testWindowAdvice(input, encounters, byId)
        val scores = testWindowAdviceScores(input, encounters, byId)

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
        val result = testWindowAdvice(input, encounters, places.associateBy { it.id }) { true }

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
        val result = testWindowAdvice(input, encounters.reversed(), places.associateBy { it.id })
        val scores = testWindowAdviceScores(input, encounters, places.associateBy { it.id })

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
        val result = testWindowAdvice(input, encounters, places.associateBy { it.id })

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

            val result = testWindowAdvice(input, encounters, places.associateBy { it.id }) { true }
            val scores = testWindowAdviceScores(input, encounters, places.associateBy { it.id }) { true }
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
        val result = testWindowAdvice(input, encounters, byId)
        val scores = testWindowAdviceScores(input, encounters, byId)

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
            val result = testWindowAdvice(input, hits, places.associateBy { it.id })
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
        assertEquals(WindowAdviceVerdict.NO_SIGHTS, result.verdict)
        assertEquals(WindowAdviceSide.NONE, result.side)
        assertEquals(WindowAdviceSide.RIGHT, result.nightAdvice?.side)
        assertEquals(listOf("metro"), result.nightCitySights.map { it.place.id })
        assertEquals(listOf("ridge"), result.darkSights.map { it.place.id })
        assertEquals(WindowAdviceVerdict.NO_SIGHTS, advice(input.copy(utcBounds = null), listOf(small)).verdict)
    }

    @Test
    fun actualCanonicalAerialClassNeverInfersVisibilityFromNaturalStatus() {
        val known = listOf(
            place("3d54488e-364c-3469-9b9a-bc106be09bf9", 0.3, "LANDMARK", 2179, UnescoKind.NATURAL, lon = 10.0),
            place("18c2ecc9-b51a-3f21-b6ba-2e3f23d04042", 0.3, "LANDMARK", 2090, UnescoKind.NATURAL, lon = 10.0),
            place("df4a1669-d8d9-98fd-ecf8-66ce5d622703", -0.3, "LANDMARK", 1, lon = 10.0),
            place("e61eda12-7a99-01e6-41c5-fcd320caba3c", -0.3, "GLACIER", 1, lon = 10.0),
            place("e3fcf0c1-a6df-1edc-996d-1953a7ce521d", -0.3, "CANYON", 1, UnescoKind.NATURAL, lon = 10.0),
            place("c7abe415-350e-ea23-8728-30b937dcc231", -0.3, "DESERT", 1, lon = 10.0),
            place("d474c13c-7845-000b-3608-ae2b553e53aa", -0.3, "PARK", 1, lon = 10.0),
        )
        val unknown = listOf(
            place("f1b367c8-b64e-36ad-daa2-088da0a4e92c", 0.2, "CAVE", 1, UnescoKind.NATURAL, lon = 10.0),
            place("77331bbe-47d2-a72f-362f-925a2e4af3d1", 0.2, "CANYON", 1, lon = 10.0),
            place("22f15065-3bc4-97bd-2b76-040f298ada45", 0.2, "CANYON", 1, lon = 10.0),
            place("27efa3fa-b0fb-229e-efaa-4f854e54770b", 0.2, "CANYON", 1, lon = 10.0),
            place("b425f3f8-9f47-3fad-222e-7824dc1e2cde", 0.2, "PARK", 1, lon = 10.0),
            place("tiny-island", 0.2, "ISLAND", 1, UnescoKind.MIXED, lon = 10.0),
            place("unknown-natural", 0.2, "LANDMARK", 1, UnescoKind.NATURAL, lon = 10.0),
        )
        assertTrue(known.all { catalogueRangeMeters(it) == 90_000.0 })
        assertTrue(unknown.all { catalogueRangeMeters(it) == null })
        assertNull(catalogueRangeMeters(known.first().copy(categoryCode = "CAVE")))
        val result = WindowAdviceCatalogue(known + unknown, emptyList()).advice(
            previewInput(GeoPoint(0.0, 0.0), GeoPoint(0.0, 20.0)),
        )
        assertEquals(known.map { it.id }.toSet(), (result.leftSights + result.rightSights).map { it.place.id }.toSet())
        assertTrue(result.nightCitySights.isEmpty())
    }

    @Test
    fun nightCitiesAreDeduplicatedLimitedAndNeverChangeDaylightVerdict() {
        val city = PlaceSnapshotEntryDto(
            geoEntityId = "capital", entityType = "CITY", name = "Capital", latitude = -0.18, longitude = 10.0,
            worldSetCodes = listOf("NATIONAL_CAPITALS", "WORLD_TOP_CITIES_250"),
        )
        val rows = listOf(city, city, city.copy(geoEntityId = "capital-only", latitude = -0.22, worldSetCodes = listOf("NATIONAL_CAPITALS")),
            city.copy(geoEntityId = "metro-only", latitude = -0.27, worldSetCodes = listOf("WORLD_TOP_CITIES_250")),
            city.copy(geoEntityId = "fourth", latitude = -0.35), city.copy(geoEntityId = "below", latitude = -0.01),
            city.copy(geoEntityId = "edge", latitude = -0.60), city.copy(geoEntityId = "not-city", entityType = "ATTRACTION"),
            city.copy(geoEntityId = "retired", lifecycleStatus = "INACTIVE"))
        val input = previewInput(GeoPoint(0.0, 0.0), GeoPoint(0.0, 20.0), knownBounds())
        val fullNight = WindowAdviceCatalogue(emptyList(), rows).advice(input)
        assertEquals(WindowAdviceVerdict.NO_SIGHTS, fullNight.verdict)
        assertEquals(WindowAdviceSide.RIGHT, fullNight.nightAdvice?.side)
        assertEquals(listOf("capital", "capital-only", "metro-only"), fullNight.nightCitySights.map { it.place.id })
        val noClock = WindowAdviceCatalogue(emptyList(), rows).advice(input.copy(utcBounds = null))
        assertTrue(noClock.nightCitySights.isEmpty())
        assertNull(noClock.nightAdvice)
        assertEquals(WindowAdviceSide.RIGHT, noClock.side)
        assertFalse(noClock.daylightKnown)
        assertTrue(noClock.rightSights.any { it.place.id == "capital" })
        assertTrue(noClock.rightSights.none { it.place.id == "capital-only" })
        val dayInput = input.copy(utcBounds = PreviewUtcBounds(Instant.parse("2026-03-20T11:00:00Z"), Instant.parse("2026-03-20T13:00:00Z")))
        val dayPeak = peak("day-peak", 35_000.0, 1)
        val daylight = WindowAdviceCatalogue(listOf(dayPeak), rows).advice(dayInput)
        // Preserve the established daytime Top Cities contribution, but not capitals-only.
        assertTrue(daylight.rightSights.any { it.place.id == "capital" })
        assertTrue(daylight.rightSights.any { it.place.id == "metro-only" })
        assertTrue(daylight.rightSights.none { it.place.id == "capital-only" })
        assertTrue(daylight.leftSights.any { it.place.id == dayPeak.id })
        assertNull(daylight.nightAdvice)
        assertTrue(daylight.nightCitySights.isEmpty())

        // Known mixed light: dark cities are listed, but only the daylight peak votes.
        val urban = place("city-fixture", 0.0, "LANDMARK", 1).copy(categoryCode = null, setCodes = listOf("NATIONAL_CAPITALS"))
        val byId = listOf(dayPeak, urban).associateBy { it.id }
        val hits = listOf(syntheticEncounter(dayPeak.id, -40_000.0), syntheticEncounter(urban.id, 20_000.0))
        val mixed = windowAdvice(input, hits, byId) { it.place.id == dayPeak.id }
        val daylightOnly = windowAdvice(input, hits.take(1), byId) { true }
        assertEquals(daylightOnly, mixed.copy(nightCitySights = emptyList()))
        assertEquals(listOf(urban.id), mixed.nightCitySights.map { it.place.id })
        assertNull(mixed.nightAdvice)

        // The capital's prominence and dual membership must not outweigh an equally
        // close Top City: the independent night score uses exactly weight one.
        val capital = urban.copy(id = "capital-weight", prominence = 1,
            setCodes = listOf("NATIONAL_CAPITALS", "WORLD_TOP_CITIES_250"))
        val metro = urban.copy(id = "metro-weight", prominence = 1000, setCodes = listOf("WORLD_TOP_CITIES_250"))
        val equalHits = listOf(syntheticEncounter(capital.id, -30_000.0), syntheticEncounter(metro.id, 30_000.0))
        val dayScores = windowAdviceScores(input, equalHits, listOf(capital, metro).associateBy { it.id }) { true }
        assertEquals(1.5, dayScores.nominal.left, 1e-12)
        assertEquals(1.5, dayScores.nominal.right, 1e-12)
        val tie = windowAdvice(input, equalHits, listOf(capital, metro).associateBy { it.id }) { false }
        assertEquals(WindowAdviceVerdict.COMPARABLE, tie.nightAdvice?.verdict)
        assertEquals(WindowAdviceSide.NONE, tie.nightAdvice?.side)
        assertEquals(WindowAdviceVerdict.NO_SIGHTS, tie.verdict)

        // Four vs three equal-ranked cities: the fourth still votes although only
        // three may be listed. Applying the display cap to scores would tie.
        val sides = (1..7).map { urban.copy(id = "city-$it") }
        val sideHits = sides.mapIndexed { index, place -> syntheticEncounter(place.id, if (index < 4) 20_000.0 else -20_000.0) }
        val scoreCap = windowAdvice(input, sideHits, sides.associateBy { it.id }) { false }
        assertEquals(3, scoreCap.nightCitySights.size)
        assertEquals(WindowAdviceSide.RIGHT, scoreCap.nightAdvice?.side)
        assertEquals(WindowAdviceVerdict.NO_SIGHTS, scoreCap.verdict)
        // Six vs five equal-ranked cities: the sixth cannot vote; a raw sum would
        // exceed the 15% gap, but the pinned best-five rule yields a tie.
        val many = (1..11).map { urban.copy(id = "many-$it") }
        val manyHits = many.mapIndexed { index, place -> syntheticEncounter(place.id, if (index < 6) 20_000.0 else -20_000.0) }
        val bestFive = windowAdvice(input, manyHits, many.associateBy { it.id }) { false }
        assertEquals(WindowAdviceVerdict.COMPARABLE, bestFive.nightAdvice?.verdict)
        assertEquals(WindowAdviceSide.NONE, bestFive.nightAdvice?.side)
        assertEquals(3, bestFive.nightCitySights.size)
    }

    @Test
    fun actualPolarDayDuskAndHorizonDoNotInventCityLights() {
        fun city(id: String, lat: Double, lon: Double) = PlaceSnapshotEntryDto(
            geoEntityId = id, entityType = "CITY", name = id, latitude = lat, longitude = lon,
            worldSetCodes = listOf("NATIONAL_CAPITALS"),
        )
        val polar = previewInput(GeoPoint(80.0, 0.0), GeoPoint(80.0, 20.0), PreviewUtcBounds(
            Instant.parse("2026-06-21T11:00:00Z"), Instant.parse("2026-06-21T13:00:00Z"),
        ))
        val polarCity = city("polar-city", 80.5, 10.0)
        val polarResult = WindowAdviceCatalogue(emptyList(), listOf(polarCity)).advice(polar)
        assertTrue(polarResult.nightCitySights.isEmpty())
        assertNull(polarResult.nightAdvice)

        val dusk = previewInput(GeoPoint(-5.0, 0.0), GeoPoint(5.0, 0.0), PreviewUtcBounds(
            Instant.parse("2026-03-20T17:00:00Z"), Instant.parse("2026-03-20T19:00:00Z"),
        ))
        val duskResult = WindowAdviceCatalogue(emptyList(), listOf(city("before-sunset", -2.0, 0.3), city("after-sunset", 2.0, 0.3))).advice(dusk)
        assertEquals(listOf("after-sunset"), duskResult.nightCitySights.map { it.place.id })
        assertEquals(WindowAdviceReason.SUNSET, duskResult.reason)
        assertEquals(WindowAdviceSide.LEFT, duskResult.side)
        assertEquals(WindowAdviceSide.RIGHT, duskResult.nightAdvice?.side)

        val short = previewInput(GeoPoint(0.0, 0.0), GeoPoint(0.0, 0.01), knownBounds())
        val outsideHorizon = WindowAdviceCatalogue(emptyList(), listOf(city("outside-horizon", 0.25, 0.005))).advice(short)
        assertTrue(outsideHorizon.nightCitySights.isEmpty())
        assertNull(outsideHorizon.nightAdvice)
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
            val result = testWindowAdvice(input, emptyList(), emptyMap())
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

    private fun testRange(place: ExplorePlace): Double? = when {
        place.id in setOf("Sardona", "Monte San Giorgio") || place.unescoKind == UnescoKind.NATURAL -> 90_000.0
        place.categoryCode == "CITY_SITE" -> 30_000.0
        else -> catalogueRangeMeters(place)
    }

    private fun testWindowAdvice(input: PreviewInput, encounters: List<PreviewEncounter>, places: Map<String, ExplorePlace>,
        daylight: ((WindowAdviceSight) -> Boolean?)? = null): WindowAdviceResult =
        windowAdviceWithRanges(input, encounters, places, ::testRange, daylight)

    private fun testWindowAdviceScores(input: PreviewInput, encounters: List<PreviewEncounter>, places: Map<String, ExplorePlace>,
        daylight: ((WindowAdviceSight) -> Boolean?)? = null): WindowAdviceScores =
        windowAdviceScores(input, encounters, places, ::testRange, daylight)

    private fun advice(
        input: PreviewInput,
        places: List<ExplorePlace>,
        inDaylight: ((WindowAdviceSight) -> Boolean?)? = null,
    ): WindowAdviceResult {
        val index = ExploreIndex(places)
        val encounters = PreviewEncounters(index).closestPasses(input)
        return testWindowAdvice(input, encounters, places.associateBy { it.id }, inDaylight)
    }

    private fun scoreEvidence(input: PreviewInput, places: List<ExplorePlace>): WindowAdviceScores {
        val index = ExploreIndex(places)
        val encounters = PreviewEncounters(index).closestPasses(input)
        return testWindowAdviceScores(input, encounters, places.associateBy { it.id })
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
