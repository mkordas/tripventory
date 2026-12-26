package io.tripventory.shared.domain.wrapped

import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.offline.airports.FlightEndpoints
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AtlasRingsTest {
    private fun flight(type: String?, tier: RarityTier? = null) = WrappedFlight(2024, 5, "LHR", "JFK", aircraftType = type, aircraftTier = tier)
    private fun ring(input: WrappedInput, d: AtlasRingDomain) = AtlasRings.of(input).first { it.domain == d }

    private val input = WrappedInput(
        flights = listOf(flight("A388", RarityTier.EPIC), flight("B77W", RarityTier.RARE), flight("A388", RarityTier.EPIC)),
        airports = listOf(WrappedAirport("LHR", "Heathrow", tier = RarityTier.COMMON), WrappedAirport("JFK", "JFK", tier = RarityTier.UNCOMMON)),
        countries = listOf(WrappedCountry("Iceland", annualVisitors = 2_000_000), WrappedCountry("Tuvalu", annualVisitors = 3_000)),
        countriesTotal = 8,
        sights = listOf(WrappedSight("A", null, 1, true), WrappedSight("B", null, 2, false), WrappedSight("C", null, 3, false), WrappedSight("D", null, 4, false)),
        setProgress = listOf(WrappedSetProgress("a", "t", 3, 3, RarityTier.RARE), WrappedSetProgress("b", "t", 1, 5, null))
    )

    @Test fun ringsComeInTheFixedDomainOrder() {
        assertEquals(AtlasRingDomain.entries, AtlasRings.of(input).map { it.domain })
    }

    @Test fun sameCountsGiveIdenticalGeometryAndOneNewCountryMovesOnlyThatRing() {
        assertEquals(AtlasRings.of(input), AtlasRings.of(input))
        val more = input.copy(countries = input.countries + WrappedCountry("Japan"))
        val before = AtlasRings.of(input)
        val after = AtlasRings.of(more)
        assertEquals(90f, before[0].sweepDegrees) // 2 of 8
        assertEquals(135f, after[0].sweepDegrees) // 3 of 8
        assertEquals(before.drop(1), after.drop(1))
    }

    @Test fun shareIsCappedAtOneFullTurn() {
        val over = AtlasRing(AtlasRingDomain.COUNTRIES, 12, 10, null)
        assertEquals(1f, over.fraction)
        assertEquals(360f, over.sweepDegrees)
    }

    @Test fun zeroAndUnknownAreDifferentPictures() {
        val zero = AtlasRing(AtlasRingDomain.SETS, 0, 4, null)
        val unknownTotal = AtlasRing(AtlasRingDomain.AIRPORTS, 3, null, null)
        val unknownCount = AtlasRing(AtlasRingDomain.COUNTRIES, null, 10, null)
        assertEquals(0f, zero.fraction)
        assertNull(unknownTotal.fraction)
        assertNull(unknownCount.fraction)
        assertEquals(0f, zero.sweepDegrees)
    }

    @Test fun domainsUseTheirExistingDenominatorsAndRarestItem() {
        val rings = AtlasRings.of(input)
        assertEquals(2 to 8, rings[0].collected!! to rings[0].total!!)
        assertEquals(2, rings[1].collected); assertNull(rings[1].total); assertEquals(RarityTier.UNCOMMON, rings[1].tier)
        assertEquals(1 to 4, rings[2].collected!! to rings[2].total!!)
        assertEquals(1 to 2, rings[3].collected!! to rings[3].total!!); assertEquals(RarityTier.RARE, rings[3].tier)
        assertEquals(2, rings[4].collected); assertEquals(RarityTier.EPIC, rings[4].tier)
    }

    @Test fun missingCatalogueRowsDoNotChangeAirportCount() {
        val missing = input.copy(airports = emptyList())
        val duplicate = input.copy(airports = input.airports + input.airports.first())
        assertEquals(2, ring(missing, AtlasRingDomain.AIRPORTS).collected)
        assertEquals(2, ring(duplicate, AtlasRingDomain.AIRPORTS).collected)
    }

    @Test fun cachedEmptyCountriesAndFlightsAreKnownZero() {
        val empty = WrappedInput(countriesTotal = 10, motionCoverage = WrappedMotionCoverage(
            timedFlights = WrappedReadCoverage.CACHED, countries = WrappedReadCoverage.CACHED
        ))
        assertEquals(0f, ring(empty, AtlasRingDomain.COUNTRIES).fraction)
        assertEquals(0, ring(empty, AtlasRingDomain.AIRPORTS).collected)
        assertEquals(0, ring(empty, AtlasRingDomain.AIRCRAFT).collected)
    }

    @Test fun aircraftProgressCountsOnlyDistinctRecordedCatalogueTypes() {
        val catalogue = setOf("A388", "B77W", "E195")
        val fleet = input.copy(aircraftCatalogue = catalogue, flights = input.flights + flight(" a388 ") + flight("TEST"),
            motionCoverage = WrappedMotionCoverage(timedFlights = WrappedReadCoverage.CACHED))
        val aircraft = AtlasRingDomain.AIRCRAFT
        assertEquals(2f / 3, ring(fleet, aircraft).fraction)
        assertEquals(0f, ring(fleet.copy(flights = listOf(flight(null))), aircraft).fraction)
        assertNull(ring(WrappedInput(aircraftCatalogue = catalogue), aircraft).collected)
        assertNull(ring(fleet.copy(aircraftCatalogue = emptySet()), aircraft).collected)
    }

    @Test fun incompleteSetsNeverClaimCompletion() {
        val partial = input.copy(worldmarkSetsComplete = false)
        val unknown = input.copy(setProgress = listOf(WrappedSetProgress("a", "t", 3, 3, null, collectedKnown = false)))
        assertNull(ring(partial, AtlasRingDomain.SETS).fraction)
        assertNull(ring(unknown, AtlasRingDomain.SETS).fraction)
    }

    @Test fun placeRingUsesOnlyCuratedSightRarity() {
        val visited = input.sights.first().copy(tier = RarityTier.RARE)
        val more = input.copy(sights = listOf(visited) + input.sights.drop(1),
            places = listOf(WrappedPlace("other", "Other", tier = RarityTier.EPIC)))
        assertEquals(RarityTier.RARE, ring(more, AtlasRingDomain.PLACES).tier)
        assertNull(ring(more.copy(sights = emptyList()), AtlasRingDomain.PLACES).collected)
    }

    @Test fun airportIdentityCountIncludesGroundVisitsAndActualDivertedDestination() {
        val catalog = listOf(
            AirportSnapshotEntryDto("a", "AAA", null, "A", lifecycleStatus = "ACTIVE"),
            AirportSnapshotEntryDto("b", "BBB", null, "B", lifecycleStatus = "ACTIVE"),
            AirportSnapshotEntryDto("c", "CCC", null, "C", lifecycleStatus = "ACTIVE")
        )
        val flights = listOf(FlightEndpoints("DIVERTED", "AAA", "ZZZ", "BBB"), FlightEndpoints("PLANNED", "AAA", "ZZZ"))
        val evidence = AtlasRings.airportEvidence(catalog, flights, setOf("a", "c"), true)
        assertEquals(setOf("a", "b", "c"), evidence.ids)
        assertEquals(3, evidence.ring.collected)
        assertEquals(evidence.ring, AtlasRings.airportRing(catalog, flights, setOf("a", "c"), true))
        val partial = AtlasRings.airportRing(catalog, flights, setOf("c"), false)
        assertNull(partial.collected)
        assertTrue(AtlasRings.hasAnything(listOf(partial)))
        assertNull(AtlasRings.airportRing(catalog + AirportSnapshotEntryDto("old", "AAA", null, "Old A", lifecycleStatus = "ACTIVE"), flights, emptySet(), true).collected)
        assertNull(AtlasRings.airportRing(catalog, listOf(FlightEndpoints("COMPLETED", "AAA", "ZZZ")), emptySet(), true).collected)
    }

    @Test fun emptyHistoryHasNoEmblemAndNoWorldmarkSlides() {
        assertTrue(!AtlasRings.hasAnything(AtlasRings.of(WrappedInput())))
        assertTrue(WrappedDeckBuilder.build(WrappedInput()).none { it.kind == WrappedSlideKind.WORLDMARK })
    }

    @Test fun worldmarkTemplatesAreLifetimeOnlyAndCarryNoNamesOrDates() {
        val lifetime = WrappedDeckBuilder.build(input)
        val cover = lifetime.first { it.kind == WrappedSlideKind.ATLAS_COVER }
        assertEquals(4, cover.lines.size) // three totals and the lens
        assertEquals(WrappedValue.TextKey("wrapped.lifetime"), cover.lines.last().value)
        assertTrue(lifetime.first { it.kind == WrappedSlideKind.WORLDMARK }.rings.size == 5)
        assertTrue(WrappedDeckBuilder.build(input, 2024).none { it.kind == WrappedSlideKind.WORLDMARK || it.kind == WrappedSlideKind.ATLAS_COVER })
        val hidden = WrappedDeckBuilder.build(input, redaction = WrappedRedaction(numbersOnly = true))
        assertTrue(hidden.filter { it.rings.isNotEmpty() }.all { s -> s.lines.all { it.kind == WrappedLineKind.FIGURE } })
    }
}
