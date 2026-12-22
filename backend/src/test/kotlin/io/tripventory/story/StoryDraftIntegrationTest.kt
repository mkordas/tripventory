package io.tripventory.story

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import io.tripventory.archive.application.PersonalArchiveService
import io.tripventory.backend.TripventoryApplication
import io.tripventory.common.NotFoundException
import io.tripventory.shared.api.CreateStoryDraftRequestDto
import io.tripventory.shared.api.UploadStoryAudioChunkRequestDto
import io.tripventory.story.application.SpeechTranscriber
import io.tripventory.story.application.StoryDraftService
import io.tripventory.story.application.TranscriptionRequest
import io.tripventory.story.application.TranscriptionResult
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.context.TestPropertySource
import org.testcontainers.junit.jupiter.Testcontainers
import java.sql.Timestamp
import java.time.Instant
import java.util.Base64
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class])
@Import(StoryDraftIntegrationTest.StubSttConfig::class)
@ActiveProfiles("local")
@TestPropertySource(properties = ["tripventory.local.demo-data.enabled=false"])
class StoryDraftIntegrationTest {

    @TestConfiguration
    class StubSttConfig {
        @Bean
        @Primary
        fun stubTranscriber(): SpeechTranscriber = object : SpeechTranscriber {
            override val providerName = "stub"
            override val modelName = "stub-1"
            override fun transcribe(request: TranscriptionRequest): TranscriptionResult {
                val text = String(request.audioBytes, Charsets.UTF_8)
                return TranscriptionResult(text, providerName, modelName)
            }
        }
    }

    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var drafts: StoryDraftService
    @Autowired private lateinit var archive: PersonalArchiveService

    private val userId = UUID.randomUUID()
    private val otherUserId = UUID.randomUUID()

    @BeforeEach
    fun setUp() {
        jdbc.update("INSERT INTO app_user(id) VALUES (?)", userId)
        jdbc.update("INSERT INTO app_user(id) VALUES (?)", otherUserId)
    }

    @Test
    fun `encrypts transcript, nulls audio immediately after transcription, stitches chunks, and logs zero content`() {
        val logger = LoggerFactory.getLogger(StoryDraftService::class.java) as Logger
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        logger.addAppender(appender)

        val secretMarker = "SYNTH_PRIVATE_STORY_MARKER_9911"
        try {
            val draft = drafts.create(userId, CreateStoryDraftRequestDto(optedIn = true))
            val draftId = UUID.fromString(draft.id)

            // Cross-account access returns 404.
            assertFailsWith<NotFoundException> { drafts.get(otherUserId, draftId) }

            val chunk1Text = "$secretMarker In 1994 I visited Siena and Assisi"
            val chunk2Text = "Siena and Assisi, then later cycled past Mariacel."

            val r1 = drafts.uploadChunk(
                userId, draftId,
                UploadStoryAudioChunkRequestDto(
                    chunkIndex = 0, idempotencyKey = "k-0", mimeType = "audio/webm",
                    audioBase64 = Base64.getEncoder().encodeToString(chunk1Text.toByteArray()),
                    durationSeconds = 60, overlapMs = 1500
                )
            )
            assertTrue(r1.audioDeleted)

            // Verify idempotent replay does not duplicate chunk or duration.
            val replay = drafts.uploadChunk(
                userId, draftId,
                UploadStoryAudioChunkRequestDto(
                    chunkIndex = 0, idempotencyKey = "k-0", mimeType = "audio/webm",
                    audioBase64 = Base64.getEncoder().encodeToString(chunk1Text.toByteArray()),
                    durationSeconds = 60
                )
            )
            assertTrue(replay.replayed)
            assertEquals(60, replay.totalDurationSeconds)

            val r2 = drafts.uploadChunk(
                userId, draftId,
                UploadStoryAudioChunkRequestDto(
                    chunkIndex = 1, idempotencyKey = "k-1", mimeType = "audio/webm",
                    audioBase64 = Base64.getEncoder().encodeToString(chunk2Text.toByteArray()),
                    durationSeconds = 60, overlapMs = 1500
                )
            )
            assertEquals(120, r2.totalDurationSeconds)
            assertEquals(1, r2.fullTranscript.split("Siena and Assisi").size - 1, "Chunk overlap must not duplicate words")

            // Encrypted audio bytes MUST be NULLed immediately after transcription.
            val nonNullAudio = jdbc.queryForObject(
                "SELECT count(*) FROM story_draft_chunk WHERE draft_id = ? AND encrypted_audio IS NOT NULL",
                Int::class.java, draftId
            )
            assertEquals(0, nonNullAudio)

            // Stored transcript ciphertext MUST NOT contain plaintext marker.
            val rawCiphertext = jdbc.queryForObject(
                "SELECT encrypted_transcript FROM story_draft WHERE id = ?",
                ByteArray::class.java, draftId
            )
            assertTrue(!String(rawCiphertext ?: ByteArray(0), Charsets.ISO_8859_1).contains(secretMarker))

            // Dedicated audio-second quota must NOT consume AI parse quota.
            val parseQuotaRows = jdbc.queryForObject(
                "SELECT count(*) FROM ai_parse_user_daily WHERE user_id = ?",
                Int::class.java, userId
            )
            assertEquals(0, parseQuotaRows)

            // Zero content logged.
            assertTrue(appender.list.none { it.formattedMessage.contains(secretMarker) })

            // Deleting on confirm removes draft and chunks immediately.
            drafts.deleteForUser(userId, draftId)
            assertNull(drafts.getActive(userId))
        } finally {
            logger.detachAppender(appender)
        }
    }

    @Test
    fun `purges expired drafts and deletes on sign-out and account erasure`() {
        val expiredDraft = drafts.create(userId, CreateStoryDraftRequestDto(transcript = "old", optedIn = true))
        jdbc.update(
            "UPDATE story_draft SET created_at = ?, expires_at = ? WHERE id = ?",
            Timestamp.from(Instant.now().minusSeconds(8 * 86400)),
            Timestamp.from(Instant.now().minusSeconds(86400 + 3600)),
            UUID.fromString(expiredDraft.id)
        )
        assertTrue(drafts.purgeExpired() >= 1)

        drafts.create(userId, CreateStoryDraftRequestDto(transcript = "active", optedIn = true))
        assertEquals(1, drafts.deleteAllForUser(userId))
        assertNull(drafts.getActive(userId))

        drafts.create(userId, CreateStoryDraftRequestDto(transcript = "erased", optedIn = true))
        archive.eraseAccount(userId)
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM story_draft WHERE user_id = ?", Int::class.java, userId))
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun database(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_story_draft_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
