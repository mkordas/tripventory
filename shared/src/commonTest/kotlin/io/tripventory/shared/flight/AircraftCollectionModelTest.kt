package io.tripventory.shared.flight

import io.tripventory.shared.api.AircraftTypeDto
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.domain.AppRoutes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AircraftCollectionModelTest {
    private val sampleCatalogue = listOf(
        AircraftTypeDto("B788", "Boeing 787-8", 401, false, "Boeing", "787", "787-8", "JET", "IN_PRODUCTION", "SCHEDULED_PASSENGER", "ESSENTIALS", 242, "REFERENCE_LAYOUT"),
        AircraftTypeDto("B789", "Boeing 787-9", 782, false, "Boeing", "787", "787-9", "JET", "IN_PRODUCTION", "SCHEDULED_PASSENGER", "ESSENTIALS", 290, "REFERENCE_LAYOUT"),
        AircraftTypeDto("B78X", "Boeing 787-10", 146, false, "Boeing", "787", "787-10", "JET", "IN_PRODUCTION", "SCHEDULED_PASSENGER", "ESSENTIALS", 330, "REFERENCE_LAYOUT"),
        AircraftTypeDto("A359", "Airbus A350-900", 520, false, "Airbus", "A350", "A350-900", "JET", "IN_PRODUCTION", "SCHEDULED_PASSENGER", "ESSENTIALS", 440, "MAX_PASSENGERS"),
        AircraftTypeDto("A35K", "Airbus A350-1000", 90, false, "Airbus", "A350", "A350-1000", "JET", "IN_PRODUCTION", "SCHEDULED_PASSENGER", "ESSENTIALS", 480, "MAX_PASSENGERS"),
        AircraftTypeDto("CONC", "BAC/Aerospatiale Concorde", 20, true, "BAC/Aerospatiale", "Concorde", "Concorde", "JET", "OUT_OF_PRODUCTION", "HISTORICAL", "LEGACY", 100, "REFERENCE_LAYOUT"),
    ).map { it.toCatalogEntry() }

    private val airports = mapOf(
        "WAW" to AirportSnapshotEntryDto("a1", "WAW", "EPWA", "Warsaw Chopin", "Warsaw", "Poland", 52.1657, 20.9671, "Europe/Warsaw", "ACTIVE"),
        "JFK" to AirportSnapshotEntryDto("a2", "JFK", "KJFK", "John F. Kennedy", "New York", "United States", 40.6413, -73.7781, "America/New_York", "ACTIVE"),
        "ORD" to AirportSnapshotEntryDto("a3", "ORD", "KORD", "O'Hare", "Chicago", "United States", 41.9742, -87.9073, "America/Chicago", "ACTIVE"),
    )

    @Test
    fun buildsHierarchyTailsDatesDistanceAndHonestUnknowns() {
        val flown = listOf(
            RichFlownFlight("f1", "b788", "sp-lra", "WAW", "JFK", "LO", "LOT Polish Airlines", "2024-05-10"),
            RichFlownFlight("f2", "B788", "SP-LRA", "JFK", "WAW", "LO", "LOT Polish Airlines", "2024-05-18"),
            RichFlownFlight("f3", "B789", "SP-LSA", "WAW", "ORD", "LO", "LOT Polish Airlines", "2025-07-04"),
            RichFlownFlight("f4", "ZZZZ", null, "WAW", "JFK", "XX", "Synthetic Carrier", null),
        )
        val byIcao = sampleCatalogue.associateBy { it.icao }
        val records = AircraftCollectionBuilder.buildRecords(flown, byIcao, airports)
        val recMap = records.associateBy { it.typeCode }

        val b788 = requireNotNull(recMap["B788"])
        assertEquals(2, b788.flights)
        assertEquals("2024-05-10", b788.firstFlownDate)
        assertEquals("2024-05-18", b788.latestFlownDate)
        assertEquals(listOf("SP-LRA" to 2), b788.repeatTails)
        assertNotNull(b788.totalDistanceKm)
        assertTrue(b788.totalDistanceKm!! > 13_000.0)

        val unknown = requireNotNull(recMap["ZZZZ"])
        assertFalse(unknown.isKnownType)
        assertNull(unknown.rarity)
        assertEquals("ZZZZ", unknown.label)

        val families = AircraftCollectionBuilder.buildFamilies(sampleCatalogue, recMap)
        val dreamliner = families.first { it.family == "787" }
        assertEquals(2, dreamliner.collectedCount)
        assertEquals(3, dreamliner.totalCount)
        assertEquals(3, dreamliner.totalFlights)

        val airlines = AircraftCollectionBuilder.buildAirlines(flown)
        val lot = airlines.first { it.code == "LO" }
        assertEquals(3, lot.flights)
        assertEquals(listOf("B788", "B789"), lot.aircraftTypes)
    }

    @Test
    fun aviationRoutesRoundTripAndRejectInvalidCodes() {
        assertEquals(AppRoute.FlightsCollection(null), AppRoutes.parse("#/flights/collection"))
        assertEquals("#/flights/collection", AppRoutes.toHash(AppRoute.FlightsCollection(null)))
        assertEquals(AppRoute.FlightsCollection("aircraft"), AppRoutes.parse("#/flights/collection/aircraft"))
        assertEquals("#/flights/collection/airports", AppRoutes.toHash(AppRoute.FlightsCollection("airports")))
        assertEquals(AppRoute.FlightsCollection(null), AppRoutes.parse("#/flights/collection/bogus"))

        val passport = AppRoute.AircraftPassport("B789", "flight-1234")
        assertEquals("#/flights/aircraft/B789?fromFlight=flight-1234", AppRoutes.toHash(passport))
        assertEquals(passport, AppRoutes.parse("#/flights/aircraft/b789?fromFlight=flight-1234"))
        assertEquals(AppRoute.AircraftPassport("A35K"), AppRoutes.parse("#/flights/aircraft/A35K"))
        assertEquals(AppRoute.FlightsCollection("aircraft"), AppRoutes.parse("#/flights/aircraft/INVALIDCODE"))
    }
}
