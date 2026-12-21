package io.tripventory.experience

import io.tripventory.backend.TripventoryApplication
import io.tripventory.experience.application.ExperienceCatalogue
import io.tripventory.experience.application.ExperiencePlaceAvailability
import io.tripventory.geography.unesco.UnescoCatalogLoader
import io.tripventory.sights.application.CuratedSightCatalogLoader
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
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
class ExperienceApiIntegrationTest {
    @LocalServerPort private var port: Int = 0
    @Autowired private lateinit var catalogue: ExperienceCatalogue
    @Autowired private lateinit var availability: ExperiencePlaceAvailability
    @Autowired private lateinit var sights: CuratedSightCatalogLoader
    private val client = HttpClient.newHttpClient()
    private val mapper = ObjectMapper()

    private fun get(id: UUID): HttpResponse<String> = client.send(
        HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/api/v1/places/$id/experience"))
            .timeout(Duration.ofSeconds(10)).header("Accept-Language", "pl-PL").GET().build(),
        HttpResponse.BodyHandlers.ofString(),
    )

    @Test
    fun `every shipped guide belongs to an active attraction and anchors have public evidence`() {
        val slugs = setOf("matterhorn", "sagrada-familia", "trevi-fountain", "skocjan-caves", "acropolis", "victoria-falls",
            "upper-antelope-canyon", "lower-antelope-canyon")
        val ids = sights.allEntries.filter { it.slug in slugs }.map { it.geoEntityId } + UnescoCatalogLoader.entityId("1645")
        assertEquals(9, ids.toSet().size)
        assertTrue(catalogue.entityIds.containsAll(ids))
        val inactive = catalogue.entityIds.filterNot { availability.isActiveAttraction(it) }
        assertTrue(inactive.isEmpty(), "Unknown or inactive guide IDs: $inactive")
        ids.forEach { id ->
            val response = get(id)
            assertEquals(200, response.statusCode(), id.toString())
            val json = mapper.readTree(response.body())
            assertTrue(json.path("sourceUrls").size() > 0)
            assertEquals(requireNotNull(catalogue.guideFor(id, "pl")).verifiedOn, json.path("verifiedOn").asString())
            val guide = requireNotNull(catalogue.guideFor(id, "pl"))
            guide.signatureExperience?.let { assertEquals(it, json.path("signatureExperience").asString()) }
            guide.photoTip?.let { assertEquals(it, json.path("photoTip").asString()) }
        }
        assertEquals(204, get(UUID(0L, 0L)).statusCode())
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
