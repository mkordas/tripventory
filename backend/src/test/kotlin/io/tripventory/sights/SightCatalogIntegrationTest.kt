package io.tripventory.sights

import io.tripventory.backend.TripventoryApplication
import io.tripventory.geography.application.CatalanQuartet
import io.tripventory.geography.imports.GeoNamesImportService
import io.tripventory.geography.imports.OurAirportsImportService
import io.tripventory.sights.application.CuratedSightCatalogLoader
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Testcontainers
import tools.jackson.databind.ObjectMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.time.Duration
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("local")
class SightCatalogIntegrationTest {
    @LocalServerPort
    private var port: Int = 0

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Autowired
    private lateinit var objectMapper: ObjectMapper

    @Autowired
    private lateinit var geoNamesImportService: GeoNamesImportService

    @Autowired
    private lateinit var sightCatalogLoader: CuratedSightCatalogLoader

    @Autowired
    private lateinit var sightCatalogRepository: io.tripventory.sights.application.SightCatalogRepository

    @Value("\${tripventory.local.user-id}")
    private lateinit var localUserId: UUID

    private val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()

    @BeforeEach
    fun clearUserVisits() {
        jdbc.update("DELETE FROM visit_episode WHERE user_id = ?", localUserId)
        jdbc.update("DELETE FROM activity WHERE user_id = ?", localUserId)
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    fun `catalogue country and description use the same exact base or English locale row`() {
        val catalog = sightCatalogLoader.catalog("WORLD_ICONS_250")
        val id = catalog.entries.single { it.slug == "colosseum" }.catalogEntryId
        jdbc.update("DELETE FROM sight_catalog_entry_text WHERE catalog_entry_id = ?", id)
        for (locale in listOf("pl-pl", "pl", "en")) {
            jdbc.update(
                "INSERT INTO sight_catalog_entry_text VALUES (?, ?, ?, ?)",
                id, locale, "country-$locale", "description-$locale"
            )
        }
        fun assertLocale(header: String, expected: String?) {
            val item = sightCatalogRepository.findCatalogItems(
                localUserId, catalog.collectionCode,
                io.tripventory.geography.api.LanguagePreferences.fromAcceptLanguage(header)
            ).single { it.catalogEntryId == id.toString() }
            assertEquals(expected?.let { "country-$it" }, item.countryName)
            assertEquals(expected?.let { "description-$it" }, item.shortDescription)
        }
        assertLocale("pl-PL", "pl-pl")
        assertLocale("pl-CA", "pl")
        assertLocale("ja", "en")
        jdbc.update("DELETE FROM sight_catalog_entry_text WHERE catalog_entry_id = ?", id)
        assertLocale("ja", null)
    }

    @Test
    fun `curated sights catalog syncs canonical geometry, multilingual search aliases, soft-delete safe progress and multi-country edges`() {
        val bySlug = sightCatalogLoader.catalog("WORLD_ICONS_250").entries.associateBy { it.slug }
        val colosseum = bySlug.getValue("colosseum")
        val iguazu = bySlug.getValue("iguazu-falls")
        val victoria = bySlug.getValue("victoria-falls")

        val activeEntries = jdbc.queryForObject(
            """SELECT COUNT(*)::int
                 FROM sight_catalog_entry e
                 JOIN sight_collection c ON c.id = e.collection_id
                WHERE c.collection_code = 'WORLD_ICONS_250' AND e.active = TRUE""",
            Int::class.java
        )
        assertEquals(sightCatalogLoader.catalog("WORLD_ICONS_250").entries.size, activeEntries)

        assertEquals(
            "LANDMARK",
            jdbc.queryForObject("SELECT category_code FROM place_detail WHERE geo_entity_id = ?", String::class.java, colosseum.geoEntityId)
        )
        assertEquals(
            4478,
            jdbc.queryForObject("SELECT elevation_meters FROM place_detail WHERE geo_entity_id = ?", Int::class.java, bySlug.getValue("matterhorn").geoEntityId)
        )

        val storedColosseumId = jdbc.queryForObject(
            "SELECT geo_entity_id FROM sight_catalog_entry WHERE slug = 'colosseum'",
            UUID::class.java
        )
        assertEquals(colosseum.geoEntityId, storedColosseumId)

        val colosseumLon = jdbc.queryForObject(
            """SELECT ST_X(geom)::double precision
                 FROM geo_entity_geometry
                WHERE geo_entity_id = ? AND geometry_role = 'PRIMARY'""",
            Double::class.java,
            storedColosseumId
        ) ?: error("Missing primary geometry for Colosseum")
        assertEquals(colosseum.longitude, colosseumLon, 0.0001)

        // Localized alias stored in geo_entity_name powers multilingual /api/v1/places lookup.
        val polishPlaceLookup = get("/api/v1/places?query=Koloseum", acceptLanguage = "pl-PL")
        assertEquals(200, polishPlaceLookup.statusCode())
        val polishPlaces = objectMapper.readTree(polishPlaceLookup.body())
        assertTrue(
            (0 until polishPlaces.size()).any { polishPlaces.get(it).path("geoEntityId").asString() == colosseum.geoEntityId.toString() },
            "Expected Polish place lookup to resolve Colosseum via geo_entity_name alias"
        )

        // TV-206: prefix stage (Kolo...) and trigram fallback stage (...oseum) both resolve; LIKE wildcards are literal.
        for (query in listOf("Kolo", "oseum")) {
            val found = objectMapper.readTree(get("/api/v1/places?query=$query", acceptLanguage = "pl-PL").body())
            assertTrue(
                (0 until found.size()).any { found.get(it).path("geoEntityId").asString() == colosseum.geoEntityId.toString() },
                "Expected '$query' to resolve Colosseum"
            )
        }
        assertEquals(0, objectMapper.readTree(get("/api/v1/places?query=%25", acceptLanguage = "pl-PL").body()).size())

        val initialProgress = get("/api/v1/sights/top-1000/progress")
        assertEquals(200, initialProgress.statusCode())
        val initialJson = objectMapper.readTree(initialProgress.body())
        assertEquals("WORLD_ICONS_250", initialJson.path("collectionCode").asString())
        assertEquals(sightCatalogLoader.catalog("WORLD_ICONS_250").entries.size, initialJson.path("totalCount").asInt())
        assertEquals(0, initialJson.path("visitedGeoEntityIds").size())

        // Log a visit to Colosseum.
        val visitResponse = postJson(
            "/api/v1/visits",
            """{"geoEntityId":"${colosseum.geoEntityId}","precision":"EXACT_DAY","startsOn":"2026-07-12","endsOn":"2026-07-12"}"""
        )
        assertEquals(201, visitResponse.statusCode(), visitResponse.body())
        val createdVisit = objectMapper.readTree(visitResponse.body())
        val visitActivityId = UUID.fromString(createdVisit.path("activityId").asString())

        // Progress reflects Colosseum immediately.
        val updatedProgress = get("/api/v1/sights/top-1000/progress")
        assertEquals(200, updatedProgress.statusCode())
        val updatedJson = objectMapper.readTree(updatedProgress.body())
        val visitedArray = updatedJson.path("visitedGeoEntityIds")
        assertEquals(listOf(colosseum.geoEntityId.toString()), (0 until visitedArray.size()).map { visitedArray.get(it).asString() })

        // Full REST endpoint merges declarative JSON + UTF-8 .properties localizations cleanly.
        val fullPolish = get("/api/v1/sights/top-1000", acceptLanguage = "pl-PL")
        assertEquals(200, fullPolish.statusCode())
        val polishItems = objectMapper.readTree(fullPolish.body())
        val polishColosseum = (0 until polishItems.size())
            .map { polishItems.get(it) }
            .first { it.path("geoEntityId").asString() == colosseum.geoEntityId.toString() }
        assertEquals("Koloseum", polishColosseum.path("name").asString())
        assertEquals("Włochy", polishColosseum.path("countryName").asString())
        assertTrue(polishColosseum.path("visited").asBoolean())

        val polishIguazu = (0 until polishItems.size())
            .map { polishItems.get(it) }
            .first { it.path("geoEntityId").asString() == iguazu.geoEntityId.toString() }
        assertEquals("Wodospady Iguazú", polishIguazu.path("name").asString())
        assertEquals("Argentyna, Brazylia", polishIguazu.path("countryName").asString())

        // Soft-deleting the underlying activity must remove the sight from visited progress.
        jdbc.update(
            "UPDATE activity SET deleted_at = now(), status = 'SOFT_DELETED' WHERE id = ? AND user_id = ?",
            visitActivityId, localUserId
        )
        val afterSoftDelete = get("/api/v1/sights/top-1000/progress")
        assertEquals(200, afterSoftDelete.statusCode())
        assertEquals(0, objectMapper.readTree(afterSoftDelete.body()).path("visitedGeoEntityIds").size())

        // Re-enable the activity and verify GeoNames country import reconciles multi-country edges & country attribution.
        jdbc.update(
            "UPDATE activity SET deleted_at = NULL, status = 'COMPLETED' WHERE id = ? AND user_id = ?",
            visitActivityId, localUserId
        )
        importSyntheticCountriesAndSightsHostCountries()

        val iguazuParents = jdbc.queryForList(
            """SELECT t.iso_3166_1_alpha3
                 FROM geo_entity_relationship r
                 JOIN territorial_unit_detail t ON t.geo_entity_id = r.parent_geo_entity_id
                WHERE r.child_geo_entity_id = ? AND r.relationship_type = 'LOCATED_IN'
                ORDER BY t.iso_3166_1_alpha3""",
            String::class.java,
            iguazu.geoEntityId
        )
        assertEquals(listOf("ARG", "BRA"), iguazuParents)

        val victoriaParents = jdbc.queryForList(
            """SELECT t.iso_3166_1_alpha3
                 FROM geo_entity_relationship r
                 JOIN territorial_unit_detail t ON t.geo_entity_id = r.parent_geo_entity_id
                WHERE r.child_geo_entity_id = ? AND r.relationship_type = 'LOCATED_IN'
                ORDER BY t.iso_3166_1_alpha3""",
            String::class.java,
            victoria.geoEntityId
        )
        assertEquals(listOf("ZMB", "ZWE"), victoriaParents)

        val countriesResponse = get("/api/v1/countries")
        assertEquals(200, countriesResponse.statusCode())
        val countriesJson = objectMapper.readTree(countriesResponse.body()).path("countries")
        val italy = (0 until countriesJson.size())
            .map { countriesJson.get(it) }
            .first { it.path("isoAlpha3").asString() == "ITA" }
        assertTrue(italy.path("visited").asBoolean(), "Visiting Colosseum should mark Italy visited via LOCATED_IN")

        // Catalogue-owned nullable facts must be able to clear a stale value.
        val iconCatalog = sightCatalogLoader.catalog("WORLD_ICONS_250")
        val matterhorn = iconCatalog.entries.single { it.slug == "matterhorn" }
        sightCatalogRepository.syncCatalog(
            iconCatalog.copy(entries = iconCatalog.entries.map {
                if (it.slug == "matterhorn") it.copy(elevationMeters = null) else it
            })
        )
        assertEquals(
            null,
            jdbc.queryForObject(
                "SELECT elevation_meters FROM place_detail WHERE geo_entity_id = ?",
                Int::class.javaObjectType,
                matterhorn.geoEntityId
            )
        )
        sightCatalogRepository.syncCatalog(iconCatalog)

        // Removing a locale from the curated definition removes its stale aliases and text rows.
        val withoutPolish = iconCatalog.copy(entries = iconCatalog.entries.map {
            if (it.slug == "colosseum") {
                it.copy(
                    localizedNames = it.localizedNames - "pl",
                    localizedDescriptions = it.localizedDescriptions - "pl"
                )
            } else it
        })
        sightCatalogRepository.syncCatalog(withoutPolish)
        assertEquals(
            0,
            jdbc.queryForObject(
                """SELECT COUNT(*)::int FROM geo_entity_name
                    WHERE geo_entity_id = ? AND source_code = 'TRIPVENTORY_CURATED_SIGHT' AND language_tag = 'pl'""",
                Int::class.java,
                colosseum.geoEntityId
            )
        )
        assertEquals(
            0,
            jdbc.queryForObject(
                """SELECT COUNT(*)::int FROM sight_catalog_entry_text
                    WHERE catalog_entry_id = ? AND language_tag = 'pl'""",
                Int::class.java,
                colosseum.catalogEntryId
            )
        )
        sightCatalogRepository.syncCatalog(iconCatalog)

        // Reordering occupied ranks must not violate the collection's unique (collection_id, rank) constraint.
        val reordered = iconCatalog.copy(entries = iconCatalog.entries.map {
            when (it.slug) {
                "machu-picchu" -> it.copy(rank = 2)
                "petra" -> it.copy(rank = 1)
                else -> it
            }
        })
        sightCatalogRepository.syncCatalog(reordered)
        assertEquals(
            1,
            jdbc.queryForObject(
                """SELECT rank FROM sight_catalog_entry e
                     JOIN sight_collection c ON c.id = e.collection_id
                    WHERE c.collection_code = 'WORLD_ICONS_250' AND e.slug = 'petra'""",
                Int::class.java,
            )
        )
        assertEquals(
            2,
            jdbc.queryForObject(
                """SELECT rank FROM sight_catalog_entry e
                     JOIN sight_collection c ON c.id = e.collection_id
                    WHERE c.collection_code = 'WORLD_ICONS_250' AND e.slug = 'machu-picchu'""",
                Int::class.java,
            )
        )
        sightCatalogRepository.syncCatalog(iconCatalog)

        // Empty sets must remove all catalogue rows and soft-remove their collection memberships.
        sightCatalogRepository.syncCatalog(iconCatalog.copy(entries = emptyList()))
        assertEquals(0, sightCatalogRepository.countActiveEntries("WORLD_ICONS_250"))
        sightCatalogRepository.syncCatalog(iconCatalog)

        // Reconciliation is a full-snapshot operation. Always restore the complete catalogue after
        // this focused correction test, including when an assertion fails.
        val completeCatalogue = sightCatalogLoader.allEntries
        try {
            sightCatalogRepository.reconcileCountryRelationships(listOf(iguazu.copy(countryCodes = listOf("ARG"))))
            val correctedParents = jdbc.queryForList(
                """SELECT t.iso_3166_1_alpha3
                     FROM geo_entity_relationship r
                     JOIN territorial_unit_detail t ON t.geo_entity_id = r.parent_geo_entity_id
                    WHERE r.child_geo_entity_id = ? AND r.relationship_type = 'LOCATED_IN'
                      AND r.source_code = 'TRIPVENTORY_CURATED_SIGHT'
                    ORDER BY t.iso_3166_1_alpha3""",
                String::class.java,
                iguazu.geoEntityId
            )
            assertEquals(listOf("ARG"), correctedParents)

            sightCatalogRepository.reconcileCountryRelationships(listOf(iguazu.copy(countryCodes = listOf("BRA"))))
            val reassignedParents = jdbc.queryForList(
                """SELECT t.iso_3166_1_alpha3
                     FROM geo_entity_relationship r
                     JOIN territorial_unit_detail t ON t.geo_entity_id = r.parent_geo_entity_id
                    WHERE r.child_geo_entity_id = ? AND r.relationship_type = 'LOCATED_IN'
                      AND r.source_code = 'TRIPVENTORY_CURATED_SIGHT'
                    ORDER BY t.iso_3166_1_alpha3""",
                String::class.java,
                iguazu.geoEntityId
            )
            assertEquals(listOf("BRA"), reassignedParents)
        } finally {
            sightCatalogRepository.reconcileCountryRelationships(completeCatalogue)
        }

        val restoredVictoriaParents = jdbc.queryForList(
            """SELECT t.iso_3166_1_alpha3
                 FROM geo_entity_relationship r
                 JOIN territorial_unit_detail t ON t.geo_entity_id = r.parent_geo_entity_id
                WHERE r.child_geo_entity_id = ? AND r.relationship_type = 'LOCATED_IN'
                  AND r.source_code = 'TRIPVENTORY_CURATED_SIGHT'
                ORDER BY t.iso_3166_1_alpha3""",
            String::class.java,
            victoria.geoEntityId
        )
        assertEquals(listOf("ZMB", "ZWE"), restoredVictoriaParents)
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    fun regionalCatalogueResolvesOnlySyncedCanonicalSites(@Autowired airports: OurAirportsImportService) {
        importSyntheticCountriesAndSightsHostCountries(includeQuartet = true)
        sightCatalogRepository.syncCatalog(sightCatalogLoader.catalog("WORLD_ICONS_250"))
        val csv = requireNotNull(javaClass.getResourceAsStream("/regional/airports.csv"))
            .bufferedReader().use { it.readText() }
        assertEquals(11, airports.import(csv).importedAirports)
        val snapshot = CatalanQuartet.resolve(jdbc)
        assertEquals(listOf(6, 2, 4, 3), snapshot.criteria.map { it.alternatives.size })
        val country = jdbc.queryForObject(
            "SELECT geo_entity_id FROM territorial_unit_detail WHERE iso_3166_1_alpha2 = 'AD'", UUID::class.java
        )
        assertTrue(snapshot.criteria.single { it.id == "andorra" }.alternatives.any { it.entityId == country.toString() })
        val leu = jdbc.queryForObject(
            """SELECT a.geo_entity_id FROM airport_detail a JOIN territorial_unit_detail t
               ON t.geo_entity_id = a.country_geo_entity_id WHERE a.source_ident = 'LESU' AND t.iso_3166_1_alpha2 = 'ES'""",
            UUID::class.java
        )
        assertTrue(snapshot.criteria.flatMap { it.alternatives }.none { it.entityId == leu.toString() })
        val city = UUID.fromString("4bc83f32-88af-3863-a2ce-492699703ce1")
        val attraction = UUID.fromString("a494e8bb-5f78-b203-ff89-cfa334def8c9")
        val andorra = requireNotNull(country)
        for ((target, source, relationship) in listOf(
            Triple(city, "GEONAMES", "CONTAINS"),
            Triple(attraction, "TRIPVENTORY_CURATED_SIGHT", "LOCATED_IN"),
        )) {
            val extra = UUID.randomUUID()
            jdbc.update(
                """INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code)
                   VALUES (?, ?, ?, ?, ?)""", extra, andorra, target, relationship, source,
            )
            try {
                org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException::class.java) {
                    CatalanQuartet.resolve(jdbc)
                }
            } finally {
                jdbc.update("DELETE FROM geo_entity_relationship WHERE id = ?", extra)
            }
        }
        // Country relation alone cannot establish regional membership.
        for ((target, source, coordinates) in listOf(
            Triple(city, "GEONAMES", 2.15899 to 41.38879),
            Triple(attraction, "TRIPVENTORY_CURATED_SIGHT", 2.1744 to 41.4036),
        )) {
            assertEquals(1, jdbc.update(
                """UPDATE geo_entity_geometry SET geom = ST_SetSRID(ST_Point(-3.7038, 40.4168),4326)
                    WHERE geo_entity_id = ? AND geometry_role = 'PRIMARY' AND source_code = ?""", target, source,
            ))
            try {
                org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException::class.java) {
                    CatalanQuartet.resolve(jdbc)
                }
            } finally {
                jdbc.update(
                    """UPDATE geo_entity_geometry SET geom = ST_SetSRID(ST_Point(?, ?),4326)
                        WHERE geo_entity_id = ? AND geometry_role = 'PRIMARY' AND source_code = ?""",
                    coordinates.first, coordinates.second, target, source,
                )
            }
        }
        assertEquals(snapshot, CatalanQuartet.resolve(jdbc))
        // A dated code on the edition day takes precedence over the current IATA field.
        val syntheticLineage = UUID.randomUUID()
        jdbc.update(
            """INSERT INTO geo_entity_identifier
               (id, geo_entity_id, identifier_type, identifier_value, valid_from, valid_to, source_code)
               SELECT ?, geo_entity_id, 'IATA_LINEAGE', 'ZZZ', DATE '2026-12-26', DATE '2026-12-26', 'TEST'
               FROM airport_detail WHERE source_ident = 'LEGE'""",
            syntheticLineage
        )
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException::class.java) {
            CatalanQuartet.resolve(jdbc)
        }
        jdbc.update("UPDATE geo_entity_identifier SET valid_from = NULL, valid_to = DATE '2026-12-25' WHERE id = ?", syntheticLineage)
        assertEquals(snapshot, CatalanQuartet.resolve(jdbc))

        // The edition day is included at both ends of a known operating period.
        fun setPeriod(start: String?, end: String?) {
            assertEquals(1, jdbc.update(
                "UPDATE airport_detail SET operational_from = ?::date, operational_to = ?::date WHERE source_ident = 'LEGE'",
                start, end
            ))
        }
        setPeriod("2026-12-26", "2026-12-26")
        assertEquals(snapshot, CatalanQuartet.resolve(jdbc))
        setPeriod(null, "2026-12-25")
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException::class.java) {
            CatalanQuartet.resolve(jdbc)
        }
        setPeriod("2026-12-27", null)
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException::class.java) {
            CatalanQuartet.resolve(jdbc)
        }
        setPeriod(null, null)
        assertEquals(snapshot, CatalanQuartet.resolve(jdbc))

        jdbc.update("UPDATE airport_detail SET latitude = 40 WHERE source_ident = 'LEGE'")
        try {
            org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException::class.java) {
                CatalanQuartet.resolve(jdbc)
            }
        } finally {
            jdbc.update("UPDATE airport_detail SET latitude = 41.904639 WHERE source_ident = 'LEGE'")
        }
    }

    private fun importSyntheticCountriesAndSightsHostCountries(includeQuartet: Boolean = false) {
        val dir = Files.createTempDirectory("sights-geonames-test")
        try {
            val countryInfo = dir.resolve("countryInfo.txt")
            Files.writeString(
                countryInfo,
                """
                #ISO	ISO3	ISO-Numeric	fips	Country	Capital	Area	Population	Continent	tld	CurrencyCode	CurrencyName	Phone	Postal Code Format	Postal Code Regex	Languages	geonameid	neighbours	EquivalentFipsCode
                IT	ITA	380	IT	Italy	Rome	301230	60000000	EU	.it	EUR	Euro	39	#####		it-IT	3175395		
                AR	ARG	032	AR	Argentina	Buenos Aires	2780400	45000000	SA	.ar	ARS	Peso	54	@####@@@		es-AR	3865483		
                BR	BRA	076	BR	Brazil	Brasília	8515767	210000000	SA	.br	BRL	Real	55	#####-###		pt-BR	3469034		
                ZM	ZMB	894	ZA	Zambia	Lusaka	752612	18000000	AF	.zm	ZMW	Kwacha	260	#####		en-ZM	895949		
                ZW	ZWE	716	ZI	Zimbabwe	Harare	390757	15000000	AF	.zw	ZWL	Dollar	263			en-ZW	878675		
                """.trimIndent()
            )
            if (includeQuartet) {
                Files.writeString(
                    countryInfo,
                    "\nES\tESP\t724\t\tSpain" + "\t".repeat(12) + "2510769\n" +
                        "AD\tAND\t020\t\tAndorra" + "\t".repeat(12) + "3041565\n",
                    java.nio.file.StandardOpenOption.APPEND
                )
            }
            val allCountriesZip = dir.resolve("allCountries.zip")
            ZipOutputStream(Files.newOutputStream(allCountriesZip)).use { zip ->
                zip.putNextEntry(ZipEntry("allCountries.txt"))
                if (includeQuartet) {
                    zip.write("3128760\tBarcelona\t\t\t41.38879\t2.15899\tP\tPPLA\tES\n".toByteArray())
                    zip.write("2509954\tValencia\t\t\t39.47391\t-0.37966\tP\tPPLA\tES\n".toByteArray())
                    zip.write("3041563\tAndorra la Vella\t\t\t42.50779\t1.52109\tP\tPPLC\tAD\n".toByteArray())
                }
                zip.write("3175395\tItaly\tItaly\t\t42.8333\t12.8333\tA\tPCLI\tIT\t\t00\t\t\t\t60000000\t\t\tEurope/Rome\t2026-01-01\n".toByteArray())
                zip.write("3865483\tArgentina\tArgentina\t\t-34.0\t-64.0\tA\tPCLI\tAR\t\t00\t\t\t\t45000000\t\t\tAmerica/Argentina/Buenos_Aires\t2026-01-01\n".toByteArray())
                zip.write("3469034\tBrazil\tBrazil\t\t-10.0\t-55.0\tA\tPCLI\tBR\t\t00\t\t\t\t210000000\t\t\tAmerica/Sao_Paulo\t2026-01-01\n".toByteArray())
                zip.write("895949\tZambia\tZambia\t\t-15.0\t30.0\tA\tPCLI\tZM\t\t00\t\t\t\t18000000\t\t\tAfrica/Lusaka\t2026-01-01\n".toByteArray())
                zip.write("878675\tZimbabwe\tZimbabwe\t\t-20.0\t30.0\tA\tPCLI\tZW\t\t00\t\t\t\t15000000\t\t\tAfrica/Harare\t2026-01-01\n".toByteArray())
                zip.closeEntry()
            }
            val alternateNamesZip = dir.resolve("alternateNamesV2.zip")
            ZipOutputStream(Files.newOutputStream(alternateNamesZip)).use { zip ->
                zip.putNextEntry(ZipEntry("alternateNamesV2.txt"))
                zip.closeEntry()
            }
            geoNamesImportService.importFiles(allCountriesZip, alternateNamesZip, countryInfo)
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    private fun get(path: String, acceptLanguage: String = "en"): HttpResponse<String> = client.send(
        HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port$path"))
            .timeout(Duration.ofSeconds(10))
            .header("Accept-Language", acceptLanguage)
            .GET()
            .build(),
        HttpResponse.BodyHandlers.ofString()
    )

    private fun postJson(path: String, body: String): HttpResponse<String> = client.send(
        HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port$path"))
            .timeout(Duration.ofSeconds(10))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build(),
        HttpResponse.BodyHandlers.ofString()
    )

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun databaseProperties(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_sights_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
