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

    private class RetryRace(val failOld: Boolean) {
        val started = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val attempts = java.util.concurrent.atomic.AtomicInteger()
    }

    @TestConfiguration
    class StubSttConfig {
        private val failedOnce = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

        @Bean
        @Primary
        fun stubTranscriber(): SpeechTranscriber = object : SpeechTranscriber {
            override val providerName = "stub"
            override val modelName = "stub-1"
            override fun transcribe(request: TranscriptionRequest): TranscriptionResult {
                val text = String(request.audioBytes, Charsets.UTF_8)
                retryRaces[text]?.let { race ->
                    if (race.attempts.incrementAndGet() == 1) {
                        race.started.countDown()
                        check(race.release.await(10, java.util.concurrent.TimeUnit.SECONDS))
                        if (race.failOld) throw io.tripventory.story.application.SpeechTranscriptionException("Old attempt failed")
                        return TranscriptionResult("OUTDATED", providerName, modelName)
                    }
                    return TranscriptionResult("RECOVERED", providerName, modelName)
                }
                if (text.startsWith("FAIL_ONCE_MARKER:") && failedOnce.add(text)) {
                    throw io.tripventory.story.application.SpeechTranscriptionException("Simulated transient STT failure")
                }
                return TranscriptionResult(text.removePrefix("FAIL_ONCE_MARKER:"), providerName, modelName)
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
                    durationSeconds = 60, overlapMs = 1500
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

        val erasedDraft = drafts.create(userId, CreateStoryDraftRequestDto(transcript = "erased", optedIn = true))
        val erasedDraftId = UUID.fromString(erasedDraft.id)
        drafts.uploadChunk(
            userId, erasedDraftId,
            UploadStoryAudioChunkRequestDto(
                chunkIndex = 0, idempotencyKey = "erase-0", mimeType = "audio/webm",
                audioBase64 = Base64.getEncoder().encodeToString("ERASE_AUDIO_MARKER".toByteArray()),
                durationSeconds = 15
            )
        )
        jdbc.update(
            "INSERT INTO story_commit_operation(user_id, operation_id, request_hash, result_payload) VALUES (?, ?, 'hash', '{}'::jsonb)",
            userId, UUID.randomUUID()
        )
        val journeyActivityId = UUID.randomUUID()
        val journeyId = UUID.randomUUID()
        jdbc.update("INSERT INTO activity(id, user_id, activity_type, status) VALUES (?, ?, 'UNKNOWN_TRANSPORT', 'COMPLETED')", journeyActivityId, userId)
        jdbc.update(
            """INSERT INTO travel_journey(id, user_id, activity_id, title, date_precision, date_semantics, order_mode, source)
               VALUES (?, ?, ?, 'Erased Journey', 'UNKNOWN', 'UNSPECIFIED', 'UNORDERED', 'TRAVEL_STORY')""".trimIndent(),
            journeyId, userId, journeyActivityId
        )
        jdbc.update(
            "INSERT INTO travel_journey_leg(id, journey_id, user_id, travel_mode, direction) VALUES (?, ?, ?, 'CAR', 'OUTBOUND')",
            UUID.randomUUID(), journeyId, userId
        )
        archive.eraseAccount(userId)
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM story_draft_chunk WHERE user_id = ?", Int::class.java, userId))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM story_draft WHERE user_id = ?", Int::class.java, userId))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM story_audio_quota_user_daily WHERE user_id = ?", Int::class.java, userId))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM story_commit_operation WHERE user_id = ?", Int::class.java, userId))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM travel_journey_leg WHERE user_id = ?", Int::class.java, userId))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM travel_journey_member WHERE user_id = ?", Int::class.java, userId))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM travel_journey_order_edge WHERE user_id = ?", Int::class.java, userId))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM travel_journey WHERE user_id = ?", Int::class.java, userId))
    }

    @Test
    fun `typed and edited text survives recording append and completed chunk replay`() {
        val draft = drafts.create(userId, CreateStoryDraftRequestDto(transcript = "My typed Siena story.", optedIn = true))
        val id = UUID.fromString(draft.id)
        fun upload(index: Int, text: String) = drafts.uploadChunk(
            userId, id, UploadStoryAudioChunkRequestDto(
                chunkIndex = index, idempotencyKey = "append-$index", mimeType = "audio/webm",
                audioBase64 = Base64.getEncoder().encodeToString(text.toByteArray()), durationSeconds = 30
            )
        )
        val first = upload(0, "I saw Assisi.")
        assertEquals("My typed Siena story.\nI saw Assisi.", first.fullTranscript)
        assertEquals(first.fullTranscript, drafts.finalize(userId, id).transcript)
        drafts.updateTranscript(userId, id, "Corrected travel notes.")
        val replay = upload(0, "I saw Assisi.")
        assertTrue(replay.replayed)
        assertEquals("Corrected travel notes.", replay.fullTranscript)
        val second = upload(1, "Later I visited Rome.")
        assertEquals("Corrected travel notes.\nLater I visited Rome.", second.fullTranscript)
        assertEquals(60, second.totalDurationSeconds)
        assertEquals(second.fullTranscript, drafts.finalize(userId, id).transcript)
        drafts.updateTranscript(userId, id, "")
        assertEquals("A new beginning.", upload(2, "A new beginning.").fullTranscript)
        assertEquals("A new beginning.", drafts.finalize(userId, id).transcript)
    }

    @Test
    fun `stitches out-of-order chunk completions strictly by chunk_index and persists nextChunkIndex`() {
        val draft = drafts.create(userId, CreateStoryDraftRequestDto(optedIn = true))
        val draftId = UUID.fromString(draft.id)

        // Upload chunk 2 first, then chunk 0, then chunk 1 (simulating out-of-order STT completion!).
        drafts.uploadChunk(
            userId, draftId,
            UploadStoryAudioChunkRequestDto(
                chunkIndex = 2, idempotencyKey = "ooo-2", mimeType = "audio/webm",
                audioBase64 = Base64.getEncoder().encodeToString("THIRD_ROMAN_STOP.".toByteArray()),
                durationSeconds = 30
            )
        )
        assertFailsWith<io.tripventory.common.ConflictException> { drafts.finalize(userId, draftId) }
        assertFailsWith<io.tripventory.common.ConflictException> { drafts.parseDraft(userId, draftId) }
        drafts.uploadChunk(
            userId, draftId,
            UploadStoryAudioChunkRequestDto(
                chunkIndex = 0, idempotencyKey = "ooo-0", mimeType = "audio/webm",
                audioBase64 = Base64.getEncoder().encodeToString("FIRST_SIENA_STOP.".toByteArray()),
                durationSeconds = 30
            )
        )
        val last = drafts.uploadChunk(
            userId, draftId,
            UploadStoryAudioChunkRequestDto(
                chunkIndex = 1, idempotencyKey = "ooo-1", mimeType = "audio/webm",
                audioBase64 = Base64.getEncoder().encodeToString("SECOND_ASSISI_STOP.".toByteArray()),
                durationSeconds = 30
            )
        )
        val pos0 = last.fullTranscript.indexOf("FIRST_SIENA_STOP.")
        val pos1 = last.fullTranscript.indexOf("SECOND_ASSISI_STOP.")
        val pos2 = last.fullTranscript.indexOf("THIRD_ROMAN_STOP.")
        assertTrue(pos0 in 0 until pos1 && pos1 < pos2, "Transcript must follow chunk_index order: ${last.fullTranscript}")
        assertEquals(3, drafts.get(userId, draftId).nextChunkIndex)
        assertEquals(90, last.totalDurationSeconds)
        assertEquals(last.fullTranscript, drafts.finalize(userId, draftId).transcript)
    }

    @Test
    fun `preserves encrypted audio on STT failure and retries cleanly while reserving quota`() {
        val draft = drafts.create(userId, CreateStoryDraftRequestDto(optedIn = true))
        val draftId = UUID.fromString(draft.id)
        val failMarker = "FAIL_ONCE_MARKER:SYNTH_RETRY_AUDIO_OK"

        assertFailsWith<io.tripventory.common.ServiceUnavailableException> {
            drafts.uploadChunk(
                userId, draftId,
                UploadStoryAudioChunkRequestDto(
                    chunkIndex = 0, idempotencyKey = "retry-0", mimeType = "audio/webm",
                    audioBase64 = Base64.getEncoder().encodeToString(failMarker.toByteArray()),
                    durationSeconds = 45
                )
            )
        }

        // Failed chunk MUST remain FAILED with encrypted_audio preserved for retry!
        val failedState = drafts.get(userId, draftId)
        assertEquals(listOf(0), failedState.failedChunkIndices)
        assertEquals(1, failedState.failedChunksCount)
        assertEquals(1, failedState.nextChunkIndex)
        assertFailsWith<io.tripventory.common.ConflictException> {
            drafts.updateTranscript(userId, draftId, "Do not overwrite unresolved speech.")
        }
        val retainedAudio = jdbc.queryForObject(
            "SELECT encrypted_audio IS NOT NULL FROM story_draft_chunk WHERE draft_id = ? AND chunk_index = 0",
            Boolean::class.java, draftId
        )
        assertEquals(true, retainedAudio)
        val quotaBeforeRetry = jdbc.queryForObject(
            "SELECT used_seconds FROM story_audio_quota_user_daily WHERE user_id = ?",
            Int::class.java, userId
        ) ?: 0

        assertFailsWith<io.tripventory.common.ConflictException> { drafts.finalize(userId, draftId) }
        assertFailsWith<io.tripventory.common.ConflictException> { drafts.parseDraft(userId, draftId) }

        // Retry succeeds, NULLs encrypted audio, and reserves audio quota seconds for the retry STT call.
        val retried = drafts.retryChunk(userId, draftId, 0)
        assertEquals("COMPLETED", retried.status)
        assertTrue(retried.audioDeleted)
        assertTrue(retried.fullTranscript.contains("SYNTH_RETRY_AUDIO_OK"))
        val audioAfterRetry = jdbc.queryForObject(
            "SELECT encrypted_audio IS NULL FROM story_draft_chunk WHERE draft_id = ? AND chunk_index = 0",
            Boolean::class.java, draftId
        )
        assertEquals(true, audioAfterRetry)
        val quotaAfterRetry = jdbc.queryForObject(
            "SELECT used_seconds FROM story_audio_quota_user_daily WHERE user_id = ?",
            Int::class.java, userId
        )
        assertEquals(quotaBeforeRetry + 45, quotaAfterRetry)
    }

    @Test
    fun `rejects non-positive durationSeconds, caps retries at MAX_CHUNK_RETRIES, and enables scheduling`() {
        assertTrue(
            TripventoryApplication::class.java.isAnnotationPresent(org.springframework.scheduling.annotation.EnableScheduling::class.java),
            "TripventoryApplication must declare @EnableScheduling so purgeExpired runs"
        )
        val purgeMethod = StoryDraftService::class.java.getMethod("purgeExpired")
        assertTrue(
            purgeMethod.isAnnotationPresent(org.springframework.scheduling.annotation.Scheduled::class.java),
            "StoryDraftService.purgeExpired must declare @Scheduled"
        )

        val draft = drafts.create(userId, CreateStoryDraftRequestDto(optedIn = true))
        val draftId = UUID.fromString(draft.id)
        for (badDuration in listOf(0, -10)) {
            assertFailsWith<IllegalArgumentException> {
                drafts.uploadChunk(
                    userId, draftId,
                    UploadStoryAudioChunkRequestDto(
                        chunkIndex = 0, idempotencyKey = "zero-$badDuration", mimeType = "audio/webm",
                        audioBase64 = Base64.getEncoder().encodeToString("ZERO_SEC".toByteArray()),
                        durationSeconds = badDuration
                    )
                )
            }
        }

        // Seed a FAILED chunk already at MAX_CHUNK_RETRIES and verify further retries are rejected with 429.
        val req = UploadStoryAudioChunkRequestDto(
            chunkIndex = 0, idempotencyKey = "cap-0", mimeType = "audio/webm",
            audioBase64 = Base64.getEncoder().encodeToString("FAIL_ONCE_MARKER:CAP_TEST".toByteArray()),
            durationSeconds = 10
        )
        assertFailsWith<io.tripventory.common.ServiceUnavailableException> {
            drafts.uploadChunk(userId, draftId, req)
        }
        jdbc.update(
            "UPDATE story_draft_chunk SET retry_count = ? WHERE draft_id = ? AND chunk_index = 0",
            StoryDraftService.MAX_CHUNK_RETRIES, draftId
        )
        assertFailsWith<io.tripventory.backend.abuse.TooManyRequestsException> {
            drafts.retryChunk(userId, draftId, 0)
        }
        assertFailsWith<io.tripventory.backend.abuse.TooManyRequestsException> {
            drafts.uploadChunk(userId, draftId, req)
        }
    }

    @Test
    fun `rejects finalize while chunk is PENDING and handles long-form 30-minute session`() {
        val draft = drafts.create(userId, CreateStoryDraftRequestDto(optedIn = true))
        val draftId = UUID.fromString(draft.id)

        // Insert a synthetic PENDING chunk and assert finalize refuses with ConflictException.
        jdbc.update(
            """INSERT INTO story_draft_chunk(id, draft_id, user_id, chunk_index, idempotency_key, mime_type, duration_seconds, status)
               VALUES (?, ?, ?, 99, 'pending-99', 'audio/webm', 30, 'PENDING')""".trimIndent(),
            UUID.randomUUID(), draftId, userId
        )
        assertFailsWith<io.tripventory.common.ConflictException> {
            drafts.finalize(userId, draftId)
        }
        jdbc.update("DELETE FROM story_draft_chunk WHERE draft_id = ? AND chunk_index = 99", draftId)

        // Simulate a 30-minute recording session (60 chunks x 30s = 1,800s).
        for (i in 0 until 60) {
            val seg = "Part $i visiting town $i."
            drafts.uploadChunk(
                userId, draftId,
                UploadStoryAudioChunkRequestDto(
                    chunkIndex = i, idempotencyKey = "long-$i", mimeType = "audio/webm",
                    audioBase64 = Base64.getEncoder().encodeToString(seg.toByteArray()),
                    durationSeconds = 30
                )
            )
        }
        val finalized = drafts.finalize(userId, draftId)
        assertEquals("EDITING", finalized.status)
        assertEquals(1800, finalized.totalDurationSeconds)
        assertEquals(60, finalized.completedChunksCount)
        assertEquals(60, finalized.nextChunkIndex)
        assertEquals(0, finalized.pendingChunksCount)
        assertEquals(
            0,
            jdbc.queryForObject("SELECT count(*) FROM ai_parse_user_daily WHERE user_id = ?", Int::class.java, userId)
        )
    }

    @Test
    fun `discarding draft before completion prevents mutation and returns NotFoundException`() {
        val draft = drafts.create(userId, CreateStoryDraftRequestDto(optedIn = true))
        val draftId = UUID.fromString(draft.id)
        drafts.deleteForUser(userId, draftId)
        assertFailsWith<NotFoundException> {
            drafts.uploadChunk(
                userId, draftId,
                UploadStoryAudioChunkRequestDto(
                    chunkIndex = 0, idempotencyKey = "stale-0", mimeType = "audio/webm",
                    audioBase64 = Base64.getEncoder().encodeToString("STALE".toByteArray()),
                    durationSeconds = 10
                )
            )
        }
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM story_draft WHERE id = ?", Int::class.java, draftId))
    }

    @Test
    fun `content sha256 mismatch on same idempotency key throws 409 conflict`() {
        val draft = drafts.create(userId, CreateStoryDraftRequestDto(optedIn = true))
        val draftId = UUID.fromString(draft.id)
        val firstAudio = Base64.getEncoder().encodeToString("AUDIO_ONE".toByteArray())
        val differentAudio = Base64.getEncoder().encodeToString("AUDIO_TWO".toByteArray())

        drafts.uploadChunk(
            userId, draftId,
            UploadStoryAudioChunkRequestDto(
                chunkIndex = 0, idempotencyKey = "idem-sha", mimeType = "audio/webm",
                audioBase64 = firstAudio, durationSeconds = 10
            )
        )
        assertFailsWith<io.tripventory.common.ConflictException> {
            drafts.uploadChunk(
                userId, draftId,
                UploadStoryAudioChunkRequestDto(
                    chunkIndex = 0, idempotencyKey = "idem-sha", mimeType = "audio/webm",
                    audioBase64 = differentAudio, durationSeconds = 10
                )
            )
        }
    }

    @Test
    fun `chunk replay binds both identities and immutable transcription metadata`() {
        val draftId = UUID.fromString(drafts.create(userId, CreateStoryDraftRequestDto(optedIn = true)).id)
        val request = UploadStoryAudioChunkRequestDto(
            chunkIndex = 0, idempotencyKey = "stable-key", mimeType = "audio/webm",
            audioBase64 = Base64.getEncoder().encodeToString("SYNTH_AUDIO".toByteArray()),
            durationSeconds = 10, overlapMs = 100, languageHint = "en"
        )
        drafts.uploadChunk(userId, draftId, request)
        listOf(request.copy(chunkIndex = 1), request.copy(idempotencyKey = "different-key"),
            request.copy(durationSeconds = 11), request.copy(mimeType = "audio/wav"),
            request.copy(overlapMs = 101), request.copy(languageHint = "pl")).forEach { changed ->
            assertFailsWith<io.tripventory.common.ConflictException> { drafts.uploadChunk(userId, draftId, changed) }
        }
        assertTrue(drafts.uploadChunk(userId, draftId, request).replayed)
        assertEquals(1, drafts.get(userId, draftId).completedChunksCount)
    }

    @Test
    fun `late stale attempts cannot overwrite a successful retry`() {
        for (failOld in listOf(false, true)) {
            val draftId = UUID.fromString(drafts.create(userId, CreateStoryDraftRequestDto(optedIn = true)).id)
            val marker = "SYNTH_RACE_${UUID.randomUUID()}"
            val race = RetryRace(failOld)
            retryRaces[marker] = race
            val executor = java.util.concurrent.Executors.newSingleThreadExecutor()
            try {
                val old = executor.submit<Throwable?> {
                    runCatching {
                        drafts.uploadChunk(userId, draftId, UploadStoryAudioChunkRequestDto(
                            0, "race-key", "audio/webm", Base64.getEncoder().encodeToString(marker.toByteArray()),
                            durationSeconds = 10
                        ))
                    }.exceptionOrNull()
                }
                assertTrue(race.started.await(10, java.util.concurrent.TimeUnit.SECONDS))
                jdbc.update("UPDATE story_draft_chunk SET updated_at = ? WHERE draft_id = ? AND chunk_index = 0",
                    Timestamp.from(Instant.now().minusSeconds(600)), draftId)
                assertEquals("RECOVERED", drafts.retryChunk(userId, draftId, 0).fullTranscript)
                race.release.countDown()
                assertTrue(old.get(10, java.util.concurrent.TimeUnit.SECONDS) != null)
                val final = drafts.get(userId, draftId)
                assertEquals("RECOVERED", final.transcript)
                assertEquals(1, final.completedChunksCount)
                assertEquals(0, final.failedChunksCount)
                assertEquals(0, final.pendingChunksCount)
            } finally {
                race.release.countDown()
                executor.shutdownNow()
                retryRaces.remove(marker)
            }
        }
    }

    @Test
    fun `expectedRowVersion enforces optimistic concurrency and allows intentional clear to empty string`() {
        val draft = drafts.create(userId, CreateStoryDraftRequestDto(transcript = "Initial story", optedIn = true))
        val draftId = UUID.fromString(draft.id)

        val cleared = drafts.updateTranscript(userId, draftId, transcript = "", expectedRowVersion = draft.rowVersion)
        assertEquals("", cleared.transcript)
        assertEquals(draft.rowVersion + 1, cleared.rowVersion)

        assertFailsWith<io.tripventory.common.ConflictException> {
            drafts.updateTranscript(userId, draftId, transcript = "stale overwrite", expectedRowVersion = draft.rowVersion)
        }
    }

    @Test
    fun `stale pending chunk is flagged and blocks parse unless allowPartial is explicitly true`() {
        val draft = drafts.create(userId, CreateStoryDraftRequestDto(optedIn = true))
        val draftId = UUID.fromString(draft.id)
        drafts.uploadChunk(
            userId, draftId,
            UploadStoryAudioChunkRequestDto(
                chunkIndex = 0, idempotencyKey = "ok-0", mimeType = "audio/webm",
                audioBase64 = Base64.getEncoder().encodeToString("First chunk".toByteArray()),
                durationSeconds = 10
            )
        )
        // Simulate an orphaned PENDING chunk older than 5 minutes.
        val staleTs = Timestamp.from(Instant.now().minusSeconds(600))
        jdbc.update(
            """INSERT INTO story_draft_chunk(id, draft_id, user_id, chunk_index, idempotency_key, mime_type, duration_seconds, status, created_at, updated_at)
               VALUES (?, ?, ?, 1, 'stale-pending-1', 'audio/webm', 10, 'PENDING', ?, ?)""".trimIndent(),
            UUID.randomUUID(), draftId, userId, staleTs, staleTs
        )

        val snapshot = drafts.get(userId, draftId)
        assertEquals(1, snapshot.stalePendingChunksCount)

        assertFailsWith<io.tripventory.common.ConflictException> {
            drafts.assertReadyForParse(userId, draftId, allowPartial = false)
        }
        val warnings = drafts.assertReadyForParse(userId, draftId, allowPartial = true)
        assertTrue(warnings.isNotEmpty())

        val partialFinalized = drafts.finalize(userId, draftId, allowPartial = true)
        assertEquals("EDITING", partialFinalized.status)
    }

    companion object {
        private val retryRaces = java.util.concurrent.ConcurrentHashMap<String, RetryRace>()

        @JvmStatic
        @DynamicPropertySource
        fun database(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_story_draft_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
