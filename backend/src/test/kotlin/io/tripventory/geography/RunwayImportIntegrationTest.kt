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
class RunwayImportIntegrationTest {
    @Autowired private lateinit var importer: OurAirportsImportService
    @Autowired private lateinit var jdbc: JdbcTemplate

    private fun digest(csv: String) = java.util.HexFormat.of().formatHex(
        java.security.MessageDigest.getInstance("SHA-256").digest(csv.toByteArray())
    )

    private fun ranking() = jdbc.queryForMap(
        """SELECT shortest_commercial_runway_meters, unusual_surface_code
           FROM airport_detail WHERE source_ident = 'TV-RWY'"""
    )

    private fun strips() = jdbc.queryForList("SELECT * FROM airport_runway ORDER BY runway_id")

    @Test
    fun `complete editions reconcile both ends atomically and retain ranking semantics`() {
        importer.import(
            """
            ident,type,name,latitude_deg,longitude_deg,elevation_ft,iso_country,municipality,scheduled_service,iata_code,gps_code
            TV-RWY,small_airport,Test Strip,50.5,20.5,1000,PL,Wieliczka,yes,,TVRW
            """.trimIndent()
        )
        val csv = """
            id,airport_ident,length_ft,width_ft,surface,lighted,closed,le_ident,le_latitude_deg,le_longitude_deg,le_elevation_ft,le_heading_degT,le_displaced_threshold_ft,he_ident,he_latitude_deg,he_longitude_deg,he_elevation_ft,he_heading_degT,he_displaced_threshold_ft
            1,TV-RWY,3000,100,GRASS,1,0,07L,50,20,900,72,100,25R,50.01,20.01,910,252,0
            2,TV-RWY,9000,120,ASP,0,1,07R,,,,,,25L,,,,,
            3,TV-UNKNOWN,2000,90,ASP,0,0,09,,,,,,27,,,,,
        """.trimIndent()
        importer.importRunways(csv)
        val legacy = ranking()
        jdbc.update("UPDATE airport_detail SET shortest_commercial_runway_meters = NULL, unusual_surface_code = NULL WHERE source_ident = 'TV-RWY'")
        assertEquals(914, legacy["shortest_commercial_runway_meters"])
        assertEquals("GRASS", legacy["unusual_surface_code"])
        importer.importRunwayEdition(csv, digest(csv))
        val first = strips()
        assertEquals(2, first.size)
        assertEquals(true, first.last()["closed"])
        assertNull(first.last()["he_latitude"])
        assertEquals(30.48, first.first()["le_displaced_threshold_meters"])
        assertEquals("25R", first.first()["he_designator"])
        assertEquals(0, importer.importRunwayEdition(csv, digest(csv)))
        assertEquals(first, strips())
        assertEquals(legacy, ranking())

        val partial = csv.lineSequence().take(2).joinToString("\n")
        for (invalid in listOf(partial to digest(csv), csv to digest(csv.replace("72,", "73,")),
            (csv + "\n" + csv.lines()[1]).let { it to digest(it) })) {
            org.junit.jupiter.api.assertThrows<IllegalArgumentException> {
                importer.importRunwayEdition(invalid.first, invalid.second)
            }
        }
        assertEquals(first, strips())
        val next = partial.replace(",72,", ",73,")
        jdbc.execute("ALTER TABLE airport_detail ADD CONSTRAINT test_reject_length CHECK (shortest_commercial_runway_meters <> 610) NOT VALID")
        try {
            val failing = next.replace("3000", "2000")
            org.junit.jupiter.api.assertThrows<org.springframework.dao.DataIntegrityViolationException> {
                importer.importRunwayEdition(failing, digest(failing))
            }
            assertEquals(first, strips())
            assertEquals(legacy, ranking())
        } finally {
            jdbc.execute("ALTER TABLE airport_detail DROP CONSTRAINT test_reject_length")
        }
        importer.importRunwayEdition(next, digest(next))
        val updated = strips().single()
        assertEquals(first.first() + mapOf("le_true_heading_degrees" to 73.0, "source_edition" to digest(next)), updated)
        assertEquals(legacy, ranking())
    }

    companion object {
        @JvmStatic @DynamicPropertySource
        fun props(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_runway_import_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
