package io.tripventory.privacy.application

import io.tripventory.common.NotFoundException
import io.tripventory.privacy.domain.LiveMomentOutboxRecord
import io.tripventory.privacy.domain.LiveMomentRecordEvent
import io.tripventory.privacy.domain.LiveMomentRecordResult
import io.tripventory.privacy.domain.StoredLiveMoment
import io.tripventory.privacy.infrastructure.jdbc.LiveMomentRepository
import io.tripventory.shared.livemoments.LiveConsentKind
import io.tripventory.shared.livemoments.LiveEvent
import io.tripventory.shared.livemoments.LiveMomentDecision
import io.tripventory.shared.livemoments.LiveMomentKind
import io.tripventory.shared.livemoments.LiveMomentPolicy
import io.tripventory.shared.livemoments.LiveMomentState
import io.tripventory.shared.livemoments.SuppressionReason
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.UUID

/**
 * Storage boundary for live moments, daily suppression counts and the 45-second delivery outbox
 * (TV-1061, `docs/architecture/LIVE_MOMENTS.md`).
 *
 * [record] and [retract] require an active transaction (`Propagation.MANDATORY`) so moment writes
 * and retractions always commit or roll back atomically with the caller's source fact write.
 */
@Service
class LiveMomentRecorder(
    private val repository: LiveMomentRepository,
    private val sharingCircles: SharingCircleService,
    private val clock: Clock = Clock.systemUTC(),
) {
    /**
     * Evaluates [event] against the storage-boundary origin rule and [LiveMomentPolicy], then either
     * persists one moment + one outbox row (due no earlier than `processed_at + 45 s`) or increments the daily
     * suppression count. Runs inside the caller's transaction.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    fun record(event: LiveMomentRecordEvent): LiveMomentRecordResult {
        val rawProcessedAt = event.processedAt ?: clock.instant()
        val storedProcessedAt = rawProcessedAt.truncatedTo(ChronoUnit.MICROS)
        val suppressionDay = storedProcessedAt.atZone(ZoneOffset.UTC).toLocalDate()

        // Storage-boundary re-check of Rule 1: non-live origins are always stored only as a suppression count.
        if (!event.origin.isLive) {
            repository.incrementSuppression(event.userId, suppressionDay, event.kind, SuppressionReason.NOT_LIVE_ORIGIN)
            return LiveMomentRecordResult.Suppressed(SuppressionReason.NOT_LIVE_ORIGIN)
        }

        val policyEvent = event.toPolicyEvent(rawProcessedAt)

        // Evaluate pure Rules 1–5 before any database lookups; this also validates identifiers before Rule 6.
        val preCheck = LiveMomentPolicy.decide(
            policyEvent,
            LiveMomentState(announcedDedupKeys = emptySet(), consentedKinds = ALL_CONSENT_KINDS),
        )
        val candidateKey = when (preCheck) {
            is LiveMomentDecision.Suppressed -> {
                repository.incrementSuppression(event.userId, suppressionDay, event.kind, preCheck.reason)
                return LiveMomentRecordResult.Suppressed(preCheck.reason)
            }
            is LiveMomentDecision.Eligible -> preCheck.dedupKey
        }

        // O(1) indexed dedup lookup (includes soft-deleted rows so permanent keys are never re-announced)
        // plus live consent read from TV-1051's circle_consent, evaluated in strict Rule 6 -> Rule 7 order.
        // All eligible writers share the timeline/consent lock until their source transaction commits.
        repository.lockVisibilityWriter(event.userId)
        val announcedKeys = if (repository.existsByDedupKey(event.userId, candidateKey)) setOf(candidateKey) else emptySet()
        val consentedKinds = sharingCircles.consentedKinds(event.userId, event.occurredAt)
        val decision = LiveMomentPolicy.decide(
            policyEvent,
            LiveMomentState(announcedDedupKeys = announcedKeys, consentedKinds = consentedKinds),
        )
        val dedupKey = when (decision) {
            is LiveMomentDecision.Suppressed -> {
                repository.incrementSuppression(event.userId, suppressionDay, event.kind, decision.reason)
                return LiveMomentRecordResult.Suppressed(decision.reason)
            }
            is LiveMomentDecision.Eligible -> decision.dedupKey
        }

        val normalizedSourceRef = validateSourceRef(event.sourceRef)
        require(dedupKey.length <= MAX_DEDUP_KEY_LENGTH) { "dedupKey exceeds maximum length" }
        val zoneIdText = event.zoneId.id
        require(zoneIdText.isNotBlank() && zoneIdText.length <= MAX_ZONE_ID_LENGTH) { "Invalid zoneId" }

        val momentId = UUID.randomUUID()
        // The supplied processed time may predate a request that acquired the timeline lock first.
        // Never allocate a cursor behind any preceding commit, even if its moment was undone.
        val visibleAt = repository.nextVisibleAt(event.userId, storedProcessedAt.plus(UNDO_DELAY))
        val stored = StoredLiveMoment(
            id = momentId,
            userId = event.userId,
            kind = event.kind,
            origin = event.origin,
            placeEntityId = event.placeEntityId,
            sourceRef = normalizedSourceRef,
            occurredAt = event.occurredAt.truncatedTo(ChronoUnit.MICROS),
            observedAt = event.observedAt.truncatedTo(ChronoUnit.MICROS),
            processedAt = storedProcessedAt,
            visibleAt = visibleAt,
            localDate = event.localDate,
            zoneId = zoneIdText,
            dedupKey = dedupKey,
            payload = event.payload,
            revision = 1,
            deletedAt = null,
        )

        val inserted = repository.insertMomentIfAbsent(stored)
        if (!inserted) {
            repository.incrementSuppression(event.userId, suppressionDay, event.kind, SuppressionReason.DUPLICATE)
            return LiveMomentRecordResult.Suppressed(SuppressionReason.DUPLICATE)
        }

        val outboxId = UUID.randomUUID()
        val outboxCreatedAt = storedProcessedAt
        val outboxDueAt = visibleAt
        repository.insertOutbox(
            LiveMomentOutboxRecord(
                id = outboxId,
                momentId = momentId,
                createdAt = outboxCreatedAt,
                dueAt = outboxDueAt,
                drainedAt = null,
            ),
        )
        return LiveMomentRecordResult.Recorded(
            momentId = momentId,
            dedupKey = dedupKey,
            visibleAt = visibleAt,
            outboxId = outboxId,
            outboxDueAt = outboxDueAt,
        )
    }

    /**
     * Soft-deletes active moments for [userId] with [sourceRef] and removes any undrained outbox rows,
     * without enqueuing any push. Runs inside the caller's transaction.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    fun retract(userId: UUID, sourceRef: String): Int = retractAll(userId, listOf(sourceRef))

    /**
     * Soft-deletes active moments for [userId] matching any of [sourceRefs] and removes their undrained
     * outbox rows, without enqueuing any push. Runs inside the caller's transaction.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    fun retractAll(userId: UUID, sourceRefs: Collection<String>): Int =
        repository.softDeleteBySourceRefs(userId, sourceRefs, now())

    /**
     * Owner-only Undo (`DELETE /api/v1/live/moments/{id}`): soft-deletes the moment and removes its
     * undrained outbox row while leaving the underlying visit or flight untouched.
     * Unknown, already-deleted and foreign moments return the same 404.
     */
    @Transactional
    fun undo(userId: UUID, momentId: UUID) {
        if (!repository.softDeleteById(userId, momentId, now())) {
            throw NotFoundException("Live moment not found.")
        }
    }

    /** Reads visible non-deleted moments for [userId], ordered and paged by `(visible_at, id)`. */
    @Transactional(readOnly = true)
    fun listVisiblePage(
        userId: UUID,
        afterVisibleAt: Instant? = null,
        afterId: UUID? = null,
        limit: Int = DEFAULT_PAGE_SIZE,
    ): List<StoredLiveMoment> = repository.findVisiblePage(
        userId = userId,
        now = clock.instant(),
        afterVisibleAt = afterVisibleAt,
        afterId = afterId,
        limit = limit,
    )

    /** Daily retention purge: removes suppression counts older than 30 days. */
    @Scheduled(cron = "0 17 3 * * *", zone = "UTC")
    @Transactional
    fun purgeExpiredSuppressions(): Int {
        val cutoffDay = clock.instant().atZone(ZoneOffset.UTC).toLocalDate().minusDays(SUPPRESSION_RETENTION_DAYS)
        val purged = repository.purgeSuppressionsOlderThan(cutoffDay)
        if (purged > 0) {
            log.info("Purged {} expired live moment suppression rows before {}", purged, cutoffDay)
        }
        return purged
    }

    private fun LiveMomentRecordEvent.toPolicyEvent(effectiveProcessedAt: Instant): LiveEvent = LiveEvent(
        kind = kind,
        origin = origin,
        placeId = placeEntityId?.toString(),
        sourceRef = if (kind == LiveMomentKind.COLLECTION_MILESTONE) (milestoneRef ?: sourceRef) else sourceRef,
        occurredAt = occurredAt.toKotlinTimeInstant(),
        observedAt = observedAt.toKotlinTimeInstant(),
        processedAt = effectiveProcessedAt.toKotlinTimeInstant(),
        confidence = confidence,
        localDate = kotlinx.datetime.LocalDate(localDate.year, localDate.monthValue, localDate.dayOfMonth),
    )

    private fun Instant.toKotlinTimeInstant(): kotlin.time.Instant =
        kotlin.time.Instant.fromEpochSeconds(epochSecond, nano)

    private fun validateSourceRef(raw: String): String {
        require(raw.isNotBlank()) { "sourceRef must not be blank" }
        require(raw == raw.trim()) { "sourceRef must not have leading or trailing whitespace" }
        require(raw.length <= MAX_SOURCE_REF_LENGTH) { "sourceRef exceeds maximum length" }
        require(raw.none { it.isISOControl() || it.category == CharCategory.FORMAT }) {
            "sourceRef must not contain control or format characters"
        }
        return raw
    }

    private fun now(): Instant = clock.instant().truncatedTo(ChronoUnit.MICROS)

    companion object {
        val UNDO_DELAY: Duration = Duration.ofSeconds(45)
        const val SUPPRESSION_RETENTION_DAYS: Long = 30L
        const val DEFAULT_PAGE_SIZE: Int = 50
        private const val MAX_SOURCE_REF_LENGTH = 128
        private const val MAX_DEDUP_KEY_LENGTH = 160
        private const val MAX_ZONE_ID_LENGTH = 64
        private val ALL_CONSENT_KINDS = LiveConsentKind.entries.toSet()
        private val log = LoggerFactory.getLogger(LiveMomentRecorder::class.java)
    }
}
