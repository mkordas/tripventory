package io.tripventory.compose.wrapped

import io.tripventory.shared.domain.motion.MotionFormat
import io.tripventory.shared.domain.motion.MotionScene
import io.tripventory.compose.motion.scenes.MotionSceneRequirements
import io.tripventory.shared.domain.wrapped.WrappedFlight
import io.tripventory.shared.domain.wrapped.WrappedCountry
import io.tripventory.shared.domain.wrapped.WrappedCountryDefinition
import io.tripventory.shared.domain.motion.MotionFactValidator
import io.tripventory.shared.domain.wrapped.WrappedInput
import io.tripventory.shared.domain.wrapped.WrappedMotionCoverage
import io.tripventory.shared.domain.wrapped.WrappedReadCoverage
import io.tripventory.shared.domain.motion.story.StoryDuration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class WrappedMotionAssemblerTest {
    private fun input(flights: Int = 3) = WrappedInput(
        flights = List(flights) {
            WrappedFlight(year = 2020, month = 5, originCode = "KRK", destinationCode = "FRA", distanceKm = 800.0)
        },
        motionCoverage = WrappedMotionCoverage(timedFlights = WrappedReadCoverage.CACHED),
    )

    @Test
    fun selectedStoryCannotSubstituteTheWholeHistory() {
        val context = io.tripventory.shared.domain.motion.StoryContext(
            io.tripventory.shared.domain.motion.StoryContextKind.SELECTED_ACTIVITIES, ref = "SYNTH-ONE"
        )
        fun assemble(snapshot: io.tripventory.shared.domain.motion.MotionFactSnapshot?) =
            WrappedMotionAssembler.story(input(20), null, "en", StoryDuration.SHORT_15S, MotionFormat.STORY_9_16,
                currentYear = 2026, storyContext = context, selectedFacts = snapshot)
        kotlin.test.assertFailsWith<IllegalArgumentException> { assemble(null) }
        val single = io.tripventory.shared.domain.wrapped.WrappedMotionSnapshot.buildExportFacts(input(1), null, "en", "catalogue-2026.12")
        val selected = single.copy(facts = listOf(single.facts.first().copy(
            scope = io.tripventory.shared.domain.motion.MotionFactScope(io.tripventory.shared.domain.motion.MotionFactScopeKind.CURRENT),
            labelKey = "motion.fact.selectedFlights",
        )))
        val story = assemble(selected)
        assertEquals(selected, story.renderSnapshot)
        assertEquals(context, story.script?.context)
    }

    @Test
    fun combinedLocalFlightHistoryDrivesBothSidesOfAnnualComparison() {
        val data = input().copy(videoFlightCountsByYear = mapOf(2024 to 2L, 2025 to 7L))
        val story = WrappedMotionAssembler.story(data, 2025, "en", StoryDuration.SHORT_15S, MotionFormat.STORY_9_16, currentYear = 2026)
        val comparison = story.script!!.scenes.filterIsInstance<MotionScene.Comparison>().single()
        val facts = comparison.factRefs.map { id -> story.renderSnapshot.facts.single { it.id == id } }
        assertEquals(listOf(7L, 2L), facts.map { (it.value as io.tripventory.shared.domain.motion.MotionFactValue.Count).n })
        assertTrue(facts.all { it.methodKey == "motion.method.recordedFlights" })
    }

    @Test
    fun yearAndLifetimeStoriesAreExactPresets() {
        val year = WrappedMotionAssembler.story(input(), 2020, "en", StoryDuration.SHORT_15S, MotionFormat.STORY_9_16, currentYear = 2026)
        val life = WrappedMotionAssembler.story(input(), null, "en", StoryDuration.STANDARD_30S, MotionFormat.PORTRAIT_4_5, currentYear = 2026)
        assertNotNull(year.timeline)
        assertNotNull(life.timeline)
        assertEquals(450, year.timeline!!.totalFrames)
        assertEquals(900, life.timeline!!.totalFrames)
        assertEquals(MotionFormat.STORY_9_16, year.script!!.format)
        assertEquals(MotionFormat.PORTRAIT_4_5, life.script!!.format)
        assertTrue(year.usesCachedReads)
        assertFalse(year.fallback)
        assertEquals(
            year.script,
            WrappedMotionAssembler.story(input(), 2020, "en", StoryDuration.SHORT_15S, MotionFormat.STORY_9_16, currentYear = 2026).script,
        )
    }

    @Test
    fun emptyHistoryIsATruthfulFallback() {
        val empty = WrappedInput(motionCoverage = WrappedMotionCoverage(timedFlights = WrappedReadCoverage.CACHED))
        val story = WrappedMotionAssembler.story(empty, null, "pl", StoryDuration.SHORT_15S, MotionFormat.STORY_9_16, currentYear = 2026)
        assertTrue(story.fallback)
        assertEquals(listOf("hook", "end"), story.script!!.scenes.map { it.id })
        assertEquals(450, story.timeline!!.totalFrames)
    }

    @Test
    fun sparseStoriesRespectBasicRendererDurationLimits() {
        for (duration in StoryDuration.entries) {
            for (data in listOf(WrappedInput(), input(1), input(3))) {
                val story = WrappedMotionAssembler.story(data, null, "en", duration, MotionFormat.STORY_9_16, currentYear = 2026)
                val script = assertNotNull(story.script)
                assertEquals(duration.totalFrames, story.timeline?.totalFrames)
                script.scenes.filter { it is MotionScene.Hook || it is MotionScene.Stat || it is MotionScene.EndCard }.forEach {
                    assertTrue(MotionSceneRequirements.issues(it).isEmpty(), it.toString())
                }
            }
        }
    }

    @Test
    fun geographyIsExplicitAndUsesCanonicalCountriesOnly() {
        val data = WrappedInput(
            countries = listOf(WrappedCountry("Poland", "2025-03-01", mapKey = "POL", flagEmoji = "🇵🇱"),
                WrappedCountry("France", "2024-01-01", mapKey = "FRA"), WrappedCountry("Unknown", "2025-01-01")),
            countriesTotal = 195,
            motionCoverage = WrappedMotionCoverage(countries = WrappedReadCoverage.CACHED,
                countryDefinition = WrappedCountryDefinition(setOf("UN"), true, false, 360, false)),
        )
        for (duration in StoryDuration.entries) {
            val hidden = WrappedMotionAssembler.story(data, null, "en", duration, MotionFormat.STORY_9_16, currentYear = 2026)
            assertTrue(hidden.preview.geography.isEmpty())
            assertTrue(hidden.script!!.scenes.none { it is MotionScene.MapSequence || it is MotionScene.FlagGrid })
            val shown = WrappedMotionAssembler.story(data, null, "en", duration, MotionFormat.STORY_9_16,
                showGeography = true, atlasAvailable = true, currentYear = 2026)
            assertEquals(listOf("FRA", "POL"), shown.preview.geography.map { it.mapKey })
            assertTrue(shown.script!!.scenes.any { it is MotionScene.MapSequence })
            assertTrue(shown.script!!.scenes.any { it is MotionScene.FlagGrid })
            assertEquals(duration.totalFrames, shown.timeline!!.totalFrames)
            assertTrue(MotionFactValidator.validate(shown.renderSnapshot).isEmpty())
            val noAtlas = WrappedMotionAssembler.story(data, null, "en", duration, MotionFormat.STORY_9_16,
                showGeography = true, currentYear = 2026)
            assertTrue(noAtlas.script!!.scenes.any { it is MotionScene.FlagGrid })
            assertTrue(noAtlas.script!!.scenes.none { it is MotionScene.MapSequence })
            val annual = WrappedMotionAssembler.story(data, 2025, "en", duration, MotionFormat.STORY_9_16,
                showGeography = true, atlasAvailable = true, currentYear = 2026)
            assertEquals(listOf("POL"), annual.preview.geography.map { it.mapKey })
            assertEquals(duration.totalFrames, annual.timeline!!.totalFrames)
        }
    }

    @Test
    fun yearComparisonUsesTwoRecordedYearsAndSameDefinition() {
        val base = input(3)
        val partial = base.copy(flights = base.flights + base.flights.take(2).map { it.copy(year = 2019) })
        val data = partial.copy(videoFlightCountsByYear = mapOf(2020 to 3L, 2019 to 2L))
        assertTrue(WrappedMotionAssembler.story(partial, 2020, "en", StoryDuration.SHORT_15S, MotionFormat.STORY_9_16,
            currentYear = 2026).script!!.scenes.none { it is MotionScene.Comparison })
        for (duration in StoryDuration.entries) {
            val story = WrappedMotionAssembler.story(data, 2020, "en", duration, MotionFormat.STORY_9_16, currentYear = 2026)
            val comparison = story.script!!.scenes.filterIsInstance<MotionScene.Comparison>().single()
            val facts = comparison.factRefs.map { id -> story.renderSnapshot.facts.single { it.id == id } }
            assertEquals(listOf(2020, 2019), facts.map { it.scope.year })
            assertEquals(listOf(io.tripventory.shared.domain.motion.MotionFactValue.Count(3), io.tripventory.shared.domain.motion.MotionFactValue.Count(2)), facts.map { it.value })
            assertEquals(duration.totalFrames, story.timeline!!.totalFrames)
            assertTrue(MotionFactValidator.validate(story.renderSnapshot).isEmpty())
            assertTrue(WrappedMotionAssembler.story(base, 2020, "en", duration, MotionFormat.STORY_9_16, currentYear = 2026)
                .script!!.scenes.none { it is MotionScene.Comparison })
        }
    }

    @Test
    fun missingAtlasKeysNeverClaimInvisibleCountries() {
        val data = WrappedInput(countries = listOf(WrappedCountry("Poland", mapKey = "POL"), WrappedCountry("France", mapKey = "FRA")),
            countriesTotal = 195, motionCoverage = WrappedMotionCoverage(countries = WrappedReadCoverage.CACHED,
                countryDefinition = WrappedCountryDefinition(setOf("UN"), true, false, 360, false)))
        val story = WrappedMotionAssembler.story(data, null, "en", StoryDuration.SHORT_15S, MotionFormat.STORY_9_16,
            showGeography = true, atlasAvailable = true, atlasKeys = setOf("POL"), currentYear = 2026)
        assertEquals(listOf("POL"), story.mapCountries.map { it.mapKey })
        val missing = WrappedMotionAssembler.story(data, null, "en", StoryDuration.SHORT_15S, MotionFormat.STORY_9_16,
            showGeography = true, atlasAvailable = true, atlasKeys = setOf("GBR"), currentYear = 2026)
        assertTrue(missing.script!!.scenes.none { it is MotionScene.MapSequence })
        assertTrue(missing.script!!.scenes.any { it is MotionScene.FlagGrid })
    }

    @Test
    fun localFlagSlotsDoNotEncodeCountryIdentitiesAndKeepAggregateTotal() {
        val coverage = WrappedMotionCoverage(countries = WrappedReadCoverage.CACHED,
            countryDefinition = WrappedCountryDefinition(setOf("UN"), true, false, 360, false))
        fun story(key: String) = WrappedMotionAssembler.story(
            WrappedInput(countries = listOf(WrappedCountry("Old", "2020-01-01", mapKey = "AAA"),
                WrappedCountry("New", "2025-01-01", mapKey = key), WrappedCountry("Missing")),
                countriesTotal = 195, motionCoverage = coverage),
            null, "en", StoryDuration.SHORT_15S, MotionFormat.STORY_9_16, showGeography = true, atlasAvailable = true, currentYear = 2026,
        )
        val a = story("POL")
        val b = story("FRA")
        assertEquals(a.flagCountries.keys, b.flagCountries.keys)
        assertEquals("POL", a.flagCountries.values.first().mapKey)
        assertTrue(a.preview.snapshot.factIds.intersect(a.flagCountries.keys).isEmpty())
        assertFalse(a.flagCountries.keys.any { it == io.tripventory.shared.domain.motion.MotionFactIds.derive("wrapped-country-preview", "POL") })
        val map = a.script!!.scenes.filterIsInstance<MotionScene.MapSequence>().single()
        assertEquals(io.tripventory.shared.domain.motion.MotionFactValue.Count(3, 195),
            a.renderSnapshot.facts.single { it.id == map.factRefs.single() }.value)
        assertEquals(MotionFactValidator.canonicalJson(a.renderSnapshot), MotionFactValidator.canonicalJson(b.renderSnapshot))
    }

    @Test
    fun fullBaseSnapshotDoesNotPreventLocalFlags() {
        val data = WrappedInput(countries = listOf(WrappedCountry("Poland", mapKey = "POL")),
            countriesTotal = 195, motionCoverage = WrappedMotionCoverage(countries = WrappedReadCoverage.CACHED,
                countryDefinition = WrappedCountryDefinition(setOf("UN"), true, false, 360, false)),
            setProgress = (1..510).map {
                io.tripventory.shared.domain.wrapped.WrappedSetProgress("family$it", "unused", 0, 10, null, collectedKnown = false)
            })
        val story = WrappedMotionAssembler.story(data, null, "en", StoryDuration.SHORT_15S, MotionFormat.STORY_9_16,
            showGeography = true, atlasAvailable = true, currentYear = 2026)
        assertEquals(500, story.preview.snapshot.facts.size)
        assertTrue(story.script!!.scenes.any { it is MotionScene.FlagGrid })
        assertTrue(story.renderSnapshot.facts.size < 500)
        assertTrue(story.preview.snapshot.factIds.intersect(story.flagCountries.keys).isEmpty())
    }

    @Test
    fun recordedTripModesActuallyGenerateARanking() {
        val data = WrappedInput(trips = listOf(
            io.tripventory.shared.domain.wrapped.WrappedTrip(null, "CAR", 2025),
            io.tripventory.shared.domain.wrapped.WrappedTrip(null, "TRAIN", 2025),
            io.tripventory.shared.domain.wrapped.WrappedTrip(null, "TRAIN", 2025)),
            motionCoverage = WrappedMotionCoverage(trips = WrappedReadCoverage.CACHED))
        val story = WrappedMotionAssembler.story(data, 2025, "en", StoryDuration.SHORT_15S, MotionFormat.STORY_9_16, currentYear = 2026)
        val rank = story.script!!.scenes.filterIsInstance<MotionScene.RankedList>().single()
        val rankedFacts = rank.factRefs.map { id -> story.renderSnapshot.facts.single { it.id == id } }
        val total = rankedFacts.first()
        assertEquals("motion.method.completedTrips", total.methodKey)
        assertEquals(io.tripventory.shared.domain.motion.MotionFactValue.Count(3), total.value)
        val facts = rankedFacts.drop(1)
        assertEquals(listOf("motion.mode.train", "motion.mode.car"), facts.map { it.labelKey })
        assertTrue(facts.all { it.methodKey == "motion.method.completedTripsByMode" })
        assertTrue(story.preview.snapshot.facts.none { it.methodKey == "motion.method.completedTripsByMode" })
        assertEquals(listOf(io.tripventory.shared.domain.motion.MotionFactValue.Count(2), io.tripventory.shared.domain.motion.MotionFactValue.Count(1)), facts.map { it.value })
        assertTrue(MotionFactValidator.validate(story.renderSnapshot).isEmpty())
    }

    @Test
    fun topThreeTripModesRetainTotalIncludingOmittedModes() {
        val data = WrappedInput(trips = listOf("CAR", "CAR", "CAR", "TRAIN", "TRAIN", "BUS", "FERRY").map {
            io.tripventory.shared.domain.wrapped.WrappedTrip(null, it, 2025)
        } + io.tripventory.shared.domain.wrapped.WrappedTrip(null, "CAR", 2024),
            motionCoverage = WrappedMotionCoverage(trips = WrappedReadCoverage.CACHED))
        val story = WrappedMotionAssembler.story(data, 2025, "en", StoryDuration.SHORT_15S, MotionFormat.STORY_9_16, currentYear = 2026)
        val rank = story.script!!.scenes.filterIsInstance<MotionScene.RankedList>().single()
        val facts = rank.factRefs.map { id -> story.renderSnapshot.facts.single { it.id == id } }
        assertEquals(listOf(7L, 3L, 2L, 1L), facts.map { (it.value as io.tripventory.shared.domain.motion.MotionFactValue.Count).n })
        assertEquals("motion.method.completedTrips", facts.first().methodKey)
        assertTrue(facts.drop(1).all { it.methodKey == "motion.method.completedTripsByMode" })
        assertEquals(450, story.timeline!!.totalFrames)
    }

    @Test
    fun sparseRecapRecommendationAndMissingAtlasDoNotDependOnSplitScenes() {
        val data = WrappedInput(countries = listOf(WrappedCountry("France", mapKey = "FRA")),
            countriesTotal = 195,
            motionCoverage = WrappedMotionCoverage(countries = WrappedReadCoverage.CACHED,
                countryDefinition = WrappedCountryDefinition(setOf("UN"), true, false, 360, false)))
        fun story(showGeography: Boolean, keys: Set<String>) = WrappedMotionAssembler.story(
            data, null, "en", StoryDuration.STANDARD_30S, MotionFormat.STORY_9_16,
            showGeography = showGeography, atlasAvailable = true, atlasKeys = keys, currentYear = 2026)
        val hidden = story(false, setOf("FRA"))
        val complete = story(true, setOf("FRA"))
        val missing = story(true, setOf("POL"))
        assertTrue(hidden.prefersShortRecap)
        assertTrue(complete.plan!!.beats.size > 1)
        assertTrue(complete.prefersShortRecap)
        assertTrue(missing.prefersShortRecap)
        assertFalse(hidden.hasMissingAtlasGeometry(setOf("POL")))
        assertFalse(complete.hasMissingAtlasGeometry(setOf("FRA")))
        assertTrue(missing.hasMissingAtlasGeometry(setOf("POL")))
        assertTrue(missing.script!!.scenes.none { it is MotionScene.MapSequence })
        assertEquals(null, wrappedGeographyNotice(hidden, false, WrappedAtlasStatus.READY, setOf("POL")))
        assertEquals(null, wrappedGeographyNotice(complete, true, WrappedAtlasStatus.READY, setOf("FRA")))
        assertEquals("motion.geo.partialAtlas", wrappedGeographyNotice(missing, true, WrappedAtlasStatus.READY, setOf("POL")))
        assertEquals(null, wrappedGeographyNotice(missing, true, WrappedAtlasStatus.FAILED, emptySet()))
        assertEquals(null, wrappedGeographyNotice(missing, true, WrappedAtlasStatus.LOADING, emptySet()))
    }

    @Test
    fun reducedMotionControlHonorsSystemPreferenceWithoutOverwritingManualChoice() {
        assertEquals(WrappedReducedMotionControl(false, true), wrappedReducedMotionControl(false, false))
        assertEquals(WrappedReducedMotionControl(true, true), wrappedReducedMotionControl(true, false))
        assertEquals(WrappedReducedMotionControl(true, false), wrappedReducedMotionControl(false, true))
        assertEquals(WrappedReducedMotionControl(true, false), wrappedReducedMotionControl(true, true))
    }

    @Test
    fun geographyChangesPresentationButNotSelectedMetricsOrBaseFacts() {
        val flights = input(20)
        val data = flights.copy(
            countries = listOf(WrappedCountry("France", "2020-05-01", mapKey = "FRA")),
            countriesTotal = 195,
            places = (1..25).map { io.tripventory.shared.domain.wrapped.WrappedPlace("id$it", "Place $it", 2020) },
            motionCoverage = flights.motionCoverage.copy(countries = WrappedReadCoverage.CACHED,
                countryDefinition = WrappedCountryDefinition(setOf("UN"), true, false, 360, false),
                places = WrappedReadCoverage.CACHED)
        )
        for (year in listOf(null, 2020)) for (duration in StoryDuration.entries) {
            val hidden = WrappedMotionAssembler.story(data, year, "en", duration, MotionFormat.STORY_9_16, currentYear = 2026)
            val shown = WrappedMotionAssembler.story(data, year, "en", duration, MotionFormat.STORY_9_16,
                showGeography = true, atlasAvailable = true, currentYear = 2026)
            assertEquals(hidden.preview.snapshot.facts, shown.preview.snapshot.facts)
            assertEquals(hidden.plan!!.beats.map { it.metric }.distinct(), shown.plan!!.beats.map { it.metric }.distinct())
            assertTrue(shown.script!!.scenes.any { it is MotionScene.MapSequence })
        }
    }

    @Test
    fun missingCountryDenominatorKeepsKnownAggregateAndGeography() {
        val data = WrappedInput(countries = listOf(WrappedCountry("France", mapKey = "FRA")),
            motionCoverage = WrappedMotionCoverage(countries = WrappedReadCoverage.CACHED,
                countryDefinition = WrappedCountryDefinition(setOf("UN"), true, false, 360, false)))
        val story = WrappedMotionAssembler.story(data, null, "en", StoryDuration.SHORT_15S, MotionFormat.STORY_9_16,
            showGeography = true, atlasAvailable = true, currentYear = 2026)
        val map = story.script!!.scenes.filterIsInstance<MotionScene.MapSequence>().single()
        assertEquals(io.tripventory.shared.domain.motion.MotionFactValue.Count(1),
            story.renderSnapshot.facts.single { it.id == map.factRefs.single() }.value)
        assertTrue(story.preview.incomplete)
    }

    @Test
    fun ongoingYearDoesNotCompareUnequalCalendarPeriods() {
        val base = input(3)
        val data = base.copy(flights = base.flights + base.flights.take(2).map { it.copy(year = 2019) },
            videoFlightCountsByYear = mapOf(2020 to 3L, 2019 to 2L))
        val ongoing = WrappedMotionAssembler.story(data, 2020, "en", StoryDuration.SHORT_15S,
            MotionFormat.STORY_9_16, currentYear = 2020)
        assertTrue(ongoing.script!!.scenes.none { it is MotionScene.Comparison })
        assertTrue(ongoing.script!!.scenes.any { it is MotionScene.Stat && it.headlineKey == "motion.story.year.recordedFlights" })
        val closed = WrappedMotionAssembler.story(data, 2020, "en", StoryDuration.SHORT_15S,
            MotionFormat.STORY_9_16, currentYear = 2021)
        assertTrue(closed.script!!.scenes.any { it is MotionScene.Comparison })
    }

    @Test
    fun unknownCacheIsNotZeroFlights() {
        val story = WrappedMotionAssembler.story(WrappedInput(), 2020, "en", StoryDuration.SHORT_15S, MotionFormat.STORY_9_16, currentYear = 2026)
        assertTrue(story.fallback)
        assertFalse(story.usesCachedReads)
    }
}
