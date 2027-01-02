package io.tripventory.geography

import io.tripventory.backend.TripventoryApplication
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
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
import java.time.Duration
import java.util.UUID

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("local")
@org.springframework.context.annotation.Import(io.tripventory.experience.api.PlaceExperienceIntegrationTest.FixedClock::class)
class EntityDetailApiIntegrationTest {
    @LocalServerPort private var port: Int = 0
    @Autowired private lateinit var jdbc: JdbcTemplate
    private val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()
    private val mapper = ObjectMapper()
    private val demoUser = UUID.fromString("11111111-1111-4111-8111-111111111111")

    @BeforeEach
    fun clean() {
        jdbc.update("DELETE FROM activity_relation WHERE user_id = ?", demoUser)
        jdbc.update("DELETE FROM visit_episode WHERE user_id = ?", demoUser)
        jdbc.update("DELETE FROM activity WHERE user_id = ?", demoUser)
    }

    private fun entity(type: String, name: String): UUID = UUID.randomUUID().also {
        jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name) VALUES (?, ?, ?)", it, type, name)
    }

    private fun relate(parent: UUID, child: UUID, type: String) = jdbc.update(
        "INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code) VALUES (?, ?, ?, ?, 'TEST')",
        UUID.randomUUID(), parent, child, type
    )

    private fun call(method: String, path: String, body: String? = null, language: String = "en"): HttpResponse<String> = client.send(
        HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port$path")).timeout(Duration.ofSeconds(10))
            .header("Content-Type", "application/json").header("Accept-Language", language)
            .method(method, body?.let { HttpRequest.BodyPublishers.ofString(it) } ?: HttpRequest.BodyPublishers.noBody()).build(),
        HttpResponse.BodyHandlers.ofString()
    )

    @Test
    fun `card shows read-time parents with cascade preview and the caller's own visits`() {
        val country = entity("TERRITORIAL_UNIT", "Testland")
        jdbc.update("INSERT INTO territorial_unit_detail(geo_entity_id, unit_kind) VALUES (?, 'SOVEREIGN_STATE')", country)
        val city = entity("CITY", "Testville")
        val sight = entity("ATTRACTION", "Test Tower")
        jdbc.update("INSERT INTO place_detail(geo_entity_id, category_code, annual_visitors, visitors_source) VALUES (?, 'LANDMARK', 3000, 'Test authority 2024')", sight)
        relate(country, city, "CONTAINS")
        relate(city, sight, "WITHIN_CITY_BOUNDARY")

        val before = mapper.readTree(call("GET", "/api/v1/entities/$sight").also { assertEquals(200, it.statusCode(), it.body()) }.body())
        assertEquals("Test Tower", before["name"].asString())
        assertEquals("ATTRACTION", before["entityType"].asString())
        assertEquals("MYTHIC", before.path("rarityTier").asString())
        assertTrue(before.path("rarityBecause").asString().contains("Test authority 2024"))
        val polish = mapper.readTree(call("GET", "/api/v1/entities/$sight", language = "pl").body())
        assertEquals("MYTHIC", polish.path("rarityTier").asString())
        assertTrue(polish.path("rarityBecause").asString().contains("odwiedzający rocznie"))
        assertTrue(polish.path("rarityBecause").asString().contains("Test authority 2024"))
        assertFalse(before.path("visited").asBoolean())
        assertEquals(listOf("Testville", "Testland"), before.path("ancestors").values().map { it.path("name").asString() })
        assertTrue(before.path("cascade").values().all { !it.path("alreadyCollected").asBoolean() })
        assertEquals(0, before.path("countrySides").size())

        val created = call("POST", "/api/v1/visits", """{"geoEntityId":"$sight","precision":"UNKNOWN"}""")
        assertEquals(201, created.statusCode(), created.body())

        val after = mapper.readTree(call("GET", "/api/v1/entities/$sight").body())
        assertTrue(after.path("visited").asBoolean())
        assertEquals(1, after.path("visits").size())
        // The city is now collected through the attraction at read time; no synthetic visit row was written (RV-01).
        assertEquals(2, after.path("cascade").size())
        assertTrue(after.path("cascade").values().all { it.path("alreadyCollected").asBoolean() }, after.path("cascade").toString())
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*)::int FROM visit_episode WHERE user_id = ?", Int::class.java, demoUser))

        val cityCard = mapper.readTree(call("GET", "/api/v1/entities/$city").body())
        assertEquals(listOf("Test Tower"), cityCard.path("children").values().map { it.path("name").asString() })
        assertTrue(cityCard.path("rarityTier").isMissingNode || cityCard.path("rarityTier").isNull)
    }

    @Test
    fun `card draws geometry and rates countries and airports`() {
        val france = entity("TERRITORIAL_UNIT", "Testfrance")
        jdbc.update("INSERT INTO territorial_unit_detail(geo_entity_id, unit_kind, map_key) VALUES (?, 'SOVEREIGN_STATE', 'FR')", france)
        jdbc.update(
            "INSERT INTO geo_entity_geometry(id, geo_entity_id, geometry_role, geom, source_code) VALUES (?, ?, 'PRIMARY', ST_GeomFromText('POLYGON((0 0,4 0,4 4,0 4,0 0))', 4326), 'TEST')",
            UUID.randomUUID(), france
        )
        val country = mapper.readTree(call("GET", "/api/v1/entities/$france").body())
        assertEquals("COMMON", country.path("rarityTier").asString())
        assertTrue(country.path("rarityBecause").asString().contains("leisure visitors"))
        val polishCountry = mapper.readTree(call("GET", "/api/v1/entities/$france", language = "pl-PL").body())
        assertEquals(country.path("rarityTier").asString(), polishCountry.path("rarityTier").asString())
        assertTrue(polishCountry.path("rarityBecause").asString().contains("szacunek katalogowy"))
        assertFalse(polishCountry.path("rarityBecause").asString().contains("leisure visitors"))
        assertTrue(country.path("geometry").path("outlines").size() >= 1)

        val serial = entity("ATTRACTION", "Serial Site")
        jdbc.update("INSERT INTO place_detail(geo_entity_id, category_code) VALUES (?, 'LANDMARK')", serial)
        listOf(10, 11, 12).forEach {
            jdbc.update(
                "INSERT INTO geo_entity_geometry(id, geo_entity_id, geometry_role, geom, source_code) VALUES (?, ?, 'COMPONENT_POINT', ST_SetSRID(ST_Point(?, 10), 4326), 'TEST')",
                UUID.randomUUID(), serial, it
            )
        }
        assertEquals(3, mapper.readTree(call("GET", "/api/v1/entities/$serial").body()).path("geometry").path("components").size())

        val airport = entity("AIRPORT", "Test Airfield")
        jdbc.update(
            "INSERT INTO airport_detail(geo_entity_id, annual_passengers, passengers_year, scheduled_service) VALUES (?, 40000, 2023, TRUE)", airport
        )
        val card = mapper.readTree(call("GET", "/api/v1/entities/$airport").body())
        assertTrue(card.path("rarityTier").asString().isNotBlank(), card.toString())
        assertTrue(card.path("tp").asInt() > 0)

        val general = entity("AIRPORT", "Grass Strip")
        jdbc.update("INSERT INTO airport_detail(geo_entity_id, scheduled_service) VALUES (?, FALSE)", general)
        assertTrue(mapper.readTree(call("GET", "/api/v1/entities/$general").body()).path("rarityTier").isMissingNode)
    }

    @Test
    fun `card maps overlapping sight sets to system collection ids and both progress counts update`() {
        val sight = entity("ATTRACTION", "Set Test Tower")
        jdbc.update("INSERT INTO place_detail(geo_entity_id, category_code) VALUES (?, 'LANDMARK')", sight)
        val ids = List(2) { UUID.randomUUID() }
        val codes = ids.map { "TV336_TEST_$it" }
        val legacy = UUID.randomUUID()
        try {
            ids.zip(codes).forEach { (id, code) ->
                // The two tables deliberately use different IDs; the mapping must use system_code.
                val catalogId = UUID.randomUUID()
                jdbc.update("INSERT INTO sight_collection(id, collection_code, name_key, description_key) VALUES (?, ?, 'test.name', 'test.description')", catalogId, code)
                jdbc.update("INSERT INTO sight_catalog_entry(id, collection_id, geo_entity_id, slug, rank, category_code) VALUES (?, ?, ?, 'test-tower', 1, 'LANDMARK')", UUID.randomUUID(), catalogId, sight)
                jdbc.update("INSERT INTO collection(id, owner_user_id, name, collection_kind, system_code, name_key) VALUES (?, NULL, 'Test', 'SYSTEM_SET', ?, 'test.name')", id, code)
                jdbc.update("INSERT INTO collection_member(id, collection_id, geo_entity_id) VALUES (?, ?, ?)", UUID.randomUUID(), id, sight)
            }
            jdbc.update("INSERT INTO sight_collection(id, collection_code, name_key, description_key) VALUES (?, ?, 'test.name', 'test.description')", legacy, "TV336_LEGACY_$legacy")
            jdbc.update("INSERT INTO sight_catalog_entry(id, collection_id, geo_entity_id, slug, rank, category_code) VALUES (?, ?, ?, 'test-tower', 1, 'LANDMARK')", UUID.randomUUID(), legacy, sight)
            val card = mapper.readTree(call("GET", "/api/v1/entities/$sight").also { assertEquals(200, it.statusCode(), it.body()) }.body())
            val sets = card.path("sets").values().associateBy { it.path("collectionCode").asString() }
            ids.zip(codes).forEach { (id, code) -> assertEquals(id.toString(), sets.getValue(code).path("collectionId").asString()) }
            val legacyId = sets.getValue("TV336_LEGACY_$legacy").path("collectionId")
            assertTrue(legacyId.isNull || legacyId.isMissingNode)
            val request = """{"collectionIds":["${ids[0]}","${ids[1]}"]}"""
            val before = mapper.readTree(call("POST", "/api/v1/collections/progress", request).also { assertEquals(200, it.statusCode(), it.body()) }.body())
            assertEquals(2, before.size())
            assertTrue(before.values().all { it.path("total").asInt() == 1 && it.path("collected").asInt() == 0 })
            assertEquals(201, call("POST", "/api/v1/visits", """{"geoEntityId":"$sight","precision":"UNKNOWN"}""").statusCode())
            val after = mapper.readTree(call("POST", "/api/v1/collections/progress", request).body())
            assertEquals(2, after.size())
            assertTrue(after.values().all { it.path("total").asInt() == 1 && it.path("collected").asInt() == 1 })
            val missing = mapper.readTree(call("GET", "/api/v1/collections/${ids[0]}/members?filter=MISSING&limit=12").body())
            assertEquals(0, missing.path("items").size())
            val collected = mapper.readTree(call("GET", "/api/v1/collections/${ids[0]}/members?filter=COLLECTED&limit=12").body())
            assertEquals(sight.toString(), collected.path("items").values().single().path("geoEntityId").asString())
            assertEquals(1, jdbc.queryForObject("SELECT COUNT(*)::int FROM visit_episode WHERE user_id = ?", Int::class.java, demoUser))
        } finally {
            ids.forEach { id ->
                jdbc.update("DELETE FROM collection_member WHERE collection_id = ?", id)
                jdbc.update("DELETE FROM collection WHERE id = ?", id)
            }
            codes.forEach { jdbc.update("DELETE FROM sight_collection WHERE collection_code = ?", it) }
            jdbc.update("DELETE FROM sight_collection WHERE id = ?", legacy)
        }
    }

    @Test
    fun `rarest finds contain only confirmed canonical rare entities including retired airport codes`() {
        val airport = entity("AIRPORT", "Rarest historic test airport")
        val country = entity("TERRITORIAL_UNIT", "Test country")
        val unvisited = entity("AIRPORT", "Unvisited equally rare airport")
        val common = entity("AIRPORT", "Common test airport")
        listOf(airport, unvisited).forEach { id ->
            jdbc.update("INSERT INTO airport_detail(geo_entity_id, scheduled_service, annual_passengers, passengers_year) VALUES (?, TRUE, 100, 2024)", id)
        }
        jdbc.update("INSERT INTO airport_detail(geo_entity_id, scheduled_service, annual_passengers, passengers_year) VALUES (?, TRUE, 9000000, 2024)", common)
        jdbc.update("UPDATE airport_detail SET country_geo_entity_id = ? WHERE geo_entity_id = ?", country, airport)
        val airportVisit = call("POST", "/api/v1/visits", """{"geoEntityId":"$airport","precision":"UNKNOWN"}""")
        assertEquals(201, airportVisit.statusCode(), airportVisit.body())
        val airportVisitId = mapper.readTree(airportVisit.body()).path("id").asString()
        assertEquals(201, call("POST", "/api/v1/visits", """{"geoEntityId":"$common","precision":"UNKNOWN"}""").statusCode())
        jdbc.update("UPDATE geo_entity SET lifecycle_status = 'CLOSED' WHERE id = ?", airport)
        jdbc.update("UPDATE airport_detail SET vaulted_historic_tier = 'MYTHIC', vaulted_source = 'Test historic source' WHERE geo_entity_id = ?", airport)

        val response = call("GET", "/api/v1/dashboard/rarest-finds")
        assertEquals(200, response.statusCode(), response.body())
        assertTrue(response.headers().firstValue("Cache-Control").orElse("").contains("no-store"))
        val items = mapper.readTree(response.body()).path("items").values()
        val row = items.single { it.path("geoEntityId").asString() == airport.toString() }
        assertEquals("MYTHIC", row.path("tier").asString())
        assertTrue(row.path("vaulted").asBoolean())
        assertEquals("Test country", row.path("airportCountryName").asString())
        jdbc.update("INSERT INTO geo_entity_name(id, geo_entity_id, name, language_tag, name_type) VALUES (?, ?, 'Kraj testowy', 'pl', 'LOCAL')", UUID.randomUUID(), country)
        jdbc.update("INSERT INTO geo_entity_name(id, geo_entity_id, name, language_tag, name_type) VALUES (?, ?, 'Historyczne lotnisko', 'pl', 'LOCAL')", UUID.randomUUID(), airport)
        val localized = mapper.readTree(call("GET", "/api/v1/dashboard/rarest-finds", language = "pl").also {
            assertEquals(200, it.statusCode(), it.body())
        }.body()).path("items").values().single { it.path("geoEntityId").asString() == airport.toString() }
        assertEquals("Historyczne lotnisko", localized.path("name").asString())
        assertEquals("Kraj testowy", localized.path("airportCountryName").asString())

        val region = entity("TERRITORIAL_UNIT", "Test region")
        val state = entity("TERRITORIAL_UNIT", "Test state")
        val containment = """INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code)
            VALUES (?, ?, ?, 'CONTAINS', ?)"""
        jdbc.update(containment, UUID.randomUUID(), region, country, "TRIPVENTORY_SPECIAL")
        jdbc.update(containment, UUID.randomUUID(), state, region, "TRIPVENTORY_INTEGRAL_OVERSEAS")
        val island = rarestFindRows().single { it.path("geoEntityId").asString() == airport.toString() }
        assertEquals("Test country · Test state", island.path("airportCountryName").asString())
        assertFalse(items.any { it.path("geoEntityId").asString() in setOf(unvisited.toString(), common.toString()) })

        assertEquals(204, call("DELETE", "/api/v1/visits/$airportVisitId").statusCode())
        val after = rarestFindRows()
        assertFalse(after.any { it.path("geoEntityId").asString() == airport.toString() })
    }

    @Test
    fun `rarest sight is collected once across overlapping curated sets and removed after deletion`() {
        val sight = entity("ATTRACTION", "Rarest test sight")
        val unknown = entity("ATTRACTION", "Unknown rarity test sight")
        jdbc.update("INSERT INTO place_detail(geo_entity_id, category_code, annual_visitors, visitors_source, unesco_ref) VALUES (?, 'LANDMARK', 2500, 'Test authority', '99999999')", sight)
        jdbc.update("INSERT INTO place_detail(geo_entity_id, category_code) VALUES (?, 'LANDMARK')", unknown)
        val catalogIds = List(2) { UUID.randomUUID() }
        try {
            catalogIds.forEach { id ->
                jdbc.update("INSERT INTO sight_collection(id, collection_code, name_key, description_key) VALUES (?, ?, 'test.name', 'test.description')", id, "TV245_TEST_$id")
                jdbc.update("INSERT INTO sight_catalog_entry(id, collection_id, geo_entity_id, slug, rank, category_code) VALUES (?, ?, ?, 'rare-test-sight', 1, 'LANDMARK')", UUID.randomUUID(), id, sight)
                jdbc.update("INSERT INTO sight_catalog_entry(id, collection_id, geo_entity_id, slug, rank, category_code) VALUES (?, ?, ?, 'unknown-test-sight', 2, 'LANDMARK')", UUID.randomUUID(), id, unknown)
            }
            val sightVisit = call("POST", "/api/v1/visits", """{"geoEntityId":"$sight","precision":"UNKNOWN"}""")
            assertEquals(201, sightVisit.statusCode(), sightVisit.body())
            val sightVisitId = mapper.readTree(sightVisit.body()).path("id").asString()
            assertEquals(201, call("POST", "/api/v1/visits", """{"geoEntityId":"$unknown","precision":"UNKNOWN"}""").statusCode())
            val items = rarestFindRows()
            val found = items.single { it.path("geoEntityId").asString() == sight.toString() }
            assertEquals("MYTHIC", found.path("tier").asString())
            assertEquals("Test authority", found.path("visitorSource").asString())
            assertTrue(found.path("isUnesco").asBoolean(), found.toString())
            assertTrue(found.path("unescoKind").isNull || found.path("unescoKind").isMissingNode)
            assertFalse(items.any { it.path("geoEntityId").asString() == unknown.toString() })
            assertEquals(204, call("DELETE", "/api/v1/visits/$sightVisitId").statusCode())
            val after = rarestFindRows()
            assertFalse(after.any { it.path("geoEntityId").asString() == sight.toString() })
        } finally {
            catalogIds.forEach { jdbc.update("DELETE FROM sight_collection WHERE id = ?", it) }
        }
    }

    @Test
    fun `accessibility rarity uses the same single country as the entity card and not an arbitrary border side`() {
        val country = entity("TERRITORIAL_UNIT", "Test remote country")
        val second = entity("TERRITORIAL_UNIT", "Test second country")
        val city = entity("CITY", "Test remote city")
        val sight = entity("ATTRACTION", "Test remote attraction")
        // Use the canonical arrival estimate without registering another counted country.
        jdbc.update("INSERT INTO territorial_unit_detail(geo_entity_id, unit_kind, map_key) VALUES (?, 'SOVEREIGN_STATE', 'TV')", country)
        jdbc.update("INSERT INTO territorial_unit_detail(geo_entity_id, unit_kind) VALUES (?, 'SOVEREIGN_STATE')", second)
        jdbc.update("INSERT INTO place_detail(geo_entity_id, category_code, nearest_hub_km) VALUES (?, 'LANDMARK', 150)", sight)
        relate(country, city, "CONTAINS")
        relate(city, sight, "WITHIN_CITY_BOUNDARY")
        val catalogId = UUID.randomUUID()
        try {
            jdbc.update("INSERT INTO sight_collection(id, collection_code, name_key, description_key) VALUES (?, ?, 'test.name', 'test.description')", catalogId, "TV245_ACCESS_$catalogId")
            jdbc.update("INSERT INTO sight_catalog_entry(id, collection_id, geo_entity_id, slug, rank, category_code) VALUES (?, ?, ?, 'remote-test-sight', 1, 'LANDMARK')", UUID.randomUUID(), catalogId, sight)
            assertEquals(201, call("POST", "/api/v1/visits", """{"geoEntityId":"$sight","precision":"UNKNOWN"}""").statusCode())
            val found = rarestFindRows().single { it.path("geoEntityId").asString() == sight.toString() }
            assertEquals("LEGENDARY", found.path("tier").asString())
            assertEquals("MYTHIC", found.path("countryRarity").asString())
            val card = mapper.readTree(call("GET", "/api/v1/entities/$sight").also { assertEquals(200, it.statusCode(), it.body()) }.body())
            assertEquals(found.path("tier").asString(), card.path("rarityTier").asString())
            relate(second, sight, "LOCATED_IN")
            assertFalse(rarestFindRows().any { it.path("geoEntityId").asString() == sight.toString() })
        } finally {
            jdbc.update("DELETE FROM sight_collection WHERE id = ?", catalogId)
            jdbc.update("DELETE FROM geo_entity_relationship WHERE child_geo_entity_id IN (?, ?)", city, sight)
            jdbc.update("DELETE FROM territorial_unit_detail WHERE geo_entity_id IN (?, ?)", country, second)
        }
    }

    private fun rarestFindRows(): List<tools.jackson.databind.JsonNode> {
        val response = call("GET", "/api/v1/dashboard/rarest-finds")
        assertEquals(200, response.statusCode(), response.body())
        val items = mapper.readTree(response.body()).path("items")
        assertTrue(items.isArray, response.body())
        return items.values().toList()
    }

    @Test
    fun `unknown entity is a 404`() {
        assertEquals(404, call("GET", "/api/v1/entities/${UUID.randomUUID()}").statusCode())
    }

    @Test
    fun `sight navigation preserves exact visit boundaries`() {
        val sights = io.tripventory.sights.application.CuratedSightCatalogLoader().allEntries.associateBy { it.slug }
        fun id(slug: String) = sights.getValue(slug).geoEntityId.toString()
        fun card(slug: String) = mapper.readTree(call("GET", "/api/v1/entities/${id(slug)}", language = "pl").body())
        fun links(slug: String, key: String) = card(slug).path(key).values().map { it.path("id").asString() }
        val parent = "antelope-canyon"
        val upper = "upper-antelope-canyon"
        val lower = "lower-antelope-canyon"
        assertEquals(listOf(id(upper), id(lower)), links(parent, "sightParts"))
        for (part in card(parent).path("sightParts").values()) {
            val detail = card(if (part.path("id").asString() == id(upper)) upper else lower)
            assertEquals(detail.path("latitude"), part.path("mapPoint").path("latitude"))
            assertEquals(detail.path("longitude"), part.path("mapPoint").path("longitude"))
        }
        assertEquals(listOf(id(parent)), links(upper, "sightParents"))
        assertEquals(listOf(id(lower)), links(upper, "relatedSights"))
        assertFalse(id(parent) in links(upper, "cascade"))
        assertTrue(id("jungfrau") in links("jungfraujoch", "relatedSights"))
        assertFalse(id("jungfrau") in links("jungfraujoch", "cascade"))
        assertTrue(id("jungfraujoch") in links("jungfrau", "relatedSights"))
        assertTrue(card("four-corners-monument").path("publishedScore").isObject)
        // Follow a real check-in through the same HTTP cards, scores and guides the client reads.
        fun checkIn(slug: String) {
            val result = call("POST", "/api/v1/visits", """{"geoEntityId":"${id(slug)}","precision":"UNKNOWN"}""")
            assertEquals(201, result.statusCode(), result.body())
            assertTrue(card(slug).path("visited").asBoolean())
            assertEquals(1, card(slug).path("visits").size())
        }
        fun noCredit(slug: String) {
            val other = card(slug)
            assertFalse(other.path("visited").asBoolean(), slug)
            assertEquals(0, other.path("visits").size(), slug)
        }
        fun guide(slug: String) = call("GET", "/api/v1/places/${id(slug)}/experience", language = "pl")
        checkIn(lower)
        noCredit(parent)
        noCredit(upper)
        checkIn("jungfraujoch")
        noCredit("jungfrau")
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*)::int FROM visit_episode WHERE user_id = ?", Int::class.java, demoUser))
        for (slug in listOf(upper, lower)) {
            val response = guide(slug)
            assertEquals(200, response.statusCode(), response.body())
            val plan = mapper.readTree(response.body())
            assertEquals(id(slug), plan.path("attractionId").asString())
            assertTrue(plan.path("factors").values().any {
                it.path("code").asString() == "GUIDE_REQUIRED" &&
                    it.path("factState").asString() == "PRESENT"
            })
        }
        // Neighbours keep their own estimated conditions and never inherit a related sight's.
        fun factorCodes(slug: String): List<String> {
            val response = guide(slug)
            assertEquals(200, response.statusCode(), slug)
            val plan = mapper.readTree(response.body())
            assertEquals(id(slug), plan.path("attractionId").asString())
            return (plan.path("factors").values() + plan.path("estimatedProfile").path("factors").values())
                .map { it.path("code").asString() }
        }
        assertTrue(factorCodes(parent).isNotEmpty())
        assertFalse("ALTITUDE_EXPOSURE" in factorCodes("jungfrau"))
        assertFalse("WEATHER_SENSITIVE" in factorCodes("jungfraujoch"))
        fun wow(slug: String) = card(slug).path("publishedScore").path("score").path("wow").asInt()
        assertEquals(900, wow("jungfraujoch"))
        assertEquals(929, wow("jungfrau"))
        assertTrue(card(upper).path("publishedScore").isObject)
        for (slug in listOf(parent, lower)) {
            assertFalse(card(slug).path("publishedScore").isObject, slug)
        }
        val upperId = sights.getValue(upper).geoEntityId
        try {
            jdbc.update("UPDATE standalone_sight SET active = FALSE WHERE geo_entity_id = ?", upperId)
            assertEquals(listOf(id(lower)), links(parent, "sightParts"))
            assertTrue(links(upper, "sightParents").isEmpty())
            assertFalse(card(upper).path("publishedScore").isObject)
            assertEquals(200, guide(lower).statusCode())
            assertEquals(204, call("GET", "/api/v1/places/$upperId/experience").statusCode())
        } finally {
            jdbc.update("UPDATE standalone_sight SET active = TRUE WHERE geo_entity_id = ?", upperId)
        }
        val known = sights.values.map { it.geoEntityId }.toSet()
        assertTrue(known.containsAll(io.tripventory.geography.infrastructure.jdbc.SightLinks.byId.keys))
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun registerDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
