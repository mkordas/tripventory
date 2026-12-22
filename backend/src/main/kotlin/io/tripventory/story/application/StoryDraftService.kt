package io.tripventory.story.application

import io.tripventory.common.NotFoundException
import io.tripventory.common.ServiceUnavailableException
import io.tripventory.shared.api.CreateStoryDraftRequestDto
import io.tripventory.shared.api.StoryDraftDto
import io.tripventory.shared.api.StoryParseRequestDto
import io.tripventory.shared.api.StoryReconstructionDto
import io.tripventory.shared.api.UploadStoryAudioChunkRequestDto
import io.tripventory.shared.api.UploadStoryAudioChunkResponseDto
import io.tripventory.shared.domain.story.TranscriptStitcher
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.ObjectProvider
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.sql.Timestamp
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.Base64
import java.util.UUID

/**
 * Temporary encrypted Travel Story drafts (OD-61, §7, §12).
 *
 * - Strictly account-scoped (cross-account access returns 404).
 * - Audio bytes and transcripts are encrypted at rest via AES-256-GCM ([StoryDraftCipher]).
 * - Audio bytes are **NULLed immediately** once the segment transcript is safely stored.
 * - Maximum 7-day TTL enforced by DB constraint AND scheduled cleanup job.
 * - Deleted immediately on confirm ([deleteForUser]), discard, sign-out ([deleteAllForUser]), or account erasure.
 * - Zero audio, transcript, or personal content is ever logged.
 */
@Service
class StoryDraftService(
    private val jdbc: JdbcTemplate,
    private val cipher: StoryDraftCipher,
    private val transcriberProvider: ObjectProvider<SpeechTranscriber>,
    private val quota: StoryQuotaService,
    private val reconstruction: StoryReconstructionService,
    private val txManager: org.springframework.transaction.PlatformTransactionManager,
    private val clock: Clock = Clock.systemUTC()
) : StoryDraftCleanupPort {

    private val log = LoggerFactory.getLogger(StoryDraftService::class.java)

    @Transactional
    fun create(userId: UUID, request: CreateStoryDraftRequestDto): StoryDraftDto {
        require(request.optedIn) { "Creating a story draft requires your opt-in" }
        require(request.transcript.length <= MAX_TRANSCRIPT_CHARS) { "Draft transcript is too long" }
        val id = UUID.randomUUID()
        val now = clock.instant()
        val expiresAt = now.plus(MAX_TTL)
        val encTranscript = if (request.transcript.isEmpty()) null else cipher.encryptText(request.transcript)
        jdbc.update(
            """INSERT INTO story_draft(id, user_id, status, encrypted_transcript, total_duration_seconds, created_at, updated_at, expires_at)
               VALUES (?, ?, 'RECORDING', ?, 0, ?, ?, ?)""".trimIndent(),
            id, userId, encTranscript, Timestamp.from(now), Timestamp.from(now), Timestamp.from(expiresAt)
        )
        return get(userId, id)
    }

    @Transactional(readOnly = true)
    fun getActive(userId: UUID): StoryDraftDto? {
        val id = jdbc.query(
            """SELECT id FROM story_draft
                WHERE user_id = ? AND expires_at > ?
                ORDER BY updated_at DESC LIMIT 1""".trimIndent(),
            { rs, _ -> rs.getObject(1, UUID::class.java) }, userId, Timestamp.from(clock.instant())
        ).firstOrNull() ?: return null
        return get(userId, id)
    }

    @Transactional(readOnly = true)
    fun get(userId: UUID, draftId: UUID): StoryDraftDto = jdbc.query(
        """SELECT d.id, d.status, d.encrypted_transcript, d.total_duration_seconds, d.created_at, d.updated_at, d.expires_at,
                  (SELECT count(*) FROM story_draft_chunk c WHERE c.draft_id = d.id) AS chunk_count
             FROM story_draft d
            WHERE d.user_id = ? AND d.id = ? AND d.expires_at > ?""".trimIndent(),
        { rs, _ ->
            StoryDraftDto(
                id = rs.getObject("id", UUID::class.java).toString(),
                status = rs.getString("status"),
                transcript = cipher.decryptText(rs.getBytes("encrypted_transcript")),
                totalDurationSeconds = rs.getInt("total_duration_seconds"),
                chunkCount = rs.getInt("chunk_count"),
                createdAt = rs.getTimestamp("created_at").toInstant().toString(),
                expiresAt = rs.getTimestamp("expires_at").toInstant().toString(),
                updatedAt = rs.getTimestamp("updated_at").toInstant().toString()
            )
        }, userId, draftId, Timestamp.from(clock.instant())
    ).firstOrNull() ?: throw NotFoundException("Story draft was not found")

    @Transactional
    fun updateTranscript(userId: UUID, draftId: UUID, transcript: String): StoryDraftDto {
        require(transcript.length <= MAX_TRANSCRIPT_CHARS) { "Draft transcript is too long" }
        val updated = jdbc.update(
            """UPDATE story_draft SET encrypted_transcript = ?, status = 'EDITING', updated_at = ?
                WHERE user_id = ? AND id = ? AND expires_at > ?""".trimIndent(),
            if (transcript.isEmpty()) null else cipher.encryptText(transcript),
            Timestamp.from(clock.instant()), userId, draftId, Timestamp.from(clock.instant())
        )
        if (updated == 0) throw NotFoundException("Story draft was not found")
        return get(userId, draftId)
    }

    /**
     * Uploads one audio chunk idempotently:
     * 1. Stores encrypted audio bytes temporarily.
     * 2. Transcribes outside parse quota using dedicated audio-second quota.
     * 3. Stitches transcript with chunk-boundary overlap deduplication ([TranscriptStitcher]).
     * 4. **Immediately NULLs `encrypted_audio`** once the transcript is safely persisted!
     */
    fun uploadChunk(userId: UUID, draftId: UUID, request: UploadStoryAudioChunkRequestDto): UploadStoryAudioChunkResponseDto {
        require(request.chunkIndex >= 0) { "Chunk index must be non-negative" }
        require(request.durationSeconds in 0..MAX_CHUNK_SECONDS) { "Keep each audio chunk under ${MAX_CHUNK_SECONDS}s" }
        require(request.idempotencyKey.isNotBlank() && request.idempotencyKey.length <= 128) { "Invalid chunk idempotency key" }
        val mime = request.mimeType.substringBefore(';').trim().lowercase()
        require(mime in SUPPORTED_MIME_TYPES) { "Unsupported audio format" }
        require(request.audioBase64.length <= MAX_ENCODED_BASE64_LEN) { "Audio chunk is empty or too large" }

        val audioBytes = try {
            Base64.getDecoder().decode(request.audioBase64)
        } catch (e: IllegalArgumentException) {
            throw IllegalArgumentException("Audio chunk data is invalid")
        }
        require(audioBytes.isNotEmpty() && audioBytes.size <= MAX_CHUNK_BYTES) { "Audio chunk is empty or too large" }

        val tx = org.springframework.transaction.support.TransactionTemplate(txManager)
        // TX 1 (short): verify ownership, check idempotency replay, reserve quota, store encrypted audio temporarily.
        val prep = tx.execute {
            val draftRow = jdbc.query(
                "SELECT encrypted_transcript, total_duration_seconds FROM story_draft WHERE user_id = ? AND id = ? AND expires_at > ? FOR UPDATE",
                { rs, _ -> rs.getBytes(1) to rs.getInt(2) },
                userId, draftId, Timestamp.from(clock.instant())
            ).firstOrNull() ?: throw NotFoundException("Story draft was not found")

            val replay = jdbc.query(
                """SELECT chunk_index, encrypted_segment_transcript FROM story_draft_chunk
                    WHERE draft_id = ? AND user_id = ? AND (idempotency_key = ? OR chunk_index = ?)""".trimIndent(),
                { rs, _ -> rs.getInt(1) to rs.getBytes(2) },
                draftId, userId, request.idempotencyKey, request.chunkIndex
            ).firstOrNull()
            if (replay != null) {
                return@execute UploadStoryAudioChunkResponseDto(
                    draftId = draftId.toString(),
                    chunkIndex = replay.first,
                    segmentTranscript = cipher.decryptText(replay.second),
                    fullTranscript = cipher.decryptText(draftRow.first),
                    totalDurationSeconds = draftRow.second,
                    audioDeleted = true,
                    replayed = true
                ) to null
            }

            val transcriber = transcriberProvider.getIfAvailable()
                ?: throw ServiceUnavailableException("Voice transcription is not enabled right now. Your draft is safe; you can paste or type instead.")
            quota.reserveSeconds(userId, request.durationSeconds)

            val chunkId = UUID.randomUUID()
            val now = clock.instant()
            jdbc.update(
                """INSERT INTO story_draft_chunk(id, draft_id, user_id, chunk_index, idempotency_key, mime_type, duration_seconds, overlap_ms, encrypted_audio, created_at)
                   VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""".trimIndent(),
                chunkId, draftId, userId, request.chunkIndex, request.idempotencyKey, mime,
                request.durationSeconds, request.overlapMs.coerceAtLeast(0), cipher.encryptBytes(audioBytes), Timestamp.from(now)
            )
            null to (chunkId to transcriber)
        } ?: error("Unexpected transaction failure")

        prep.first?.let { return it }
        val (chunkId, transcriber) = prep.second!!

        // External HTTP STT call intentionally runs OUTSIDE any DB transaction or row lock.
        val result = try {
            transcriber.transcribe(TranscriptionRequest(mime, audioBytes, request.languageHint))
        } catch (error: SpeechTranscriptionException) {
            tx.executeWithoutResult {
                jdbc.update("DELETE FROM story_draft_chunk WHERE id = ? AND user_id = ?", chunkId, userId)
            }
            throw ServiceUnavailableException(error.message ?: "Speech transcription is unavailable right now")
        }

        // TX 2 (short): stitch transcript and immediately NULL encrypted_audio (OD-61).
        return tx.execute {
            val draftRow = jdbc.query(
                "SELECT encrypted_transcript, total_duration_seconds FROM story_draft WHERE user_id = ? AND id = ? FOR UPDATE",
                { rs, _ -> rs.getBytes(1) to rs.getInt(2) },
                userId, draftId
            ).firstOrNull() ?: throw NotFoundException("Story draft was not found")
            val currentTranscript = cipher.decryptText(draftRow.first)
            val stitched = TranscriptStitcher.stitch(currentTranscript, result.transcript)
            val nextDuration = draftRow.second + request.durationSeconds
            val deletedAt = clock.instant()
            jdbc.update(
                """UPDATE story_draft_chunk
                      SET encrypted_audio = NULL,
                          encrypted_segment_transcript = ?,
                          audio_deleted_at = ?
                    WHERE id = ? AND user_id = ?""".trimIndent(),
                cipher.encryptText(result.transcript), Timestamp.from(deletedAt), chunkId, userId
            )
            jdbc.update(
                """UPDATE story_draft
                      SET encrypted_transcript = ?, total_duration_seconds = ?, updated_at = ?
                    WHERE id = ? AND user_id = ?""".trimIndent(),
                cipher.encryptText(stitched), nextDuration, Timestamp.from(deletedAt), draftId, userId
            )
            UploadStoryAudioChunkResponseDto(
                draftId = draftId.toString(),
                chunkIndex = request.chunkIndex,
                segmentTranscript = result.transcript,
                fullTranscript = stitched,
                totalDurationSeconds = nextDuration,
                audioDeleted = true,
                replayed = false
            )
        } ?: error("Unexpected transaction failure")
    }

    fun parseDraft(userId: UUID, draftId: UUID, hemisphereHint: String? = null): StoryReconstructionDto {
        val draft = get(userId, draftId)
        require(draft.transcript.isNotBlank()) { "Record or write your story before reconstructing" }
        val result = reconstruction.parse(
            userId,
            StoryParseRequestDto(
                text = draft.transcript,
                optedIn = true,
                draftId = draftId.toString(),
                hemisphereHint = hemisphereHint
            )
        )
        jdbc.update(
            "UPDATE story_draft SET status = 'PARSED', updated_at = ? WHERE user_id = ? AND id = ?",
            Timestamp.from(clock.instant()), userId, draftId
        )
        return result
    }

    @Transactional
    override fun deleteForUser(userId: UUID, draftId: UUID) {
        jdbc.update("DELETE FROM story_draft WHERE user_id = ? AND id = ?", userId, draftId)
    }

    /** Called on sign-out and account erasure (OD-61). */
    @Transactional
    fun deleteAllForUser(userId: UUID): Int =
        jdbc.update("DELETE FROM story_draft WHERE user_id = ?", userId)

    /** Removes drafts whose 7-day TTL has elapsed. */
    @Scheduled(fixedDelayString = "PT1H")
    @Transactional
    fun purgeExpired(): Int {
        val count = jdbc.update("DELETE FROM story_draft WHERE expires_at <= ?", Timestamp.from(clock.instant()))
        if (count > 0) log.info("Purged {} expired story drafts", count)
        return count
    }

    companion object {
        val MAX_TTL: Duration = Duration.ofDays(7)
        const val MAX_TRANSCRIPT_CHARS = 50_000
        const val MAX_CHUNK_SECONDS = 120
        const val MAX_CHUNK_BYTES = 5 * 1024 * 1024
        const val MAX_ENCODED_BASE64_LEN = ((MAX_CHUNK_BYTES + 2) / 3) * 4
        val SUPPORTED_MIME_TYPES = setOf(
            "audio/wav", "audio/x-wav", "audio/mp3", "audio/mpeg",
            "audio/mp4", "audio/m4a", "audio/x-m4a", "audio/aac",
            "audio/ogg", "audio/webm", "audio/flac"
        )
    }
}
