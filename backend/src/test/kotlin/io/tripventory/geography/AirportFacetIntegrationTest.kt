package io.tripventory.geography

import io.tripventory.backend.TripventoryApplication
import io.tripventory.geography.imports.OurAirportsImportService
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Testcontainers

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class])
@ActiveProfiles("local")
class AirportFacetIntegrationTest {
    @Autowired private lateinit var importer: OurAirportsImportService
    @Autowired private lateinit var facets: io.tripventory.geography.infrastructure.jdbc.AirportFacetReconciler
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var passengerReconciler: io.tripventory.geography.infrastructure.jdbc.AirportPassengerReconciler

    private fun facet(ident: String, column: String): Any? =
        jdbc.queryForList("SELECT $column AS v FROM airport_detail WHERE source_ident = ?", ident).single()["v"]

    @Test
    fun `import stores scheduled service and elevation, runways add length and unusual surface`() {
        importer.import(
            """
            ident,type,name,latitude_deg,longitude_deg,elevation_ft,iso_country,municipality,scheduled_service,iata_code,gps_code
            TVF-SABA,small_airport,Facet Saba,17.645,-63.220,60,BQ,The Bottom,yes,,TVFS
            TVF-GRASS,small_airport,Facet Grass Strip,50.5,20.5,1000,PL,Wieliczka,no,,TVFG
            """.trimIndent()
        )
        assertEquals(true, facet("TVF-SABA", "scheduled_service"))
        assertEquals(18, facet("TVF-SABA", "elevation_meters"))
        assertEquals(false, facet("TVF-GRASS", "scheduled_service"))
        assertEquals(
            2,
            importer.importRunways(
                """
                airport_ident,length_ft,surface,closed
                TVF-SABA,1312,ASP,0
                TVF-SABA,9000,ASP,1
                TVF-GRASS,2000,GRASS,0
                TVF-GRASS,3000,TURF,0
                TVF-GRASS,4000,ASP-GRS,0
                """.trimIndent()
            )
        )
        assertEquals(400, facet("TVF-SABA", "shortest_commercial_runway_meters")) // closed 9000 ft runway ignored
        assertNull(facet("TVF-SABA", "unusual_surface_code"))
        assertEquals(1219, facet("TVF-GRASS", "shortest_commercial_runway_meters")) // the mixed ASP-GRS runway is longest
        assertNull(facet("TVF-GRASS", "unusual_surface_code")) // mixed surface keeps a paved main surface
    }

    @Test
    fun `hub proximity uses 150 km great-circle distance to active airports with at least one million passengers`() {
        importer.import(
            """
            ident,type,name,latitude_deg,longitude_deg,iso_country,municipality,iata_code,gps_code
            TVH-HUB,large_airport,Facet Hub,10.0,10.0,NG,Hubtown,,TVHH
            TVH-NEAR,small_airport,Facet Near Strip,10.9,10.0,NG,Hubtown,,TVHN
            TVH-FAR,small_airport,Facet Far Strip,12.0,10.0,NG,Hubtown,,TVHF
            TVH-NOCOORD,closed,Facet Hub Closed,10.1,10.0,NG,Hubtown,,TVHC
            """.trimIndent()
        )
        jdbc.update("UPDATE airport_detail SET annual_passengers = 2000000, passengers_year = 2024, passengers_source = 'test' WHERE source_ident = 'TVH-HUB'")
        jdbc.update("UPDATE airport_detail SET annual_passengers = 5000000, passengers_year = 2024, passengers_source = 'test' WHERE source_ident = 'TVH-NOCOORD'") // CLOSED: never a hub
        facets.reconcileHubProximity()
        assertEquals(true, facet("TVH-NEAR", "within_150km_major_hub"))   // ~100 km
        assertEquals(false, facet("TVH-FAR", "within_150km_major_hub"))   // ~222 km
        assertEquals(false, facet("TVH-HUB", "within_150km_major_hub"))   // an airport is not its own hub
    }

    @Test
    fun `vault applies only to CLOSED airports and records the closure date`() {
        importer.import(
            """
            ident,type,name,latitude_deg,longitude_deg,iso_country,municipality,iata_code,gps_code
            VHHX,closed,Kai Tak Airport,22.3292,114.1989,HK,Hong Kong,,VHHX
            EDDT,medium_airport,Berlin Tegel Reopened,52.5597,13.2877,DE,Berlin,,EDDT
            """.trimIndent()
        )
        assertEquals("MYTHIC", facet("VHHX", "vaulted_historic_tier"))
        assertEquals("1998-07-06", facet("VHHX", "operational_to").toString())
        assertNull(facet("EDDT", "vaulted_historic_tier")) // ACTIVE airport re-using a vaulted code is never vaulted
    }

    @Test
    fun `Eurostat passenger figure requires matching IATA and physical ICAO identity`() {
        importer.import(
            """
            ident,type,name,latitude_deg,longitude_deg,iso_country,municipality,iata_code,gps_code
            TVE-PRM,small_airport,Wrong Portimao Identity,37.1,-8.6,PT,Portimao,PRM,TVEX
            """.trimIndent()
        )
        assertEquals("PRM", facet("TVE-PRM", "current_iata_code"))
        assertNull(facet("TVE-PRM", "annual_passengers"))
        jdbc.update("UPDATE airport_detail SET current_iata_code = NULL WHERE source_ident = 'TVE-PRM'")
        importer.import(
            """
            ident,type,name,latitude_deg,longitude_deg,iso_country,municipality,iata_code,gps_code
            LPPM,small_airport,Portimao Airport,37.15,-8.58,PT,Portimao,PRM,LPPM
            """.trimIndent()
        )
        assertEquals(6_110L, facet("LPPM", "annual_passengers"))
        jdbc.update("UPDATE airport_detail SET current_icao_code = 'TVEX' WHERE source_ident = 'LPPM'")
        passengerReconciler.reconcile()
        assertNull(facet("LPPM", "annual_passengers"))
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    fun `explicit Wrapped browser fixture resolves canonical airport country names without replacing existing rows`() {
        val expected = mapOf("WAW" to "Poland", "AMS" to "Netherlands", "AUA" to "Aruba", "BON" to "Caribbean Netherlands")
        val args = org.springframework.boot.DefaultApplicationArguments()
        val snapshots = io.tripventory.geography.application.AirportSnapshotService(
            io.tripventory.geography.infrastructure.jdbc.JdbcAirportCatalog(jdbc)
        )
        fun rankingAirports() = snapshots.snapshot().airports.filter { it.iataCode in expected.keys }
        // Ordinary local startup is not changed by the explicit browser-only fixture.
        assertEquals(0, rankingAirports().size)
        io.tripventory.backend.LocalWrappedRankingAirportFixture(jdbc, false).run(args)
        assertEquals(0, rankingAirports().size)
        val fixture = io.tripventory.backend.LocalWrappedRankingAirportFixture(jdbc, true)
        fixture.run(args)
        val inserted = rankingAirports()
        assertEquals(expected, inserted.associate { requireNotNull(it.iataCode) to it.countryName })
        for (airport in inserted) {
            assertEquals(java.util.UUID.nameUUIDFromBytes("OURAIRPORTS:${airport.icaoCode}".toByteArray(Charsets.UTF_8)), airport.geoEntityId)
            org.junit.jupiter.api.Assertions.assertNotNull(airport.latitude)
            org.junit.jupiter.api.Assertions.assertNotNull(airport.longitude)
            org.junit.jupiter.api.Assertions.assertNotNull(airport.timeZoneId)
        }
        val existing = inserted.single { it.iataCode == "WAW" }
        jdbc.update("UPDATE geo_entity SET canonical_name = 'Existing catalogue airport' WHERE id = ?", existing.geoEntityId)
        fixture.run(args)
        assertEquals(expected.keys, rankingAirports().mapNotNull { it.iataCode }.toSet())
        assertEquals("Existing catalogue airport", rankingAirports().single { it.iataCode == "WAW" }.name)
    }

    companion object {
        @JvmStatic @DynamicPropertySource
        fun props(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_airport_facets_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
