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

    @Test
    fun membershipIsIndependentOfTheRepresentativeAircraft() {
        val albums = AviationAlbums.buildAircraftAlbums(catalog, setOf("B788", "B789"))
        for (code in listOf("B788", "B789", "B78X")) {
            assertTrue(AviationAlbums.albumsForAircraft(code, albums).any { it.id == AviationAlbumId.BOEING_FAMILIES })
        }
        val variants = catalog.filter { it.family == "787" } + catalog.last().copy(family = "787")
        val family = AircraftFamilyProgress("Boeing:787", "Boeing", "787", variants, setOf("B788", "B789", "B78X"), 3)
        assertEquals(3, family.totalCount)
        assertTrue(family.isComplete)
    }

    @Test
    fun rejectWrongAirportAndUnconfirmedDestinations() {
        val old = AirportSnapshotEntryDto("other", "WAW", "ZZZZ", "Other", lifecycleStatus = "ACTIVE")
        assertFalse(AviationAlbumId.AIRPORT_COMPLETION_PL in AviationAlbums.albumIdsForAirportEntry(old))
        assertEquals(null, AviationEvidence.destination("DIVERTED", null, "WAW"))
        assertEquals("KRK", AviationEvidence.destination("DIVERTED", "krk", "WAW"))
        assertEquals("WAW", AviationEvidence.destination("COMPLETED", null, "WAW"))
    }

    @Test
    fun sameDayRepeatsRequireActualOrdering() {
        val morning = RichFlownFlight("first", "B788", null, "KRK", "WAW", "LO", null, "2024-01-02",
            departureUtc = "2024-01-02T06:00:00Z")
        val later = morning.copy(flightId = "second", departureUtc = "2024-01-02T12:00:00Z")
        assertTrue(requireNotNull(AviationEvidence.order(morning, later)) < 0)
        assertTrue(requireNotNull(AviationEvidence.order(later, morning)) > 0)
        assertEquals(null, AviationEvidence.order(morning, later.copy(departureUtc = null)))
        assertEquals(null, AviationEvidence.order(morning, morning))
    }

    @Test
    fun carrierIdentityRequiresRecordedYearAndUniqueEra() {
        assertEquals(null, AviationEvidence.carrier("LO", null))
        assertEquals(null, AviationEvidence.carrier("LO", 1900))
        assertEquals("LOT:1929", AviationEvidence.carrier("LO", 2024)?.key)
        assertEquals(AviationEvidence.carrier("LOT", 2024), AviationEvidence.carrier("LO", 2024))
        val timed = RichFlownFlight("same", "B788", null, "KRK", "WAW", "LO", null, "2024-01-02")
        assertEquals(listOf(timed), AviationEvidence.unique(listOf(timed), listOf(timed.copy(typeCode = null))))
    }
}
