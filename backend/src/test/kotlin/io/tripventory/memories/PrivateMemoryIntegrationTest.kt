package io.tripventory.memories

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import io.tripventory.archive.application.PersonalArchiveService
import io.tripventory.backend.TripventoryApplication
import io.tripventory.memories.application.PrivateMemoryService
import io.tripventory.memories.application.releaseInstant
import io.tripventory.shared.api.PrivateMemoryContentDto
import io.tripventory.shared.api.SavePrivateMemoryDto
import io.tripventory.shared.domain.PersonalArchiveValidator
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Testcontainers
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.zip.ZipInputStream

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(
    classes = [TripventoryApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = ["tripventory.local.demo-data.enabled=false"]
)
@ActiveProfiles("local")
@Import(PrivateMemoryIntegrationTest.TimeConfig::class)
class PrivateMemoryIntegrationTest {
    class TestClock : Clock() {
        @Volatile var now: Instant = Instant.parse("2028-01-01T00:00:00Z")
        override fun instant() = now
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = Clock.fixed(now, zone)
    }

    @TestConfiguration(proxyBeanMethods = false)
    class TimeConfig {
        @Bean @Primary fun memoryClock() = TestClock()
    }

    @LocalServerPort private var port: Int = 0
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var clock: TestClock
    @Autowired private lateinit var archive: PersonalArchiveService
    @Autowired private lateinit var service: PrivateMemoryService
    private val http = HttpClient.newHttpClient()
    private val owner = UUID.fromString("11111111-1111-4111-8111-111111111111")
    private val other = UUID.fromString("22222222-2222-4222-8222-222222222222")
    private val root = "/api/v1/account/memories"
    private val id = UUID.randomUUID()
    private val path = "$root/$id"
    private val secret = "SYNTH-Capsule-Żółć"
    private val capsule = """{"expectedVersion":0,"content":{"text":"$secret","listName":"SYNTH-list",
        "precision":"MONTH","startsOn":"2024-02"},"unlockOn":"2028-03-27","unlockZone":"Europe/Warsaw"}"""

    @BeforeEach
    fun prepare() {
        clock.now = Instant.parse("2028-03-26T21:59:59.999999999Z")
        for (user in listOf(owner, other)) {
            jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT DO NOTHING", user)
            jdbc.update("DELETE FROM private_memory WHERE user_id = ?", user)
        }
    }

    private fun send(method: String, url: String, body: String = ""): HttpResponse<String> =
        http.send(
            HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port$url"))
                .header("Content-Type", "application/json")
                .method(method, HttpRequest.BodyPublishers.ofString(body)).build(),
            HttpResponse.BodyHandlers.ofString()
        )

    private fun note(version: Long, text: String = secret) =
        """{"expectedVersion":$version,"content":{"text":"$text"}}"""

    private fun count(user: UUID) =
        jdbc.queryForObject("SELECT count(*) FROM private_memory WHERE user_id = ?", Int::class.java, user)

    @Test
    fun `sealed content does not escape through save detail list edit or either archive before local midnight`() {
        service.save(other, id, SavePrivateMemoryDto(0, PrivateMemoryContentDto("SYNTH-other")))
        for (response in listOf(send("PUT", path, capsule), send("GET", path), send("GET", root))) {
            assertEquals(200, response.statusCode())
            assertTrue(response.headers().firstValue("Cache-Control").orElse("").contains("no-store"))
            assertTrue(response.body().contains("\"locked\":true"))
            assertFalse(response.body().contains(secret))
            assertFalse(response.body().contains("SYNTH-list"))
            assertFalse(response.body().contains("2024-02"))
        }
        assertEquals(409, send("PUT", path, note(1)).statusCode())
        assertEquals(409, send("PUT", path, capsule).statusCode())
        val json = archive.exportArchiveJson(owner)
        assertFalse(json.contains("SYNTH"))
        val validation = PersonalArchiveValidator.validateJson(json)
        assertTrue(validation.valid)
        assertTrue(validation.warnings.isEmpty())
        assertEquals(1, validation.summary?.privateMemories)
        val zip = archive.exportArchiveZip(owner)
        assertTrue(archive.validateArchiveZip(zip).valid)
        ZipInputStream(zip.inputStream()).use { stream ->
            while (stream.nextEntry != null) assertFalse(stream.readBytes().decodeToString().contains("SYNTH"))
        }

        clock.now = Instant.parse("2028-03-26T22:00:00Z")
        val released = service.get(owner, id)
        assertFalse(released.locked)
        assertEquals(secret, released.content?.text)
        assertEquals("2024-02", released.content?.startsOn)
        assertEquals("SYNTH-list", released.content?.listName)
        assertTrue(send("GET", path).body().contains("SYNTH-list"))
        assertTrue(archive.exportArchiveJson(owner).contains(secret))
        assertTrue(archive.validateArchiveZip(archive.exportArchiveZip(owner)).valid)
        assertEquals(200, send("PUT", path, note(1)).statusCode())
    }

    @Test
    fun `unknown dates concurrent edits stale deletes and delayed creates preserve one intent`() {
        assertEquals(200, send("PUT", path, note(0)).statusCode())
        val content = requireNotNull(service.get(owner, id).content)
        assertEquals("UNKNOWN", content.precision)
        assertNull(content.startsOn)
        assertNull(content.endsOn)
        val writes = (1..2).map { CompletableFuture.supplyAsync { send("PUT", path, note(1, "SYNTH-$it")).statusCode() } }
        assertEquals(listOf(200, 409), writes.map { it.join() }.sorted())
        assertEquals(409, send("DELETE", "$path?expectedVersion=1").statusCode())
        assertEquals(204, send("DELETE", "$path?expectedVersion=2").statusCode())
        assertEquals(404, send("GET", path).statusCode())
        assertEquals(409, send("PUT", path, note(0)).statusCode())
        assertTrue(archive.exportArchive(owner).privateMemories.isEmpty())
        assertEquals(0, jdbc.queryForObject(
            "SELECT count(content) FROM private_memory WHERE user_id = ?", Int::class.java, owner
        ))
    }

    @Test
    fun `explicit delete works while locked and synchronous erasure removes active sealed and deleted records`() {
        service.save(other, id, SavePrivateMemoryDto(0, PrivateMemoryContentDto("SYNTH-other")))
        assertEquals(200, send("PUT", path, capsule).statusCode())
        assertEquals(204, send("DELETE", "$path?expectedVersion=1").statusCode())
        assertEquals(200, send("PUT", "$root/${UUID.randomUUID()}", capsule).statusCode())
        assertEquals(200, send("PUT", "$root/${UUID.randomUUID()}", note(0)).statusCode())
        assertEquals(3, count(owner))
        assertEquals(200, send("DELETE", "/api/v1/account").statusCode())
        assertEquals(0, count(owner))
        assertEquals(1, count(other))
        assertEquals("SYNTH-other", service.get(other, id).content?.text)
    }

    @Test
    fun `local reset removes real writes across two successive scenarios for only the current account`() {
        service.save(other, id, SavePrivateMemoryDto(0, PrivateMemoryContentDto("SYNTH-other")))
        repeat(2) {
            assertEquals(200, send("PUT", path, capsule).statusCode())
            assertEquals(1, count(owner))
            assertEquals(204, send("POST", "/__test/reset").statusCode())
            assertEquals(0, count(owner))
            assertEquals(1, count(other))
        }
    }

    @Test
    fun `invalid writes and corrupt storage never echo content into errors or logs`() {
        val logger = LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME) as Logger
        val events = ListAppender<ILoggingEvent>().apply { start() }
        logger.addAppender(events)
        try {
            for (bad in listOf(
                capsule.replace("Europe/Warsaw", "SYNTH-Invalid"),
                capsule.replace("2028-03-27", "2028-03-26"),
                capsule.replace("2024-02", "2024-13"),
                capsule.replace("MONTH", "SYNTH_%2F_記憶"),
                note(0, "SYNTH-label: %2B\\u0000"),
                note(0).dropLast(2)
            )) {
                val response = send("PUT", path, bad)
                assertEquals(400, response.statusCode())
                assertFalse(response.body().contains("SYNTH"))
            }
            assertEquals(0, count(owner))
            assertEquals(200, send("PUT", path, note(0)).statusCode())
            jdbc.update("UPDATE private_memory SET content = ? WHERE user_id = ?", "SYNTH-corrupt", owner)
            val failure = send("GET", root)
            assertEquals(503, failure.statusCode())
            assertFalse(failure.body().contains("SYNTH"))
        } finally {
            logger.detachAppender(events)
            events.stop()
        }
        events.list.forEach { event ->
            assertFalse(event.formattedMessage.contains("SYNTH", ignoreCase = true))
            var cause = event.throwableProxy
            while (cause != null) {
                assertFalse(cause.message.orEmpty().contains("SYNTH", ignoreCase = true))
                cause = cause.cause
            }
        }
    }

    @Test
    fun `midnight gaps use first valid instant and nonexistent dates fail closed`() {
        val before = Instant.parse("2010-01-01T00:00:00Z")
        assertEquals(Instant.parse("2018-11-04T03:00:00Z"), releaseInstant("2018-11-04", "America/Sao_Paulo", before))
        assertEquals(Instant.parse("2028-03-26T10:00:00Z"), releaseInstant("2028-03-27", "Pacific/Kiritimati", before))
        assertThrows(IllegalArgumentException::class.java) { releaseInstant("2011-12-30", "Pacific/Apia", before) }
        assertThrows(IllegalArgumentException::class.java) { releaseInstant("2028-03-27", null, before) }
        assertThrows(IllegalArgumentException::class.java) { releaseInstant(null, "UTC", before) }
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun registerDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_private_memory_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
