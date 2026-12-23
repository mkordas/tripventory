package io.tripventory.story.application

import io.tripventory.common.ConflictException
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
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate
import java.sql.Timestamp
import java.time.Clock
import java.time.Duration
import java.util.Base64
import java.util.UUID

/**
 * Temporary encrypted Travel Story drafts (OD-61, §7, §12).
 *
 * - Strictly account-scoped (cross-account access returns 404).
 * - Audio bytes and transcripts are encrypted at rest via AES-256-GCM ([StoryDraftCipher]).
 * - Audio bytes are **NULLed immediately** once the segment transcript is safely stored, and
 *   **preserved encrypted** when transcription fails so the user can retry without losing speech.
 * - Transcripts are rebuilt deterministically by stitching `COMPLETED` chunks ordered by
 *   `chunk_index ASC` so out-of-order STT completion never scrambles narrative order.
 * - `next_chunk_index` is persisted so resumed recording sessions never reset sequence numbers.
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
    private val txManager: PlatformTransactionManager,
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
            """INSERT INTO story_draft(id, user_id, status, encrypted_transcript, encrypted_text_base, total_duration_seconds, next_chunk_index, created_at, updated_at, expires_at)
               VALUES (?, ?, 'RECORDING', ?, ?, 0, 0, ?, ?, ?)""".trimIndent(),
            id, userId, encTranscript, encTranscript, Timestamp.from(now), Timestamp.from(now), Timestamp.from(expiresAt)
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
    fun get(userId: UUID, draftId: UUID): StoryDraftDto {
        val now = Timestamp.from(clock.instant())
        val base = jdbc.query(
            """SELECT d.id, d.status, d.encrypted_transcript, d.total_duration_seconds, d.next_chunk_index,
                      d.created_at, d.updated_at, d.expires_at
                 FROM story_draft d
                WHERE d.user_id = ? AND d.id = ? AND d.expires_at > ?""".trimIndent(),
            { rs, _ ->
                DraftHeader(
                    id = rs.getObject("id", UUID::class.java),
                    status = rs.getString("status"),
                    transcript = cipher.decryptText(rs.getBytes("encrypted_transcript")),
                    totalDurationSeconds = rs.getInt("total_duration_seconds"),
                    nextChunkIndex = rs.getInt("next_chunk_index"),
                    createdAt = rs.getTimestamp("created_at").toInstant().toString(),
                    expiresAt = rs.getTimestamp("expires_at").toInstant().toString(),
                    updatedAt = rs.getTimestamp("updated_at").toInstant().toString()
                )
            }, userId, draftId, now
        ).firstOrNull() ?: throw NotFoundException("Story draft was not found")

        val counts = loadChunkStats(userId, draftId)
        return StoryDraftDto(
            id = base.id.toString(),
            status = base.status,
            transcript = base.transcript,
            totalDurationSeconds = base.totalDurationSeconds,
            chunkCount = counts.total,
            nextChunkIndex = maxOf(base.nextChunkIndex, counts.nextIndex),
            pendingChunksCount = counts.pending,
            completedChunksCount = counts.completed,
            failedChunksCount = counts.failedIndices.size,
            failedChunkIndices = counts.failedIndices,
            createdAt = base.createdAt,
            expiresAt = base.expiresAt,
            updatedAt = base.updatedAt
        )
    }

    @Transactional
    fun updateTranscript(userId: UUID, draftId: UUID, transcript: String): StoryDraftDto {
        require(transcript.length <= MAX_TRANSCRIPT_CHARS) { "Draft transcript is too long" }
        val now = Timestamp.from(clock.instant())
        val nextIndex = jdbc.query(
            "SELECT next_chunk_index FROM story_draft WHERE user_id = ? AND id = ? AND expires_at > ? FOR UPDATE",
            { rs, _ -> rs.getInt(1) }, userId, draftId, now
        ).firstOrNull() ?: throw NotFoundException("Story draft was not found")
        val stats = loadChunkStats(userId, draftId)
        if (stats.pending > 0 || stats.failedIndices.isNotEmpty() || stats.completed != nextIndex) {
            throw ConflictException("Resolve unsynced audio segments before editing the transcript.")
        }
        // The user's text is authoritative. Earlier chunks remain available for idempotent
        // replay and duration accounting, but must never regenerate text the user removed.
        val encrypted = if (transcript.isEmpty()) null else cipher.encryptText(transcript)
        jdbc.update(
            """UPDATE story_draft
                  SET encrypted_transcript = ?, encrypted_text_base = ?, text_base_next_chunk_index = ?,
                      status = 'EDITING', updated_at = ?
                WHERE user_id = ? AND id = ?""".trimIndent(),
            encrypted, encrypted, nextIndex, now, userId, draftId
        )
        return get(userId, draftId)
    }

    /**
     * Uploads one audio chunk idempotently:
     * 1. TX 1 stores encrypted audio with `status = 'PENDING'` and advances `next_chunk_index`.
     * 2. External STT runs outside any DB transaction or lock.
     * 3. On failure (including unexpected runtime error), marks `status = 'FAILED'` and **keeps `encrypted_audio`** for retry.
     * 4. On success, marks `status = 'COMPLETED'`, **NULLs `encrypted_audio`**, and deterministically rebuilds
     *    the draft transcript by stitching all `COMPLETED` chunks ordered by `chunk_index ASC`.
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

        val tx = TransactionTemplate(txManager)
        val prep = tx.execute {
            val now = Timestamp.from(clock.instant())
            val draftRow = jdbc.query(
                "SELECT encrypted_transcript, total_duration_seconds, next_chunk_index FROM story_draft WHERE user_id = ? AND id = ? AND expires_at > ? FOR UPDATE",
                { rs, _ -> Triple(rs.getBytes(1), rs.getInt(2), rs.getInt(3)) },
                userId, draftId, now
            ).firstOrNull() ?: throw NotFoundException("Story draft was not found")

            val existing = jdbc.query(
                """SELECT id, chunk_index, status, encrypted_segment_transcript, encrypted_audio, retry_count
                     FROM story_draft_chunk
                    WHERE draft_id = ? AND user_id = ? AND (idempotency_key = ? OR chunk_index = ?)
                    LIMIT 1""".trimIndent(),
                { rs, _ ->
                    ExistingChunk(
                        id = rs.getObject("id", UUID::class.java),
                        chunkIndex = rs.getInt("chunk_index"),
                        status = rs.getString("status"),
                        segmentTranscript = rs.getBytes("encrypted_segment_transcript"),
                        encryptedAudio = rs.getBytes("encrypted_audio"),
                        retryCount = rs.getInt("retry_count")
                    )
                },
                draftId, userId, request.idempotencyKey, request.chunkIndex
            ).firstOrNull()

            if (existing != null) {
                when (existing.status) {
                    "COMPLETED" -> {
                        val stats = loadChunkStats(userId, draftId)
                        return@execute ChunkPrep.Replay(
                            UploadStoryAudioChunkResponseDto(
                                draftId = draftId.toString(),
                                chunkIndex = existing.chunkIndex,
                                segmentTranscript = cipher.decryptText(existing.segmentTranscript),
                                fullTranscript = cipher.decryptText(draftRow.first),
                                totalDurationSeconds = draftRow.second,
                                audioDeleted = true,
                                replayed = true,
                                status = "COMPLETED",
                                nextChunkIndex = maxOf(draftRow.third, stats.nextIndex),
                                pendingChunksCount = stats.pending,
                                failedChunksCount = stats.failedIndices.size
                            )
                        )
                    }
                    "PENDING" -> throw ConflictException("Audio segment ${existing.chunkIndex + 1} is still transcribing")
                    "FAILED" -> {
                        val transcriber = transcriberProvider.getIfAvailable()
                            ?: throw ServiceUnavailableException("Voice transcription is not enabled right now. Your draft is safe; you can paste or type instead.")
                        val encAudio = existing.encryptedAudio ?: cipher.encryptBytes(audioBytes)
                        jdbc.update(
                            """UPDATE story_draft_chunk
                                  SET status = 'PENDING', encrypted_audio = ?, last_error = NULL,
                                      retry_count = retry_count + 1, language_hint = COALESCE(?, language_hint)
                                WHERE id = ? AND user_id = ?""".trimIndent(),
                            encAudio, request.languageHint?.take(32), existing.id, userId
                        )
                        jdbc.update(
                            "UPDATE story_draft SET next_chunk_index = GREATEST(next_chunk_index, ?), updated_at = ? WHERE id = ? AND user_id = ?",
                            request.chunkIndex + 1, now, draftId, userId
                        )
                        return@execute ChunkPrep.Run(existing.id, request.chunkIndex, mime, audioBytes, request.languageHint, transcriber)
                    }
                }
            }

            val transcriber = transcriberProvider.getIfAvailable()
                ?: throw ServiceUnavailableException("Voice transcription is not enabled right now. Your draft is safe; you can paste or type instead.")
            quota.reserveSeconds(userId, request.durationSeconds)

            val chunkId = UUID.randomUUID()
            jdbc.update(
                """INSERT INTO story_draft_chunk(
                     id, draft_id, user_id, chunk_index, idempotency_key, mime_type, duration_seconds,
                     overlap_ms, status, encrypted_audio, language_hint, created_at)
                   VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'PENDING', ?, ?, ?)""".trimIndent(),
                chunkId, draftId, userId, request.chunkIndex, request.idempotencyKey, mime,
                request.durationSeconds, request.overlapMs.coerceAtLeast(0), cipher.encryptBytes(audioBytes),
                request.languageHint?.take(32), now
            )
            jdbc.update(
                "UPDATE story_draft SET next_chunk_index = GREATEST(next_chunk_index, ?), updated_at = ? WHERE id = ? AND user_id = ?",
                request.chunkIndex + 1, now, draftId, userId
            )
            ChunkPrep.Run(chunkId, request.chunkIndex, mime, audioBytes, request.languageHint, transcriber)
        } ?: error("Unexpected transaction failure")

        return when (prep) {
            is ChunkPrep.Replay -> prep.response
            is ChunkPrep.Run -> executeAndCompleteChunk(tx, userId, draftId, prep)
        }
    }

    /** Retries transcription of a `FAILED` chunk using its preserved encrypted audio bytes (no extra quota charge). */
    fun retryChunk(userId: UUID, draftId: UUID, chunkIndex: Int): UploadStoryAudioChunkResponseDto {
        val tx = TransactionTemplate(txManager)
        val prep = tx.execute {
            val now = Timestamp.from(clock.instant())
            val exists = jdbc.query(
                "SELECT 1 FROM story_draft WHERE user_id = ? AND id = ? AND expires_at > ? FOR UPDATE",
                { rs, _ -> rs.getInt(1) }, userId, draftId, now
            ).firstOrNull() ?: throw NotFoundException("Story draft was not found")
            check(exists == 1)

            val row = jdbc.query(
                """SELECT id, mime_type, status, encrypted_audio, encrypted_segment_transcript, language_hint
                     FROM story_draft_chunk
                    WHERE draft_id = ? AND user_id = ? AND chunk_index = ?
                    LIMIT 1""".trimIndent(),
                { rs, _ ->
                    RetryRow(
                        id = rs.getObject("id", UUID::class.java),
                        mimeType = rs.getString("mime_type"),
                        status = rs.getString("status"),
                        encryptedAudio = rs.getBytes("encrypted_audio"),
                        segmentTranscript = rs.getBytes("encrypted_segment_transcript"),
                        languageHint = rs.getString("language_hint")
                    )
                }, draftId, userId, chunkIndex
            ).firstOrNull() ?: throw NotFoundException("Audio segment was not found")

            when (row.status) {
                "COMPLETED" -> {
                    val draft = get(userId, draftId)
                    return@execute ChunkPrep.Replay(
                        UploadStoryAudioChunkResponseDto(
                            draftId = draftId.toString(),
                            chunkIndex = chunkIndex,
                            segmentTranscript = cipher.decryptText(row.segmentTranscript),
                            fullTranscript = draft.transcript,
                            totalDurationSeconds = draft.totalDurationSeconds,
                            audioDeleted = true,
                            replayed = true,
                            status = "COMPLETED",
                            nextChunkIndex = draft.nextChunkIndex,
                            pendingChunksCount = draft.pendingChunksCount,
                            failedChunksCount = draft.failedChunksCount
                        )
                    )
                }
                "PENDING" -> throw ConflictException("Audio segment ${chunkIndex + 1} is already transcribing")
                else -> Unit
            }

            val encryptedAudio = row.encryptedAudio
                ?: throw ConflictException("Audio segment ${chunkIndex + 1} is no longer available for retry")
            val audioBytes = cipher.decryptBytes(encryptedAudio)
            val transcriber = transcriberProvider.getIfAvailable()
                ?: throw ServiceUnavailableException("Voice transcription is not enabled right now. Your audio segment is saved to retry later.")
            jdbc.update(
                "UPDATE story_draft_chunk SET status = 'PENDING', last_error = NULL, retry_count = retry_count + 1 WHERE id = ? AND user_id = ?",
                row.id, userId
            )
            ChunkPrep.Run(row.id, chunkIndex, row.mimeType, audioBytes, row.languageHint, transcriber)
        } ?: error("Unexpected transaction failure")

        return when (prep) {
            is ChunkPrep.Replay -> prep.response
            is ChunkPrep.Run -> executeAndCompleteChunk(tx, userId, draftId, prep)
        }
    }

    /**
     * Marks a recording session ready to edit/reconstruct only when every known chunk is complete.
     * Deterministically rebuilds the transcript in `chunk_index ASC` order when chunks exist.
     */
    @Transactional
    fun finalize(userId: UUID, draftId: UUID): StoryDraftDto {
        val now = Timestamp.from(clock.instant())
        val exists = jdbc.query(
            "SELECT 1 FROM story_draft WHERE user_id = ? AND id = ? AND expires_at > ? FOR UPDATE",
            { rs, _ -> rs.getInt(1) }, userId, draftId, now
        ).firstOrNull() ?: throw NotFoundException("Story draft was not found")
        check(exists == 1)

        val stats = loadChunkStats(userId, draftId)
        if (stats.pending > 0) {
            throw ConflictException("Still transcribing ${stats.pending} audio segment(s). Wait a moment before finishing.")
        }
        if (stats.failedIndices.isNotEmpty() || stats.completed != stats.nextIndex) {
            throw ConflictException("Resolve unsynced audio segments before finishing.")
        }
        if (stats.completed > 0) {
            val (stitched, totalSecs) = rebuildOrderedTranscript(userId, draftId)
            jdbc.update(
                """UPDATE story_draft
                      SET encrypted_transcript = ?, total_duration_seconds = ?, status = 'EDITING', updated_at = ?
                    WHERE id = ? AND user_id = ?""".trimIndent(),
                if (stitched.isEmpty()) null else cipher.encryptText(stitched),
                totalSecs, now, draftId, userId
            )
        } else {
            jdbc.update(
                "UPDATE story_draft SET status = 'EDITING', updated_at = ? WHERE id = ? AND user_id = ?",
                now, draftId, userId
            )
        }
        return get(userId, draftId)
    }

    fun parseDraft(userId: UUID, draftId: UUID, hemisphereHint: String? = null): StoryReconstructionDto {
        val draft = get(userId, draftId)
        if (draft.pendingChunksCount > 0) {
            throw ConflictException("Still transcribing ${draft.pendingChunksCount} audio segment(s). Wait before reconstructing.")
        }
        if (draft.failedChunksCount > 0 || draft.completedChunksCount != draft.nextChunkIndex) {
            throw ConflictException("Resolve unsynced audio segments before reconstructing.")
        }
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

    private fun executeAndCompleteChunk(
        tx: TransactionTemplate,
        userId: UUID,
        draftId: UUID,
        run: ChunkPrep.Run
    ): UploadStoryAudioChunkResponseDto {
        // External HTTP STT call intentionally runs OUTSIDE any DB transaction or row lock.
        val result = try {
            run.transcriber.transcribe(TranscriptionRequest(run.mimeType, run.audioBytes, run.languageHint))
        } catch (error: Exception) {
            val safeError = when (error) {
                is SpeechTranscriptionException -> (error.message ?: "Transcription unavailable").take(240)
                else -> "Transcription failed temporarily; tap retry"
            }
            // Preserve encrypted_audio in DB on failure so retry never loses speech!
            // If the draft was already discarded while STT was running, update touches 0 rows safely.
            tx.executeWithoutResult {
                jdbc.update(
                    "UPDATE story_draft_chunk SET status = 'FAILED', last_error = ? WHERE id = ? AND user_id = ?",
                    safeError, run.chunkId, userId
                )
            }
            if (error is SpeechTranscriptionException) {
                throw ServiceUnavailableException(safeError)
            }
            throw ServiceUnavailableException("Speech transcription failed temporarily. Your audio segment is saved to retry.")
        }

        // TX 2 (short): lock draft (404 if discarded), mark COMPLETED, NULL encrypted_audio (OD-61),
        // and deterministically rebuild transcript in chunk_index ASC order.
        return tx.execute {
            val draftExists = jdbc.query(
                "SELECT next_chunk_index FROM story_draft WHERE user_id = ? AND id = ? AND expires_at > ? FOR UPDATE",
                { rs, _ -> rs.getInt(1) }, userId, draftId, Timestamp.from(clock.instant())
            ).firstOrNull() ?: throw NotFoundException("Story draft was not found")

            val completedAt = Timestamp.from(clock.instant())
            jdbc.update(
                """UPDATE story_draft_chunk
                      SET status = 'COMPLETED',
                          encrypted_audio = NULL,
                          encrypted_segment_transcript = ?,
                          audio_deleted_at = ?,
                          last_error = NULL
                    WHERE id = ? AND user_id = ?""".trimIndent(),
                cipher.encryptText(result.transcript), completedAt, run.chunkId, userId
            )
            val (stitched, totalDuration) = rebuildOrderedTranscript(userId, draftId)
            val stats = loadChunkStats(userId, draftId)
            jdbc.update(
                """UPDATE story_draft
                      SET encrypted_transcript = ?, total_duration_seconds = ?, updated_at = ?
                    WHERE id = ? AND user_id = ?""".trimIndent(),
                if (stitched.isEmpty()) null else cipher.encryptText(stitched),
                totalDuration, completedAt, draftId, userId
            )
            UploadStoryAudioChunkResponseDto(
                draftId = draftId.toString(),
                chunkIndex = run.chunkIndex,
                segmentTranscript = result.transcript,
                fullTranscript = stitched,
                totalDurationSeconds = totalDuration,
                audioDeleted = true,
                replayed = false,
                status = "COMPLETED",
                nextChunkIndex = maxOf(draftExists, stats.nextIndex),
                pendingChunksCount = stats.pending,
                failedChunksCount = stats.failedIndices.size
            )
        } ?: error("Unexpected transaction failure")
    }

    private fun rebuildOrderedTranscript(userId: UUID, draftId: UUID): Pair<String, Int> {
        val (textBase, baseNextIndex) = jdbc.query(
            "SELECT encrypted_text_base, text_base_next_chunk_index FROM story_draft WHERE id = ? AND user_id = ?",
            { rs, _ -> cipher.decryptText(rs.getBytes(1)) to rs.getInt(2) }, draftId, userId
        ).firstOrNull() ?: throw NotFoundException("Story draft was not found")
        val rows = jdbc.query(
            """SELECT chunk_index, duration_seconds, encrypted_segment_transcript
                 FROM story_draft_chunk
                WHERE draft_id = ? AND user_id = ? AND status = 'COMPLETED'
                ORDER BY chunk_index ASC""".trimIndent(),
            { rs, _ ->
                Triple(rs.getInt("chunk_index"), rs.getInt("duration_seconds"), cipher.decryptText(rs.getBytes("encrypted_segment_transcript")))
            },
            draftId, userId
        )
        val totalDuration = rows.sumOf { it.second }
        val newSpeech = rows.filter { it.first >= baseNextIndex }
            .fold("") { acc, (_, _, segment) -> TranscriptStitcher.stitch(acc, segment) }
        // A newly recorded passage does not overlap a manually edited text base.
        val stitched = when {
            newSpeech.isBlank() -> textBase
            textBase.isBlank() -> newSpeech
            else -> textBase + "\n" + newSpeech
        }
        return stitched to totalDuration
    }

    private fun loadChunkStats(userId: UUID, draftId: UUID): ChunkStats {
        val rows = jdbc.query(
            "SELECT chunk_index, status FROM story_draft_chunk WHERE draft_id = ? AND user_id = ? ORDER BY chunk_index ASC",
            { rs, _ -> rs.getInt(1) to rs.getString(2) }, draftId, userId
        )
        val pending = rows.count { it.second == "PENDING" }
        val completed = rows.count { it.second == "COMPLETED" }
        val failed = rows.filter { it.second == "FAILED" }.map { it.first }
        val nextIndex = (rows.maxOfOrNull { it.first } ?: -1) + 1
        return ChunkStats(rows.size, pending, completed, failed, nextIndex)
    }

    private data class DraftHeader(
        val id: UUID,
        val status: String,
        val transcript: String,
        val totalDurationSeconds: Int,
        val nextChunkIndex: Int,
        val createdAt: String,
        val expiresAt: String,
        val updatedAt: String
    )

    private data class ExistingChunk(
        val id: UUID,
        val chunkIndex: Int,
        val status: String,
        val segmentTranscript: ByteArray?,
        val encryptedAudio: ByteArray?,
        val retryCount: Int
    )

    private data class RetryRow(
        val id: UUID,
        val mimeType: String,
        val status: String,
        val encryptedAudio: ByteArray?,
        val segmentTranscript: ByteArray?,
        val languageHint: String?
    )

    private data class ChunkStats(
        val total: Int,
        val pending: Int,
        val completed: Int,
        val failedIndices: List<Int>,
        val nextIndex: Int
    )

    private sealed interface ChunkPrep {
        data class Replay(val response: UploadStoryAudioChunkResponseDto) : ChunkPrep
        data class Run(
            val chunkId: UUID,
            val chunkIndex: Int,
            val mimeType: String,
            val audioBytes: ByteArray,
            val languageHint: String?,
            val transcriber: SpeechTranscriber
        ) : ChunkPrep
    }

    companion object {
        val MAX_TTL: Duration = Duration.ofDays(7)
        const val MAX_TRANSCRIPT_CHARS = 100_000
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
