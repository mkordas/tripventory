package io.tripventory.security

import io.tripventory.backend.TripventoryApplication

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.oauth2.jwt.BadJwtException
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.context.annotation.Primary
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import org.testcontainers.utility.DockerImageName
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.time.Instant

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Import(ProductionOidcSecurityIntegrationTest.FakeIssuerConfiguration::class)
class ProductionOidcSecurityIntegrationTest {
    @LocalServerPort
    private var port: Int = 0

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    private val http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()

    @Test
    fun `production API rejects anonymous requests and accepts only configured issuer tokens`() {
        val anonymous = get("/api/v1/flights")
        assertEquals(401, anonymous.statusCode())

        val wrongIssuer = get("/api/v1/flights", "wrong-issuer-token")
        assertEquals(401, wrongIssuer.statusCode())
        val wrongAudience = get("/api/v1/flights", "wrong-audience-token")
        assertEquals(401, wrongAudience.statusCode())

        val first = get("/api/v1/flights", "user-a-token")
        val sameGoogleAccountAlternateIssuer = get("/api/v1/flights", "user-a-alternate-issuer-token")
        val second = get("/api/v1/flights", "user-b-token")
        assertEquals(200, first.statusCode(), first.body())
        assertEquals(200, sameGoogleAccountAlternateIssuer.statusCode(), sameGoogleAccountAlternateIssuer.body())
        assertEquals(200, second.statusCode(), second.body())
        assertEquals("[]", first.body())
        assertEquals("[]", second.body())

        val ids = jdbc.query(
            "SELECT user_id FROM oidc_identity WHERE issuer = ? AND subject IN ('subject-a', 'subject-b') ORDER BY subject",
            { rs, _ -> rs.getObject(1, java.util.UUID::class.java) }, ISSUER
        )
        assertEquals(2, ids.distinct().size)
        assertNotEquals(ids[0], ids[1])
        val alternateIssuerId = jdbc.queryForObject(
            "SELECT user_id FROM oidc_identity WHERE issuer = ? AND subject = 'subject-a'",
            java.util.UUID::class.java, "https://accounts.google.com"
        )
        assertEquals(ids.first(), alternateIssuerId)
        assertTrue(jdbc.queryForObject("SELECT count(*) FROM oidc_identity WHERE issuer = ?", Int::class.java, ISSUER)!! >= 2)
    }

    private fun get(path: String, token: String? = null): HttpResponse<String> {
        val builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port$path"))
            .timeout(Duration.ofSeconds(10))
            .GET()
        token?.let { builder.header("Authorization", "Bearer $it") }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString())
    }

    @TestConfiguration(proxyBeanMethods = false)
    class FakeIssuerConfiguration {
        @Bean
        @Primary
        fun testJwtDecoder(): JwtDecoder = JwtDecoder { token ->
            val issuer = when (token) {
                "wrong-issuer-token" -> "https://attacker.example.test"
                "user-a-alternate-issuer-token" -> "accounts.google.com"
                else -> ISSUER
            }
            val subject = when (token) {
                "user-a-token", "user-a-alternate-issuer-token" -> "subject-a"
                "user-b-token" -> "subject-b"
                "wrong-issuer-token" -> "subject-injected"
                "wrong-audience-token" -> "subject-wrong-audience"
                else -> throw BadJwtException("Unknown integration test token")
            }
            val now = Instant.now()
            Jwt.withTokenValue(token)
                .header("alg", "none")
                .issuer(issuer)
                .subject(subject)
                .audience(if (token == "wrong-audience-token") listOf("another-api") else listOf("tripventory-web-client.apps.googleusercontent.com"))
                .issuedAt(now.minusSeconds(1))
                .expiresAt(now.plusSeconds(60))
                .build()
        }
    }

    companion object {
        private const val ISSUER = "https://accounts.google.com"

        @field:Container
        @JvmField
        val postgis: PostgreSQLContainer = PostgreSQLContainer(
            DockerImageName.parse("postgis/postgis:18-3.7").asCompatibleSubstituteFor("postgres")
        ).withDatabaseName("tripventory_security_test")
            .withUsername("tripventory")
            .withPassword("tripventory-test")

        @JvmStatic
        @DynamicPropertySource
        fun properties(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url", postgis::getJdbcUrl)
            registry.add("spring.datasource.username", postgis::getUsername)
            registry.add("spring.datasource.password", postgis::getPassword)
            registry.add("tripventory.security.google.allowed-issuers") { "https://accounts.google.com,accounts.google.com" }
            registry.add("tripventory.security.google.allowed-audiences") { "tripventory-web-client.apps.googleusercontent.com" }
            registry.add("tripventory.security.google.jwks-uri") { "https://www.googleapis.com/oauth2/v3/certs" }
            registry.add("tripventory.web.allowed-origins") { "https://app.tripventory.example" }
        }
    }
}
