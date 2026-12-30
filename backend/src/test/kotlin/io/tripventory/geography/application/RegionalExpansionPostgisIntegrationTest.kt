package io.tripventory.geography.application

import io.tripventory.backend.TripventoryApplication
import io.tripventory.geography.imports.GeoNamesImportService
import io.tripventory.geography.imports.OurAirportsImportService
import io.tripventory.shared.domain.footprint.GeoType
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.transaction.annotation.Transactional
import org.testcontainers.junit.jupiter.Testcontainers
import java.nio.file.Files
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Real importer and PostGIS resolution, using synthetic fixture copies of the staged coordinates.
 * This proves database identity/geometry gates, not independent linguistic source accuracy. */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("local")
class RegionalExpansionPostgisIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var geoNames: GeoNamesImportService
    @Autowired private lateinit var airports: OurAirportsImportService

    @Test
    @Transactional
    fun `all staged targets resolve through canonical imports and reject changed identity geometry and lineage`() {
        val manifest = RegionalExpansionCatalogue.load()
        importFixture(manifest)
        val snapshots = manifest.reviews.map { it.code }.distinct().associateWith { code ->
            RegionalExpansionCatalogue.resolveStagedCriteria(code, jdbc).also { catalogue ->
                val expected = manifest.targets.filter { it.code == code }.groupBy { it.criterion }
                assertEquals(expected.keys.toList(), catalogue.criteria.map { it.id })
                for (criterion in catalogue.criteria) {
                    val targets = expected.getValue(criterion.id)
                    val canonical = targets.map { target ->
                        target.expectedId ?: requireNotNull(jdbc.queryForObject(
                            "SELECT geo_entity_id FROM territorial_unit_detail WHERE iso_3166_1_alpha2 = ? AND iso_3166_1_alpha3 = ?",
                            UUID::class.java, target.countryAlpha2, target.countryAlpha3
                        ))
                    }.map(UUID::toString).toSet()
                    assertEquals(canonical, criterion.alternatives.map { it.entityId }.toSet(), "$code/${criterion.id}")
                }
            }
        }
        // Historical Anglesey identity survives without current scheduled service.
        for (ident in listOf("EGOV", "LIMW")) {
            assertEquals(false, jdbc.queryForObject("SELECT scheduled_service FROM airport_detail WHERE source_ident = ?", Boolean::class.java, ident))
        }
        // Only a fully reviewed edition may use the complete-edition entry point.
        for (row in manifest.allowlist.filter { it.code in snapshots }) {
            if (row.status == RegionalAllowlistStatus.REVIEWED_UNPUBLISHED) {
                assertEquals(snapshots.getValue(row.code), RegionalExpansionCatalogue.resolve(row.code, jdbc))
            } else {
                assertThrows(IllegalArgumentException::class.java) {
                    RegionalExpansionCatalogue.resolve(row.code, jdbc)
                }
            }
        }

        val airport = manifest.targets.single { it.code == "cantonese-arc" && it.key == "ZGGG" }
        val airportId = requireNotNull(airport.expectedId)
        fun assertDenied() = assertThrows(IllegalArgumentException::class.java) {
            RegionalExpansionCatalogue.resolveStagedCriteria("cantonese-arc", jdbc)
        }
        assertEquals(1, jdbc.update("UPDATE airport_detail SET latitude = latitude + 0.1 WHERE geo_entity_id = ?", airportId))
        assertDenied()
        jdbc.update("UPDATE airport_detail SET latitude = ? WHERE geo_entity_id = ?", airport.latitude.toDouble(), airportId)
        val lineage = UUID.randomUUID()
        jdbc.update(
            """INSERT INTO geo_entity_identifier
               (id, geo_entity_id, identifier_type, identifier_value, valid_from, valid_to, source_code)
               VALUES (?, ?, 'IATA_LINEAGE', 'ZZZ', DATE '2026-12-27', DATE '2026-12-27', 'TEST')""",
            lineage, airportId
        )
        assertDenied()
        jdbc.update("DELETE FROM geo_entity_identifier WHERE id = ?", lineage)
        val city = manifest.targets.single { it.code == "cantonese-arc" && it.key == "1819729" }
        val cityId = requireNotNull(city.expectedId)
        assertEquals(1, jdbc.update(
            """UPDATE geo_entity_geometry SET geom = ST_SetSRID(ST_Point(?, ?),4326)
               WHERE geo_entity_id = ? AND geometry_role = 'PRIMARY' AND source_code = 'GEONAMES'""",
            city.longitude.toDouble() + 0.1, city.latitude.toDouble(), cityId
        ))
        assertDenied()
        jdbc.update(
            """UPDATE geo_entity_geometry SET geom = ST_SetSRID(ST_Point(?, ?),4326)
               WHERE geo_entity_id = ? AND geometry_role = 'PRIMARY' AND source_code = 'GEONAMES'""",
            city.longitude.toDouble(), city.latitude.toDouble(), cityId
        )
        assertEquals(snapshots.getValue("cantonese-arc"), RegionalExpansionCatalogue.resolveStagedCriteria("cantonese-arc", jdbc))
    }

    private fun importFixture(manifest: RegionalExpansionCatalogue.LoadedManifest) {
        val dir = Files.createTempDirectory("regional-expansion-postgis")
        try {
            val countries = dir.resolve("countryInfo.txt")
            // Existing ISO identity is retained by the real importer. Synthetic high-numbered
            // country source IDs are test-only and the whole transaction is rolled back.
            Files.writeString(countries, manifest.targets.distinctBy { it.countryAlpha2 }
                .mapIndexed { index, target ->
                    val name = requireNotNull(jdbc.queryForObject(
                        """SELECT e.canonical_name FROM geo_entity e JOIN territorial_unit_detail t
                           ON t.geo_entity_id = e.id WHERE t.iso_3166_1_alpha2 = ? AND t.iso_3166_1_alpha3 = ?""",
                        String::class.java, target.countryAlpha2, target.countryAlpha3
                    ))
                    listOf(target.countryAlpha2, target.countryAlpha3, "", "", name).plus(
                        List(11) { "" }
                    ).plus((9_000_000_000L + index).toString()).joinToString("\t")
                }.joinToString("\n", postfix = "\n"))
            val cityZip = dir.resolve("allCountries.zip")
            ZipOutputStream(Files.newOutputStream(cityZip)).use { zip ->
                zip.putNextEntry(ZipEntry("allCountries.txt"))
                manifest.targets.filter { it.type == GeoType.CITY }.distinctBy { it.key }.forEach { city ->
                    val name = manifest.labels.getValue(city.key).getValue("en")
                    zip.write(listOf(city.key, name, "", "", city.latitude, city.longitude, "P", "PPLA",
                        city.countryAlpha2).joinToString("\t", postfix = "\n").toByteArray())
                }
                zip.closeEntry()
            }
            val alternateZip = dir.resolve("alternateNamesV2.zip")
            ZipOutputStream(Files.newOutputStream(alternateZip)).use { zip ->
                zip.putNextEntry(ZipEntry("alternateNamesV2.txt"))
                zip.closeEntry()
            }
            geoNames.importFiles(cityZip, alternateZip, countries)
            val airportRows = manifest.targets.filter { it.type == GeoType.AIRPORT }.distinctBy { it.key }
            val csv = buildString {
                appendLine("ident,type,name,latitude_deg,longitude_deg,iso_country,municipality,iata_code,gps_code,scheduled_service")
                airportRows.forEach { row ->
                    appendLine(listOf(row.key, "medium_airport", row.key, row.latitude, row.longitude,
                        row.countryAlpha2, "", row.iata, row.key, if (row.key in setOf("EGOV", "LIMW")) "no" else "yes").joinToString(","))
                }
            }
            val result = airports.import(csv)
            assertEquals(airportRows.size, result.importedAirports)
            assertEquals(0, result.skippedDuplicateIata)
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun databaseProperties(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_regional_expansion_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
