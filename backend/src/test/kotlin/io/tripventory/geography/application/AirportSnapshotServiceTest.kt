package io.tripventory.geography.application

import io.tripventory.geography.domain.Airport
import io.tripventory.shared.api.PublishedSightScore
import io.tripventory.shared.api.SightScore
import io.tripventory.shared.api.SightScoreStatus
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class AirportSnapshotServiceTest {
    private fun airport(code: String?, name: String = "${code ?: "NONE"} Airport", timeZoneId: String? = "Europe/Warsaw") = Airport(
        geoEntityId = UUID.nameUUIDFromBytes((code ?: name).toByteArray()),
        iataCode = code, icaoCode = null, name = name, cityName = null, countryName = null,
        latitude = 50.0, longitude = 19.0, lifecycleStatus = "ACTIVE", timeZoneId = timeZoneId
    )

    private var catalogReads = 0

    private fun service(vararg airports: Airport, cacheSeconds: Long = 0) = AirportSnapshotService(object : AirportCatalog {
        override fun findByIataCode(iataCode: String): Airport? = null
        override fun search(query: String, limit: Int, languageTag: String): List<Airport> = emptyList()
        override fun listIataAirports(): List<Airport> { catalogReads++; return airports.toList() }
    }, cacheSeconds)

    @Test
    fun `a cached snapshot is reused until it is invalidated`() {
        val s = service(airport("KRK"), cacheSeconds = 60)
        val first = s.snapshot()
        val second = s.snapshot()
        assertEquals(1, catalogReads)
        assertEquals(first.version, second.version)
        s.invalidate()
        s.snapshot()
        assertEquals(2, catalogReads)
    }

    @Test
    fun `without a cache every call reads the catalogue`() {
        val s = service(airport("KRK"))
        s.snapshot(); s.snapshot()
        assertEquals(2, catalogReads)
    }

    @Test
    fun `snapshot is sorted by IATA code and never lists airports without one`() {
        val snapshot = service(airport("KRK"), airport(null, "Historic field"), airport("CDG"), airport("FRA")).snapshot()

        assertEquals(listOf("CDG", "FRA", "KRK"), snapshot.airports.map { it.iataCode })
    }

    @Test
    fun `version does not depend on the order the catalogue returns airports in`() {
        val forward = service(airport("KRK"), airport("FRA"), airport("CDG")).snapshot()
        val reversed = service(airport("CDG"), airport("FRA"), airport("KRK")).snapshot()

        assertEquals(forward.version, reversed.version)
        assertEquals(16, forward.version.length)
        assertTrue(forward.version.all { it in "0123456789abcdef" })
    }

    @Test
    fun `version changes when any listed field changes or an airport is added`() {
        val base = service(airport("KRK"), airport("FRA")).snapshot().version

        assertNotEquals(base, service(airport("KRK", timeZoneId = "Europe/Berlin"), airport("FRA")).snapshot().version)
        assertNotEquals(base, service(airport("KRK", name = "Renamed"), airport("FRA")).snapshot().version)
        assertNotEquals(base, service(airport("KRK"), airport("FRA"), airport("CDG")).snapshot().version)
    }

    @Test
    fun `version distinguishes a missing value from an empty one and shifted field boundaries`() {
        fun withCity(city: String?, country: String?) = airport("KRK").copy(cityName = city, countryName = country)
        val versions = listOf(
            withCity(null, null), withCity("", null), withCity(null, ""), withCity("a", "b"), withCity("ab", ""), withCity("", "ab")
        ).map { service(it).snapshot().version }

        assertEquals(versions.size, versions.toSet().size)
    }

    @Test
    fun `an empty catalogue still has a stable version`() {
        assertEquals(service().snapshot().version, service().snapshot().version)
    }

    @Test
    fun `rarity facets change the version and feed AirportRarity v2`() {
        val plain = airport("KRK").copy(annualPassengers = 100_000)
        val faceted = plain.copy(elevationMeters = 3_000)
        assertNotEquals(AirportSnapshotService.versionOf(listOf(plain)), AirportSnapshotService.versionOf(listOf(faceted)))
        assertEquals("EPIC", AirportSnapshotService.assess(plain).tier?.name)
        assertEquals("LEGENDARY", AirportSnapshotService.assess(faceted).tier?.name)
    }

    @Test
    fun `an enplanement-only change alters the version so clients refetch the estimated rarity`() {
        val none = airport("KRK")
        val withBoardings = none.copy(annualEnplanements = 60_000, enplanementsYear = 2025, enplanementsSource = "https://www.faa.gov/x.pdf")
        assertNotEquals(AirportSnapshotService.versionOf(listOf(none)), AirportSnapshotService.versionOf(listOf(withBoardings)))
        assertNotEquals(
            AirportSnapshotService.versionOf(listOf(withBoardings)),
            AirportSnapshotService.versionOf(listOf(withBoardings.copy(enplanementsYear = 2024)))
        )
    }

    @Test
    fun `a closed airport with a vault tier is vaulted and an unknown tier name is ignored`() {
        val closed = airport("THF").copy(lifecycleStatus = "CLOSED", vaultedHistoricTier = "MYTHIC")
        assertEquals(true, AirportSnapshotService.assess(closed).isVaulted)
        assertEquals(false, AirportSnapshotService.assess(closed.copy(vaultedHistoricTier = "BOGUS")).isVaulted)
    }

    @Test
    fun `published scores travel with the snapshot and change its version`() {
        val krk = airport("KRK")
        val published = PublishedSightScore(
            SightScore(930, 920, 1000, 940, 950, rationale = "Synthetic rationale", source = "https://example.org/score",
                status = SightScoreStatus.REVIEWED),
            rank = 1, ordinal = 1, rankedCount = 1, reviewedOn = "2026-12-01"
        )
        val catalogue = object : AirportCatalog {
            override fun findByIataCode(iataCode: String): Airport? = null
            override fun search(query: String, limit: Int, languageTag: String): List<Airport> = emptyList()
            override fun listIataAirports(): List<Airport> = listOf(krk)
        }

        val rated = AirportSnapshotService(catalogue, airportScores = { mapOf(krk.geoEntityId to published) }).snapshot()
        val unrated = AirportSnapshotService(catalogue).snapshot()

        assertEquals(published, rated.scores[krk.geoEntityId])
        assertNotEquals(unrated.version, rated.version)
    }
}
