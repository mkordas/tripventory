package io.tripventory.shared.flight

import io.tripventory.shared.api.AircraftTypeDto
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.offline.airports.AviationTrait
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AviationAlbumsTest {
    private val catalog = listOf(
        AircraftTypeDto("B788", "Boeing 787-8", 401, false, "Boeing", "787", "787-8", "JET", "IN_PRODUCTION", "SCHEDULED_PASSENGER", "ESSENTIALS"),
        AircraftTypeDto("B789", "Boeing 787-9", 782, false, "Boeing", "787", "787-9", "JET", "IN_PRODUCTION", "SCHEDULED_PASSENGER", "ESSENTIALS"),
        AircraftTypeDto("B78X", "Boeing 787-10", 146, false, "Boeing", "787", "787-10", "JET", "IN_PRODUCTION", "SCHEDULED_PASSENGER", "ESSENTIALS"),
        AircraftTypeDto("A359", "Airbus A350-900", 520, false, "Airbus", "A350", "A350-900", "JET", "IN_PRODUCTION", "SCHEDULED_PASSENGER", "ESSENTIALS"),
        AircraftTypeDto("A35K", "Airbus A350-1000", 90, false, "Airbus", "A350", "A350-1000", "JET", "IN_PRODUCTION", "SCHEDULED_PASSENGER", "ESSENTIALS"),
        AircraftTypeDto("CONC", "Concorde", 20, true, "BAC/Aerospatiale", "Concorde", "Concorde", "JET", "OUT_OF_PRODUCTION", "HISTORICAL", "LEGACY"),
        AircraftTypeDto("B741", "Boeing 747-100", 167, true, "Boeing", "747", "747-100", "JET", "OUT_OF_PRODUCTION", "HISTORICAL", "LEGACY"),
    ).map { it.toCatalogEntry() }

    @Test
    fun almostCompleteExcludesLegacyAndRanksClosestAttainableFirst() {
        val albums = AviationAlbums.buildAircraftAlbums(catalog, setOf("B788", "B789", "A359", "CONC"))
        val ranked = AviationAlmostComplete.rank(albums, limit = 5)

        assertTrue(ranked.none { it.album.id.isLegacy }, "Legacy albums must not be recommended as attainable goals")
        assertTrue(ranked.isNotEmpty())
        val dreamliner = ranked.firstOrNull { it.album.id == AviationAlbumId.DREAMLINER_FAMILY }
        assertEquals(2, dreamliner?.album?.done)
        assertEquals(1, dreamliner?.album?.remaining)
    }

    @Test
    fun fixedCountryEditionsPreservePublishedDenominatorAndHighAltitudeUsesTrait() {
        val airports = listOf(
            AirportSnapshotEntryDto("pl1", "WAW", "EPWA", "Warsaw Chopin", "Warsaw", "Poland", 52.16, 20.96, "Europe/Warsaw", "ACTIVE"),
            AirportSnapshotEntryDto("pl2", "KRK", "EPKK", "Krakow", "Krakow", "Poland", 50.07, 19.78, "Europe/Warsaw", "ACTIVE"),
            AirportSnapshotEntryDto("hi1", "LPB", "SLLP", "El Alto", "La Paz", "Bolivia", -16.51, -68.19, "America/La_Paz", "ACTIVE", aviationTraits = listOf(AviationTrait.HIGH_ELEVATION.name), elevationMeters = 4061),
            AirportSnapshotEntryDto("va1", "THF", "EDDI", "Tempelhof", "Berlin", "Germany", 52.47, 13.40, "Europe/Berlin", "CLOSED", isVaulted = true),
        )
        val albums = AviationAlbums.buildAirportAlbums(airports, setOf("pl1", "hi1"))
        val pl = albums.first { it.id == AviationAlbumId.AIRPORT_COMPLETION_PL }
        // Fixed 2026 roster must never shrink because local snapshot contains only 2 Polish airports
        assertEquals(15, pl.total)
        assertEquals(1, pl.done)

        val high = albums.first { it.id == AviationAlbumId.HIGH_ALTITUDE_AIRPORTS }
        assertEquals(1, high.total)
        assertTrue(high.isComplete)

        assertEquals(listOf(AviationAlbumId.AIRPORT_COMPLETION_PL), AviationAlbums.albumIdsForAirportEntry(airports[0]))
        assertEquals(listOf(AviationAlbumId.HIGH_ALTITUDE_AIRPORTS), AviationAlbums.albumIdsForAirportEntry(airports[2]))
        assertEquals(listOf(AviationAlbumId.VAULTED_LEGENDS), AviationAlbums.albumIdsForAirportEntry(airports[3]))
        assertFalse(AviationAlbumId.MEGA_HUBS_30 in AviationAlbums.albumIdsForAirportEntry(airports[0]))
    }
}
