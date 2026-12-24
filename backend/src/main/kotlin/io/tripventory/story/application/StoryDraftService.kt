package io.tripventory.story.application

import io.tripventory.backend.abuse.TokenBucketIpLimiter
import io.tripventory.backend.abuse.TooManyRequestsException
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
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.sql.Timestamp
import java.time.Clock
import java.time.Duration
import java.util.Base64
import java.util.UUID

/**
 * Temporary encrypted Travel Story drafts (OD-61, §5, §7, §12).
 *
 * - Strictly account-scoped (cross-account access returns 404).
 * - Audio bytes and transcripts are encrypted at rest via AES-256-GCM ([StoryDraftCipher]).
 * - Content-verified chunk idempotency via `content_sha256` (reusing a key/index with different bytes throws 409).
 * - Orphaned `PENDING` chunks older than [STALE_PENDING_THRESHOLD] are flagged and recoverable on retry/re-upload.
 * - `row_version` optimistic concurrency prevents silent overwrites across tabs/devices and permits intentional clearing.
 * - `finalize` and `parse` fail closed unless all chunks are complete, OR the user explicitly passes `allowPartial = true`.
 * - Audio bytes are **NULLed immediately** once the segment transcript is safely stored, and
 *   **preserved encrypted** when transcription fails so the user can retry without losing speech.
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
) : StoryDraftCleanupPort, StoryDraftValidationPort {

    private val log = LoggerFactory.getLogger(StoryDraftService::class.java)

    @Transactional
    fun create(userId: UUID, request: CreateStoryDraftRequestDto): StoryDraftDto {
        require(request.optedIn) { "Creating a story draft requires your opt-in" }
        require(request.transcript.length <= MAX_TRANSCRIPT_CHARS) { "Draft transcript is too long" }
        val id = UUID.randomUUID()
        val now = clock.instant()
        val expiresAt = now.plus(MAX_TTL)
        val encTranscript = if (request.transcript.isEmpty()) null else cipher.encryptText(request.transcript, draftTranscriptAad(userId, id))
        val encTextBase = if (request.transcript.isEmpty()) null else cipher.encryptText(request.transcript, draftTextBaseAad(userId, id))
        jdbc.update(
            """INSERT INTO story_draft(id, user_id, status, encrypted_transcript, encrypted_text_base, total_duration_seconds, next_chunk_index, row_version, created_at, updated_at, expires_at)
               VALUES (?, ?, 'RECORDING', ?, ?, 0, 0, 0, ?, ?, ?)""".trimIndent(),
            id, userId, encTranscript, encTextBase, Timestamp.from(now), Timestamp.from(now), Timestamp.from(expiresAt)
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
                      d.row_version, d.created_at, d.updated_at, d.expires_at
                 FROM story_draft d
                WHERE d.user_id = ? AND d.id = ? AND d.expires_at > ?""".trimIndent(),
            { rs, _ ->
                DraftHeader(
                    id = rs.getObject("id", UUID::class.java),
                    status = rs.getString("status"),
                    transcript = cipher.decryptText(rs.getBytes("encrypted_transcript"), draftTranscriptAad(userId, draftId)),
                    totalDurationSeconds = rs.getInt("total_duration_seconds"),
                    nextChunkIndex = rs.getInt("next_chunk_index"),
                    rowVersion = rs.getLong("row_version"),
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
            stalePendingChunksCount = counts.stalePending,
            completedChunksCount = counts.completed,
            failedChunksCount = counts.failedIndices.size,
            failedChunkIndices = counts.failedIndices,
            rowVersion = base.rowVersion,
            createdAt = base.createdAt,
            expiresAt = base.expiresAt,
            updatedAt = base.updatedAt
        )
    }

    @Transactional
    fun updateTranscript(
        userId: UUID,
        draftId: UUID,
        transcript: String,
        expectedRowVersion: Long? = null
    ): StoryDraftDto {
        require(transcript.length <= MAX_TRANSCRIPT_CHARS) { "Draft transcript is too long" }
        val now = Timestamp.from(clock.instant())
        val locked = jdbc.query(
            "SELECT next_chunk_index, row_version FROM story_draft WHERE user_id = ? AND id = ? AND expires_at > ? FOR UPDATE",
            { rs, _ -> rs.getInt(1) to rs.getLong(2) }, userId, draftId, now
        ).firstOrNull() ?: throw NotFoundException("Story draft was not found")
        val (nextIndex, currentVersion) = locked
        if (expectedRowVersion != null && expectedRowVersion != currentVersion) {
            throw ConflictException("This draft was updated elsewhere. Reload it before saving your edits.")
        }
        val stats = loadChunkStats(userId, draftId)
        if (stats.pending > 0 || stats.failedIndices.isNotEmpty() || stats.completed != nextIndex) {
            throw ConflictException("Resolve unsynced audio segments before editing the transcript.")
        }
        // The user's text is authoritative (including intentional clearing to empty string).
        val encrypted = if (transcript.isEmpty()) null else cipher.encryptText(transcript, draftTranscriptAad(userId, draftId))
        val encryptedBase = if (transcript.isEmpty()) null else cipher.encryptText(transcript, draftTextBaseAad(userId, draftId))
        jdbc.update(
            """UPDATE story_draft
                  SET encrypted_transcript = ?, encrypted_text_base = ?, text_base_next_chunk_index = ?,
                      status = 'EDITING', row_version = row_version + 1, updated_at = ?
                WHERE user_id = ? AND id = ?""".trimIndent(),
            encrypted, encryptedBase, nextIndex, now, userId, draftId
        )
        return get(userId, draftId)
    }

    /** Validates draft completeness before reconstruction so direct `/stories/parse` cannot bypass checks. */
    override fun assertReadyForParse(userId: UUID, draftId: UUID, allowPartial: Boolean): List<String> {
        val draft = get(userId, draftId)
        val hasUnsynced = draft.pendingChunksCount > 0 ||
            draft.failedChunksCount > 0 ||
            draft.completedChunksCount != draft.nextChunkIndex
        if (!hasUnsynced) return emptyList()
        if (!allowPartial) {
            if (draft.pendingChunksCount > 0) {
                throw ConflictException("Still transcribing ${draft.pendingChunksCount} audio segment(s). Wait before reconstructing.")
            }
            throw ConflictException("Resolve unsynced audio segments before reconstructing.")
        }
        return buildList {
            if (draft.pendingChunksCount > 0) add("${draft.pendingChunksCount} unfinished audio segment(s) omitted")
            if (draft.failedChunksCount > 0) add("${draft.failedChunksCount} failed audio segment(s) omitted")
            val missing = (draft.nextChunkIndex - draft.completedChunksCount - draft.pendingChunksCount - draft.failedChunksCount).coerceAtLeast(0)
            if (missing > 0) add("$missing missing audio segment(s) omitted")
        }
    }

    /**
     * Uploads one audio chunk idempotently with SHA-256 content verification:
     * 1. TX 1 stores encrypted audio + `content_sha256` with `status = 'PENDING'`.
     * 2. External STT runs outside any DB transaction or lock.
     * 3. On failure, marks `status = 'FAILED'` and **keeps `encrypted_audio`** for retry.
     * 4. On success, marks `status = 'COMPLETED'`, **NULLs `encrypted_audio`**, and rebuilds transcript in `chunk_index ASC`.
     */
    fun uploadChunk(userId: UUID, draftId: UUID, request: UploadStoryAudioChunkRequestDto): UploadStoryAudioChunkResponseDto {
        require(request.chunkIndex >= 0) { "Chunk index must be non-negative" }
        require(request.durationSeconds in 1..MAX_CHUNK_SECONDS) { "Audio chunk duration must be between 1 and ${MAX_CHUNK_SECONDS}s" }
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
        val contentHash = sha256(audioBytes)

        val tx = TransactionTemplate(txManager)
        val prep: ChunkPrep = checkNotNull(tx.execute {
            val nowInstant = clock.instant()
            val now = Timestamp.from(nowInstant)
            val staleCutoff = nowInstant.minus(STALE_PENDING_THRESHOLD)
            val draftRow = jdbc.query(
                "SELECT encrypted_transcript, total_duration_seconds, next_chunk_index FROM story_draft WHERE user_id = ? AND id = ? AND expires_at > ? FOR UPDATE",
                { rs, _ -> Triple(rs.getBytes(1), rs.getInt(2), rs.getInt(3)) },
                userId, draftId, now
            ).firstOrNull() ?: throw NotFoundException("Story draft was not found")

            val existing = jdbc.query(
                """SELECT id, chunk_index, idempotency_key, mime_type, duration_seconds, overlap_ms, language_hint,
                            status, content_sha256, updated_at, encrypted_segment_transcript, encrypted_audio, retry_count
                     FROM story_draft_chunk
                    WHERE draft_id = ? AND user_id = ? AND (idempotency_key = ? OR chunk_index = ?)
                    LIMIT 1""".trimIndent(),
                { rs, _ ->
                    ExistingChunk(
                        id = rs.getObject("id", UUID::class.java),
                        chunkIndex = rs.getInt("chunk_index"),
                        idempotencyKey = rs.getString("idempotency_key"),
                        mimeType = rs.getString("mime_type"),
                        durationSeconds = rs.getInt("duration_seconds"),
                        overlapMs = rs.getInt("overlap_ms"),
                        languageHint = rs.getString("language_hint"),
                        status = rs.getString("status"),
                        contentSha256 = rs.getString("content_sha256"),
                        updatedAt = rs.getTimestamp("updated_at")?.toInstant(),
                        segmentTranscript = rs.getBytes("encrypted_segment_transcript"),
                        encryptedAudio = rs.getBytes("encrypted_audio"),
                        retryCount = rs.getInt("retry_count")
                    )
                },
                draftId, userId, request.idempotencyKey, request.chunkIndex
            ).firstOrNull()

            if (existing != null) {
                if (existing.chunkIndex != request.chunkIndex || existing.idempotencyKey != request.idempotencyKey ||
                    existing.mimeType != mime || existing.durationSeconds != request.durationSeconds ||
                    existing.overlapMs != request.overlapMs.coerceAtLeast(0) ||
                    existing.languageHint != request.languageHint?.take(32)
                ) throw ConflictException("Audio segment identity or metadata differs from the original upload")
                val retainedAudio = existing.encryptedAudio?.let {
                    cipher.decryptBytes(it, chunkAudioAad(userId, draftId, existing.chunkIndex))
                }
                if ((existing.contentSha256 != null && existing.contentSha256 != contentHash) ||
                    (retainedAudio != null && !retainedAudio.contentEquals(audioBytes))
                ) {
                    throw ConflictException("Audio segment ${existing.chunkIndex + 1} was already uploaded with different content")
                }
                val isStalePending = existing.status == "PENDING" &&
                    existing.updatedAt != null && existing.updatedAt.isBefore(staleCutoff)
                when {
                    existing.status == "COMPLETED" -> {
                        val stats = loadChunkStats(userId, draftId)
                        return@execute ChunkPrep.Replay(
                            UploadStoryAudioChunkResponseDto(
                                draftId = draftId.toString(),
                                chunkIndex = existing.chunkIndex,
                                segmentTranscript = cipher.decryptText(existing.segmentTranscript, chunkTranscriptAad(userId, draftId, existing.chunkIndex)),
                                fullTranscript = cipher.decryptText(draftRow.first, draftTranscriptAad(userId, draftId)),
                                totalDurationSeconds = draftRow.second,
                                audioDeleted = true,
                                replayed = true,
                                status = "COMPLETED",
                                nextChunkIndex = maxOf(draftRow.third, stats.nextIndex),
                                pendingChunksCount = stats.pending,
                                failedChunksCount = stats.failedIndices.size,
                                rowVersion = get(userId, draftId).rowVersion
                            )
                        )
                    }
                    existing.status == "PENDING" && !isStalePending -> {
                        throw ConflictException("Audio segment ${existing.chunkIndex + 1} is still transcribing")
                    }
                    else -> {
                        assertRetryAllowed(existing.retryCount, existing.chunkIndex)
                        val transcriber = transcriberProvider.getIfAvailable()
                            ?: throw ServiceUnavailableException("Voice transcription is not enabled right now. Your draft is safe; you can paste or type instead.")
                        val originalAudio = retainedAudio
                            ?: throw ConflictException("Audio segment is no longer available for retry")
                        quota.reserveSeconds(userId, existing.durationSeconds)
                        jdbc.update(
                            """UPDATE story_draft_chunk
                                  SET status = 'PENDING', encrypted_audio = ?, content_sha256 = COALESCE(content_sha256, ?),
                                      last_error = NULL, retry_count = retry_count + 1, updated_at = ?
                                WHERE id = ? AND user_id = ?""".trimIndent(),
                            existing.encryptedAudio, contentHash, now, existing.id, userId
                        )
                        jdbc.update(
                            "UPDATE story_draft SET next_chunk_index = GREATEST(next_chunk_index, ?), updated_at = ? WHERE id = ? AND user_id = ?",
                            request.chunkIndex + 1, now, draftId, userId
                        )
                        return@execute ChunkPrep.Run(existing.id, existing.chunkIndex, existing.mimeType, originalAudio, existing.languageHint, transcriber, existing.retryCount + 1)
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
                     overlap_ms, status, content_sha256, encrypted_audio, language_hint, created_at, updated_at)
                   VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'PENDING', ?, ?, ?, ?, ?)""".trimIndent(),
                chunkId, draftId, userId, request.chunkIndex, request.idempotencyKey, mime,
                request.durationSeconds, request.overlapMs.coerceAtLeast(0), contentHash,
                cipher.encryptBytes(audioBytes, chunkAudioAad(userId, draftId, request.chunkIndex)),
                request.languageHint?.take(32), now, now
            )
            jdbc.update(
                "UPDATE story_draft SET next_chunk_index = GREATEST(next_chunk_index, ?), updated_at = ? WHERE id = ? AND user_id = ?",
                request.chunkIndex + 1, now, draftId, userId
            )
            ChunkPrep.Run(chunkId, request.chunkIndex, mime, audioBytes, request.languageHint?.take(32), transcriber, 0)
        })

        return when (prep) {
            is ChunkPrep.Replay -> prep.response
            is ChunkPrep.Run -> executeAndCompleteChunk(tx, userId, draftId, prep)
        }
    }

    /** Retries a `FAILED` chunk or recovers an orphaned `PENDING` chunk older than [STALE_PENDING_THRESHOLD]. */
    fun retryChunk(userId: UUID, draftId: UUID, chunkIndex: Int): UploadStoryAudioChunkResponseDto {
        val tx = TransactionTemplate(txManager)
        val prep: ChunkPrep = checkNotNull(tx.execute {
            val nowInstant = clock.instant()
            val now = Timestamp.from(nowInstant)
            val staleCutoff = nowInstant.minus(STALE_PENDING_THRESHOLD)
            val exists = jdbc.query(
                "SELECT 1 FROM story_draft WHERE user_id = ? AND id = ? AND expires_at > ? FOR UPDATE",
                { rs, _ -> rs.getInt(1) }, userId, draftId, now
            ).firstOrNull() ?: throw NotFoundException("Story draft was not found")
            check(exists == 1)

            val row = jdbc.query(
                """SELECT id, mime_type, duration_seconds, status, updated_at, encrypted_audio, encrypted_segment_transcript, language_hint, retry_count
                     FROM story_draft_chunk
                    WHERE draft_id = ? AND user_id = ? AND chunk_index = ?
                    LIMIT 1""".trimIndent(),
                { rs, _ ->
                    RetryRow(
                        id = rs.getObject("id", UUID::class.java),
                        mimeType = rs.getString("mime_type"),
                        durationSeconds = rs.getInt("duration_seconds"),
                        status = rs.getString("status"),
                        updatedAt = rs.getTimestamp("updated_at")?.toInstant(),
                        encryptedAudio = rs.getBytes("encrypted_audio"),
                        segmentTranscript = rs.getBytes("encrypted_segment_transcript"),
                        languageHint = rs.getString("language_hint"),
                        retryCount = rs.getInt("retry_count")
                    )
                }, draftId, userId, chunkIndex
            ).firstOrNull() ?: throw NotFoundException("Audio segment was not found")

            val isStalePending = row.status == "PENDING" && row.updatedAt != null && row.updatedAt.isBefore(staleCutoff)
            when {
                row.status == "COMPLETED" -> {
                    val draft = get(userId, draftId)
                    return@execute ChunkPrep.Replay(
                        UploadStoryAudioChunkResponseDto(
                            draftId = draftId.toString(),
                            chunkIndex = chunkIndex,
                            segmentTranscript = cipher.decryptText(row.segmentTranscript, chunkTranscriptAad(userId, draftId, chunkIndex)),
                            fullTranscript = draft.transcript,
                            totalDurationSeconds = draft.totalDurationSeconds,
                            audioDeleted = true,
                            replayed = true,
                            status = "COMPLETED",
                            nextChunkIndex = draft.nextChunkIndex,
                            pendingChunksCount = draft.pendingChunksCount,
                            failedChunksCount = draft.failedChunksCount,
                            rowVersion = draft.rowVersion
                        )
                    )
                }
                row.status == "PENDING" && !isStalePending -> {
                    throw ConflictException("Audio segment ${chunkIndex + 1} is already transcribing")
                }
                else -> Unit
            }

            assertRetryAllowed(row.retryCount, chunkIndex)
            val encryptedAudio = row.encryptedAudio
                ?: throw ConflictException("Audio segment ${chunkIndex + 1} is no longer available for retry")
            val audioBytes = cipher.decryptBytes(encryptedAudio, chunkAudioAad(userId, draftId, chunkIndex))
            val transcriber = transcriberProvider.getIfAvailable()
                ?: throw ServiceUnavailableException("Voice transcription is not enabled right now. Your audio segment is saved to retry later.")
            quota.reserveSeconds(userId, row.durationSeconds)
            jdbc.update(
                "UPDATE story_draft_chunk SET status = 'PENDING', last_error = NULL, retry_count = retry_count + 1, updated_at = ? WHERE id = ? AND user_id = ?",
                now, row.id, userId
            )
            ChunkPrep.Run(row.id, chunkIndex, row.mimeType, audioBytes, row.languageHint, transcriber, row.retryCount + 1)
        })

        return when (prep) {
            is ChunkPrep.Replay -> prep.response
            is ChunkPrep.Run -> executeAndCompleteChunk(tx, userId, draftId, prep)
        }
    }

    /**
     * Marks a recording session ready to edit/reconstruct.
     * Fails closed unless every known chunk is `COMPLETED`, OR [allowPartial] is explicitly true.
     */
    @Transactional
    fun finalize(userId: UUID, draftId: UUID, allowPartial: Boolean = false): StoryDraftDto {
        val now = Timestamp.from(clock.instant())
        val exists = jdbc.query(
            "SELECT 1 FROM story_draft WHERE user_id = ? AND id = ? AND expires_at > ? FOR UPDATE",
            { rs, _ -> rs.getInt(1) }, userId, draftId, now
        ).firstOrNull() ?: throw NotFoundException("Story draft was not found")
        check(exists == 1)

        val stats = loadChunkStats(userId, draftId)
        if (!allowPartial) {
            if (stats.pending > 0) {
                throw ConflictException("Still transcribing ${stats.pending} audio segment(s). Wait a moment before finishing.")
            }
            if (stats.failedIndices.isNotEmpty() || stats.completed != stats.nextIndex) {
                throw ConflictException("Resolve unsynced audio segments before finishing.")
            }
        }
        if (stats.completed > 0) {
            val (stitched, totalSecs) = rebuildOrderedTranscript(userId, draftId)
            jdbc.update(
                """UPDATE story_draft
                      SET encrypted_transcript = ?, total_duration_seconds = ?, status = 'EDITING',
                          row_version = row_version + 1, updated_at = ?
                    WHERE id = ? AND user_id = ?""".trimIndent(),
                if (stitched.isEmpty()) null else cipher.encryptText(stitched, draftTranscriptAad(userId, draftId)),
                totalSecs, now, draftId, userId
            )
        } else {
            jdbc.update(
                "UPDATE story_draft SET status = 'EDITING', row_version = row_version + 1, updated_at = ? WHERE id = ? AND user_id = ?",
                now, draftId, userId
            )
        }
        return get(userId, draftId)
    }

    fun parseDraft(userId: UUID, draftId: UUID, hemisphereHint: String? = null, allowPartial: Boolean = false): StoryReconstructionDto {
        val warnings = assertReadyForParse(userId, draftId, allowPartial)
        val draft = get(userId, draftId)
        require(draft.transcript.isNotBlank()) { "Record or write your story before reconstructing" }
        val result = reconstruction.parse(
            userId,
            StoryParseRequestDto(
                text = draft.transcript,
                optedIn = true,
                draftId = draftId.toString(),
                hemisphereHint = hemisphereHint,
                allowPartialDraft = allowPartial
            )
        )
        jdbc.update(
            "UPDATE story_draft SET status = 'PARSED', row_version = row_version + 1, updated_at = ? WHERE user_id = ? AND id = ?",
            Timestamp.from(clock.instant()), userId, draftId
        )
        return if (warnings.isEmpty()) result else result.copy(
            unresolvedMentions = (result.unresolvedMentions + warnings).distinct()
        )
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
        val result = try {
            run.transcriber.transcribe(TranscriptionRequest(run.mimeType, run.audioBytes, run.languageHint))
        } catch (error: Exception) {
            val safeError = when (error) {
                is SpeechTranscriptionException -> (error.message ?: "Transcription unavailable").take(240)
                else -> "Transcription failed temporarily; tap retry"
            }
            tx.executeWithoutResult {
                jdbc.update(
                    "UPDATE story_draft_chunk SET status = 'FAILED', last_error = ?, updated_at = ? WHERE id = ? AND user_id = ? AND status = 'PENDING' AND retry_count = ?",
                    safeError, Timestamp.from(clock.instant()), run.chunkId, userId, run.attempt
                )
            }
            if (error is SpeechTranscriptionException) throw ServiceUnavailableException(safeError)
            throw ServiceUnavailableException("Speech transcription failed temporarily. Your audio segment is saved to retry.")
        }

        return checkNotNull(tx.execute {
            val draftExists = jdbc.query(
                "SELECT next_chunk_index FROM story_draft WHERE user_id = ? AND id = ? AND expires_at > ? FOR UPDATE",
                { rs, _ -> rs.getInt(1) }, userId, draftId, Timestamp.from(clock.instant())
            ).firstOrNull() ?: throw NotFoundException("Story draft was not found")

            val completedAt = Timestamp.from(clock.instant())
            val completed = jdbc.update(
                """UPDATE story_draft_chunk
                      SET status = 'COMPLETED',
                          encrypted_audio = NULL,
                          encrypted_segment_transcript = ?,
                          audio_deleted_at = ?,
                          last_error = NULL,
                          updated_at = ?
                    WHERE id = ? AND user_id = ? AND status = 'PENDING' AND retry_count = ?""".trimIndent(),
                cipher.encryptText(result.transcript, chunkTranscriptAad(userId, draftId, run.chunkIndex)),
                completedAt, completedAt, run.chunkId, userId, run.attempt
            )
            if (completed != 1) throw ConflictException("Audio segment attempt was superseded; retry to load the latest result")
            val (stitched, totalDuration) = rebuildOrderedTranscript(userId, draftId)
            val stats = loadChunkStats(userId, draftId)
            jdbc.update(
                """UPDATE story_draft
                      SET encrypted_transcript = ?, total_duration_seconds = ?, row_version = row_version + 1, updated_at = ?
                    WHERE id = ? AND user_id = ?""".trimIndent(),
                if (stitched.isEmpty()) null else cipher.encryptText(stitched, draftTranscriptAad(userId, draftId)),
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
                failedChunksCount = stats.failedIndices.size,
                rowVersion = get(userId, draftId).rowVersion
            )
        })
    }

    private fun rebuildOrderedTranscript(userId: UUID, draftId: UUID): Pair<String, Int> {
        val (textBase, baseNextIndex) = jdbc.query(
            "SELECT encrypted_text_base, text_base_next_chunk_index FROM story_draft WHERE id = ? AND user_id = ?",
            { rs, _ -> cipher.decryptText(rs.getBytes(1), draftTextBaseAad(userId, draftId)) to rs.getInt(2) }, draftId, userId
        ).firstOrNull() ?: throw NotFoundException("Story draft was not found")
        val rows = jdbc.query(
            """SELECT chunk_index, duration_seconds, encrypted_segment_transcript
                 FROM story_draft_chunk
                WHERE draft_id = ? AND user_id = ? AND status = 'COMPLETED'
                ORDER BY chunk_index ASC""".trimIndent(),
            { rs, _ ->
                val idx = rs.getInt("chunk_index")
                Triple(idx, rs.getInt("duration_seconds"), cipher.decryptText(rs.getBytes("encrypted_segment_transcript"), chunkTranscriptAad(userId, draftId, idx)))
            },
            draftId, userId
        )
        val totalDuration = rows.sumOf { it.second }
        val newSpeech = rows.filter { it.first >= baseNextIndex }
            .fold("") { acc, (_, _, segment) -> TranscriptStitcher.stitch(acc, segment) }
        val stitched = when {
            newSpeech.isBlank() -> textBase
            textBase.isBlank() -> newSpeech
            else -> textBase + "\n" + newSpeech
        }
        return stitched to totalDuration
    }

    private fun assertRetryAllowed(retryCount: Int, chunkIndex: Int) {
        if (retryCount >= MAX_CHUNK_RETRIES) {
            throw TooManyRequestsException(
                TokenBucketIpLimiter.retryAfterUntilUtcMidnight(clock.millis() * 1_000_000L),
                "Maximum retry attempts ($MAX_CHUNK_RETRIES) reached for audio segment ${chunkIndex + 1}. Record it again or type your story instead."
            )
        }
    }

    private fun draftTranscriptAad(userId: UUID, draftId: UUID): ByteArray =
        "$userId|$draftId|transcript".toByteArray(StandardCharsets.UTF_8)

    private fun draftTextBaseAad(userId: UUID, draftId: UUID): ByteArray =
        "$userId|$draftId|text_base".toByteArray(StandardCharsets.UTF_8)

    private fun chunkAudioAad(userId: UUID, draftId: UUID, chunkIndex: Int): ByteArray =
        "$userId|$draftId|$chunkIndex|audio".toByteArray(StandardCharsets.UTF_8)

    private fun chunkTranscriptAad(userId: UUID, draftId: UUID, chunkIndex: Int): ByteArray =
        "$userId|$draftId|$chunkIndex|segment_transcript".toByteArray(StandardCharsets.UTF_8)

    private fun loadChunkStats(userId: UUID, draftId: UUID): ChunkStats {
        val staleCutoff = clock.instant().minus(STALE_PENDING_THRESHOLD)
        val rows = jdbc.query(
            "SELECT chunk_index, status, updated_at FROM story_draft_chunk WHERE draft_id = ? AND user_id = ? ORDER BY chunk_index ASC",
            { rs, _ -> Triple(rs.getInt(1), rs.getString(2), rs.getTimestamp(3)?.toInstant()) }, draftId, userId
        )
        val pending = rows.count { it.second == "PENDING" }
        val stalePending = rows.count { it.second == "PENDING" && it.third != null && it.third!!.isBefore(staleCutoff) }
        val completed = rows.count { it.second == "COMPLETED" }
        val failed = rows.filter { it.second == "FAILED" }.map { it.first }
        val nextIndex = (rows.maxOfOrNull { it.first } ?: -1) + 1
        return ChunkStats(rows.size, pending, stalePending, completed, failed, nextIndex)
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private data class DraftHeader(
        val id: UUID,
        val status: String,
        val transcript: String,
        val totalDurationSeconds: Int,
        val nextChunkIndex: Int,
        val rowVersion: Long,
        val createdAt: String,
        val expiresAt: String,
        val updatedAt: String
    )

    private data class ExistingChunk(
        val id: UUID,
        val chunkIndex: Int,
        val idempotencyKey: String,
        val mimeType: String,
        val durationSeconds: Int,
        val overlapMs: Int,
        val languageHint: String?,
        val status: String,
        val contentSha256: String?,
        val updatedAt: java.time.Instant?,
        val segmentTranscript: ByteArray?,
        val encryptedAudio: ByteArray?,
        val retryCount: Int
    )

    private data class RetryRow(
        val id: UUID,
        val mimeType: String,
        val durationSeconds: Int,
        val status: String,
        val updatedAt: java.time.Instant?,
        val encryptedAudio: ByteArray?,
        val segmentTranscript: ByteArray?,
        val languageHint: String?,
        val retryCount: Int
    )

    private data class ChunkStats(
        val total: Int,
        val pending: Int,
        val stalePending: Int,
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
            val transcriber: SpeechTranscriber,
            val attempt: Int
        ) : ChunkPrep
    }

    companion object {
        val MAX_TTL: Duration = Duration.ofDays(7)
        val STALE_PENDING_THRESHOLD: Duration = Duration.ofMinutes(5)
        const val MAX_TRANSCRIPT_CHARS = 100_000
        const val MAX_CHUNK_SECONDS = 120
        const val MAX_CHUNK_RETRIES = 3
        const val MAX_CHUNK_BYTES = 5 * 1024 * 1024
        const val MAX_ENCODED_BASE64_LEN = ((MAX_CHUNK_BYTES + 2) / 3) * 4
        val SUPPORTED_MIME_TYPES = setOf(
            "audio/wav", "audio/x-wav", "audio/mp3", "audio/mpeg",
            "audio/mp4", "audio/m4a", "audio/x-m4a", "audio/aac",
            "audio/ogg", "audio/webm", "audio/flac"
        )
    }
}
