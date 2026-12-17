package io.tripventory.shared.domain.wrapped

import io.tripventory.shared.domain.motion.MotionFactPrecision
import io.tripventory.shared.domain.motion.MotionFactScopeKind
import io.tripventory.shared.domain.motion.MotionFactValidator
import io.tripventory.shared.domain.motion.MotionFactValue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class WrappedMotionSnapshotTest {
    private val timedCache = WrappedMotionCoverage(timedFlights = WrappedReadCoverage.CACHED)
    private val definition = WrappedCountryDefinition(setOf("UN", "UK_SPLIT"), true, false, 360, false)

    @Test
    fun missingCacheAndKnownEmptyCacheAreDifferent() {
        val missing = build(WrappedInput(), 2025)
        val empty = build(WrappedInput(motionCoverage = timedCache), 2025)

        assertFalse(missing.usesCachedReads)
        assertTrue(empty.usesCachedReads)
        assertEquals(MotionFactValue.Unknown, missing.snapshot.facts.first().value)
        assertEquals(MotionFactValue.Count(0), empty.snapshot.facts.first().value)
        assertEquals(MotionFactValue.Measure(0, "km"), empty.snapshot.facts.last().value)
        val ambiguous = WrappedInput(
            flights = listOf(flight(2025).copy(distanceHasAmbiguousEndpoints = true)),
            motionCoverage = timedCache
        )
        assertEquals(MotionFactValue.Unknown, build(ambiguous, 2025).snapshot.facts.last().value)
    }

    @Test
    fun localCombinedFlightCountsNeverChangeTheExportV1Contract() {
        val input = WrappedInput(flights = listOf(flight(2025)), motionCoverage = timedCache,
            videoFlightCountsByYear = mapOf(2024 to 2L, 2025 to 3L),
            videoFlightDistancesByYear = mapOf(2024 to 200.0, 2025 to 300.0))
        val annual = build(input, 2025).snapshot.facts.first()
        assertEquals("motion.method.recordedFlights", annual.methodKey)
        assertEquals(MotionFactValue.Count(3), annual.value)
        assertEquals(MotionFactValue.Count(5), build(input).snapshot.facts.first().value)
        val annualDistance = build(input, 2025).snapshot.facts[1]
        assertEquals("motion.method.recordedFlightGreatCircle", annualDistance.methodKey)
        assertEquals(MotionFactValue.Measure(300, "km"), annualDistance.value)
        assertEquals(MotionFactPrecision.APPROXIMATE, annualDistance.precision)
        assertEquals(MotionFactValue.Measure(500, "km"), build(input).snapshot.facts[1].value)
        val partial = input.copy(videoFlightDistancesByYear = mapOf(2025 to 300.0))
        assertEquals(MotionFactValue.Unknown, build(partial).snapshot.facts[1].value)
        assertEquals(MotionFactValue.Measure(300, "km"), build(partial, 2025).snapshot.facts[1].value)
        val export = WrappedMotionSnapshot.buildExportFacts(input, 2025, "en", "catalogue-2026.12")
        assertEquals("motion.method.timedFlightsLocal", export.facts.first().methodKey)
        assertEquals(MotionFactValue.Count(1), export.facts.first().value)
        assertEquals(MotionFactValue.Count(1), build(input.copy(videoFlightCountsByYear = null), 2025).snapshot.facts.first().value)
    }

    @Test
    fun dateOnlyYearHasMatchingPassportAndVideoWithoutChangingExport() {
        val data = WrappedInput(motionCoverage = timedCache, videoFlightCountsByYear = mapOf(2024 to 2L),
            videoFlightDistancesByYear = mapOf(2024 to 456.6))
        val card = WrappedDeckBuilder.build(data, 2024).first()
        assertEquals(WrappedSlideKind.YEAR_PASSPORT, card.kind)
        assertEquals(WrappedValue.Count(2), card.lines.single { it.labelKey == "wrapped.line.flights" }.value)
        assertEquals(WrappedValue.Kilometres(457), card.lines.single { it.labelKey == "wrapped.line.distance" }.value)
        assertEquals(MotionFactValue.Count(2), build(data, 2024).snapshot.facts.first().value)
        assertEquals(MotionFactValue.Measure(457, "km"), build(data, 2024).snapshot.facts[1].value)
        assertEquals(MotionFactValue.Count(0), WrappedMotionSnapshot.buildExportFacts(data, 2024, "en", "catalogue-2026.12").facts.first().value)
        val missing = data.copy(videoFlightDistancesByYear = emptyMap())
        assertTrue(WrappedDeckBuilder.build(missing, 2024).first().lines.none { it.labelKey == "wrapped.line.distance" })
        assertTrue(build(data.copy(videoFlightCountsByYear = null), 2024).incomplete)
    }

    @Test
    fun yearUsesDepartureLocalPeriodAndDoesNotInventAnnualAwards() {
        val input = WrappedInput(
            flights = listOf(flight(2024), flight(2025), flight(2025, km = null)),
            countries = listOf(WrappedCountry("Private country", "2025-01-01")),
            countriesTotal = 195,
            setProgress = listOf(WrappedSetProgress("canonical-set", "private-title", 7, 10, null)),
            trophies = 1,
            motionCoverage = timedCache.copy(countries = WrappedReadCoverage.CACHED, countryDefinition = definition)
        )
        val annual = build(input, 2025).snapshot.facts
        assertEquals(3, annual.size)
        assertTrue(annual.all { it.scope.kind == MotionFactScopeKind.YEAR && it.scope.year == 2025 })
        assertEquals(MotionFactValue.Count(2), annual.first().value)
        assertEquals(MotionFactValue.Unknown, annual[1].value)
        assertEquals(MotionFactValue.Count(1), annual.last().value)

        val lifetime = build(input).snapshot.facts
        assertEquals(MotionFactValue.Count(3), lifetime.first().value)
        assertEquals(MotionFactValue.Count(1, 195), lifetime[2].value)
        assertEquals(MotionFactScopeKind.LIFETIME, lifetime[2].scope.kind)
        assertTrue(lifetime.drop(3).all { it.scope.kind == MotionFactScopeKind.CURRENT })
        val changedDefinition = input.copy(motionCoverage = input.motionCoverage.copy(
            countryDefinition = definition.copy(countIntegralOverseasInSovereign = true)
        ))
        assertNotEquals(lifetime[2].id, build(changedDefinition).snapshot.facts[2].id)
        assertEquals(lifetime[2].id, build(input, locale = "pl").snapshot.facts[2].id)
    }

    @Test
    fun privateFieldsDoNotAffectTheRendererInputAcrossLocales() {
        val first = WrappedInput(
            flights = listOf(flight(2025)),
            airports = listOf(WrappedAirport("SECRET", "Private airport", latitude = 12.345, longitude = 67.890)),
            setProgress = listOf(WrappedSetProgress("canonical-set", "private-title", 4, 10, null)),
            motionCoverage = timedCache
        )
        val second = first.copy(
            flights = listOf(flight(2025).copy(originCode = "ABC", flightNumber = "other", registration = "other")),
            airports = emptyList(),
            setProgress = first.setProgress.map { it.copy(titleKey = "other") }
        )
        for (locale in listOf("en", "pl", "de", "es", "fr", "it", "pt")) {
            val snapshot = build(first, locale = locale).snapshot
            assertEquals(snapshot, build(second, locale = locale).snapshot)
            assertTrue(MotionFactValidator.validate(snapshot).isEmpty())
            assertEquals(MotionFactPrecision.APPROXIMATE, snapshot.facts[1].precision)
            val json = MotionFactValidator.canonicalJson(snapshot)
            listOf("SECRET", "Private airport", "12.345", "67.89", "PRIVATE123", "canonical-set", "private-title")
                .forEach { assertFalse(it in json) }
        }
    }

    @Test
    fun geographyProjectionNeverIncludesRawCoordinatesOrDates() {
        val data = WrappedInput(
            countries = listOf(
                WrappedCountry("Poland", "2025-01-02", 50.123, 19.456, mapKey = "POL", flagEmoji = "🇵🇱"),
                WrappedCountry("France", "2024-01-02", mapKey = "FRA"),
                WrappedCountry("Unknown", "2025-01-02")
            ),
            countriesTotal = 195,
            motionCoverage = timedCache.copy(countries = WrappedReadCoverage.CACHED, countryDefinition = definition)
        )
        val hidden = build(data)
        assertTrue(hidden.geography.isEmpty())
        assertFalse(hidden.snapshot.privacy.showNames)
        val visible = WrappedMotionSnapshot.build(data, 2025, "en", "catalogue-2026.12", showGeography = true)
        assertEquals(listOf(WrappedMotionCountry("POL", "Poland", null, "🇵🇱")), visible.geography)
        assertEquals(MotionFactValue.Count(2), visible.snapshot.facts.single { it.labelKey == "motion.fact.recentCountries" }.value)
        assertEquals(MotionFactValue.Count(2), build(data, 2025).snapshot.facts.single { it.labelKey == "motion.fact.recentCountries" }.value)
        assertTrue(visible.incomplete)
        assertTrue(visible.snapshot.privacy.showNames)
        assertTrue(MotionFactValidator.validate(visible.snapshot).isEmpty())
        val serialized = MotionFactValidator.canonicalJson(visible.snapshot)
        listOf("Poland", "POL", "2025-01-02", "50.123", "19.456").forEach { assertFalse(it in serialized) }
        val missing = WrappedMotionSnapshot.build(data.copy(motionCoverage = timedCache), null, "en", "catalogue-2026.12", showGeography = true)
        assertTrue(missing.geography.isEmpty())
    }

    @Test
    fun datedAttractionsAndTripsAreCountedOnlyFromKnownSources() {
        val data = WrappedInput(
            places = listOf(WrappedPlace("a", "Private name", 2025), WrappedPlace("a", "Private name", 2025),
                WrappedPlace("b", "Other", 2024), WrappedPlace("c", "Undated")),
            trips = listOf(WrappedTrip("Private trip", "CAR", 2025), WrappedTrip(null, "CAR", 2024)),
            motionCoverage = timedCache.copy(places = WrappedReadCoverage.CACHED, trips = WrappedReadCoverage.CACHED),
        )
        val preview = build(data, 2025)
        val facts = preview.snapshot.facts.associateBy { it.labelKey }
        assertEquals(MotionFactValue.Count(1), facts.getValue("motion.fact.recordedAttractions").value)
        assertEquals(MotionFactValue.Count(1), facts.getValue("motion.fact.completedTrips").value)
        assertTrue(preview.incomplete) // undated attraction is excluded from the year
        assertTrue(build(data.copy(motionCoverage = timedCache), 2025).snapshot.facts.none { it.labelKey == "motion.fact.recordedAttractions" })
        assertFalse("Private name" in MotionFactValidator.canonicalJson(preview.snapshot))
    }

    @Test
    fun localCountOnlyDoesNotChangePinnedExportCountryDefinition() {
        val known = WrappedInput(countries = listOf(WrappedCountry("France", mapKey = "FRA")),
            motionCoverage = timedCache.copy(countries = WrappedReadCoverage.SUPPLIED, countryDefinition = definition))
        fun selected(snapshot: io.tripventory.shared.domain.motion.MotionFactSnapshot) =
            snapshot.facts.single { it.methodKey == "motion.method.selectedCountryList" }
        fun exported(input: WrappedInput) = WrappedMotionSnapshot.buildExportFacts(input, null, "en", "catalogue-2026.12")
        assertEquals(MotionFactValue.Count(1), selected(build(known).snapshot).value)
        assertEquals(MotionFactValue.Unknown, selected(exported(known)).value)
        val valid = known.copy(countriesTotal = 195)
        assertEquals(selected(build(valid).snapshot), selected(exported(valid)))
        for (invalid in listOf(
            known.copy(countries = emptyList(), motionCoverage = known.motionCoverage.copy(
                countryDefinition = definition.copy(categories = emptySet()))),
            known.copy(countriesTotal = 0),
        )) {
            assertEquals(MotionFactValue.Unknown, selected(build(invalid).snapshot).value)
            assertEquals(MotionFactValue.Unknown, selected(exported(invalid)).value)
        }
    }

    @Test
    fun localOnlyMetricsNeverExtendExportV1() {
        val data = WrappedInput(countries = listOf(WrappedCountry("France", "2025-01-01", mapKey = "FRA")),
            countriesTotal = 195, places = listOf(WrappedPlace("id", "Place", 2025)),
            trips = listOf(WrappedTrip(null, "CAR", 2025)),
            motionCoverage = timedCache.copy(countries = WrappedReadCoverage.SUPPLIED, countryDefinition = definition,
                places = WrappedReadCoverage.SUPPLIED, trips = WrappedReadCoverage.SUPPLIED))
        val local = build(data, 2025).snapshot
        val export = WrappedMotionSnapshot.buildExportFacts(data, 2025, "en", "catalogue-2026.12")
        assertEquals(5, local.facts.size)
        assertEquals(listOf("motion.method.timedFlightsLocal", "motion.method.timedFlightGreatCircle"), export.facts.map { it.methodKey })
        assertEquals(local.facts.take(2), export.facts)
        assertFalse(export.privacy.showNames)
    }

    @Test
    fun snapshotsAreBoundedAndSortSetFactsByStableIdentity() {
        val sets = (0..510).map { WrappedSetProgress("set-$it", "unused", 0, 10, null, collectedKnown = false) }
        val snapshot = build(WrappedInput(setProgress = sets)).snapshot
        assertEquals(500, snapshot.facts.size)
        assertEquals(snapshot, build(WrappedInput(setProgress = sets.reversed())).snapshot)
        assertTrue(snapshot.facts.all { it.value == MotionFactValue.Unknown })
    }

    private fun flight(year: Int, km: Double? = 1234.5) =
        WrappedFlight(year, 1, "SECRET", "XXX", "PRIVATE123", "PRIVATE123", distanceKm = km)

    private fun build(input: WrappedInput, year: Int? = null, locale: String = "en") =
        WrappedMotionSnapshot.build(input, year, locale, "catalogue-2026.12")
}
