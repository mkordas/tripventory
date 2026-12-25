package io.tripventory.compose.wrapped

import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.CountryItemDto
import io.tripventory.shared.api.SightCatalogItemDto
import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.domain.wrapped.*
import kotlin.test.Test
import kotlin.test.assertEquals

class WorldmarkSnapshotTest {
    @Test
    fun membersMatchEachVisibleCounterAndOnlyIncludeCollectedEvidence() {
        val flight = WrappedFlight(2020, 5, "KRK", "FRA", aircraftType = "A320")
        val snapshot = WorldmarkSnapshot(WrappedInput(
            countries = listOf(WrappedCountry("Poland"), WrappedCountry("Germany")),
            airports = listOf(WrappedAirport("KRK", "Kraków"), WrappedAirport("FRA", "Frankfurt")),
            sights = listOf(WrappedSight("Visited", "Poland", 1, true), WrappedSight("Unvisited", "France", 2, false)),
            flights = listOf(flight, flight, flight.copy(aircraftType = "E195"))
        ), WorldmarkPlaces().apply {
            countries += CountryItemDto("pl", "Poland", mapKey = "PL", visited = true)
            countries += CountryItemDto("de", "Germany", mapKey = "DE", visited = true)
            airports += AirportSnapshotEntryDto("airport1", "KRK", name = "Kraków", lifecycleStatus = "ACTIVE")
            airports += AirportSnapshotEntryDto("airport2", "FRA", name = "Frankfurt", lifecycleStatus = "ACTIVE")
            sights += SightCatalogItemDto("entry", "place", 1, "LANDMARK", "Visited", "Poland", visited = true)
        })
        val labels = mapOf("A320" to "Airbus A320", "E195" to "Embraer E195")
        val members = snapshot.rings.associate { it.domain to snapshot.members(it.domain, labels) }
        assertEquals(4, members.size)
        assertEquals(AppRoute.EntityCard("airport2", overviewRoot = "airport2"), members.getValue(AtlasRingDomain.AIRPORTS).first().route)
        assertEquals(AppRoute.CountryProfile("DE"), members.getValue(AtlasRingDomain.COUNTRIES).first().route)
        assertEquals(AppRoute.EntityCard("place", overviewRoot = "place"), members.getValue(AtlasRingDomain.PLACES).single().route)
        assertEquals(null, members.getValue(AtlasRingDomain.AIRCRAFT).first().route)
        snapshot.rings.forEach { assertEquals(it.collected, members.getValue(it.domain).size) }
        assertEquals(listOf("Germany", "Poland"), members.getValue(AtlasRingDomain.COUNTRIES).map { it.name })
        assertEquals(listOf("FRA", "KRK"), members.getValue(AtlasRingDomain.AIRPORTS).map { it.code })
        assertEquals(listOf("Visited"), members.getValue(AtlasRingDomain.PLACES).map { it.name })
        assertEquals(listOf("Airbus A320", "Embraer E195"), members.getValue(AtlasRingDomain.AIRCRAFT).map { it.name })
    }

    @Test
    fun airportKnownOnlyFromHistoryOpensItsFullProfile() {
        val places = WorldmarkPlaces().apply { missingAirports["historical"] = "Former airport" }
        val row = WorldmarkSnapshot(WrappedInput(), places).members(AtlasRingDomain.AIRPORTS, emptyMap()).single()
        assertEquals(AppRoute.EntityCard("historical", overviewRoot = "historical"), row.route)
    }
}
