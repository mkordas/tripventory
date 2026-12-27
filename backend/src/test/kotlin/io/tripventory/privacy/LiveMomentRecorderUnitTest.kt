package io.tripventory.privacy

import io.tripventory.common.NotFoundException
import io.tripventory.privacy.application.LiveMomentRecorder
import io.tripventory.privacy.application.SharingCircleService
import io.tripventory.privacy.domain.CircleConsentRecord
import io.tripventory.privacy.domain.CircleLinkRecord
import io.tripventory.privacy.domain.LiveMomentOutboxRecord
import io.tripventory.privacy.domain.LiveMomentPayload
import io.tripventory.privacy.domain.LiveMomentRecordEvent
import io.tripventory.privacy.domain.LiveMomentRecordResult
import io.tripventory.privacy.domain.SharingCircleRecord
import io.tripventory.privacy.domain.StoredLiveMoment
import io.tripventory.privacy.infrastructure.jdbc.LiveMomentRepository
import io.tripventory.privacy.infrastructure.jdbc.SharingCircleRepository
import io.tripventory.shared.livemoments.LiveConfidence
import io.tripventory.shared.livemoments.LiveConsentKind
import io.tripventory.shared.livemoments.LiveMomentKind
import io.tripventory.shared.livemoments.LiveOrigin
import io.tripventory.shared.livemoments.SuppressionReason
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.scheduling.annotation.Scheduled
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID
import kotlin.reflect.full.memberProperties

/** TV-1061: unit tests for LiveMomentRecorder eligibility, dedup, outbox timing, retraction, Undo and retention. */
class LiveMomentRecorderUnitTest {
    private class MutableClock(var current: Instant) : Clock() {
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId) = this
        override fun instant(): Instant = current
    }

    private class InMemoryCircleRepository : SharingCircleRepository {
        val circles = mutableListOf<SharingCircleRecord>()
        val deleted = mutableSetOf<UUID>()
        val consents = linkedMapOf<UUID, CircleConsentRecord>()
        val revoked = mutableMapOf<UUID, Instant>()

        override fun lockSharing(userId: UUID) = Unit
        override fun insertCircle(circle: SharingCircleRecord) { circles += circle }
        override fun listCircles(userId: UUID) = circles.filter { it.userId == userId && it.id !in deleted }
        override fun circleExists(userId: UUID, circleId: UUID) = listCircles(userId).any { it.id == circleId }
        override fun softDeleteCircle(userId: UUID, circleId: UUID, deletedAt: Instant) =
            circleExists(userId, circleId) && deleted.add(circleId)
        override fun openConsents(userId: UUID) =
            consents.values.filter { it.id !in revoked && circleExists(userId, it.circleId) }
        override fun insertConsent(consent: CircleConsentRecord) { consents[consent.id] = consent }
        override fun updateConsentExpiry(userId: UUID, consentId: UUID, expiresAt: Instant): Boolean {
            val open = openConsents(userId).firstOrNull { it.id == consentId } ?: return false
            consents[consentId] = open.copy(expiresAt = expiresAt)
            return true
        }
        override fun revokeAllLinks(userId: UUID, revokedAt: Instant) = Unit
        override fun openLinks(userId: UUID, now: Instant) = emptyList<CircleLinkRecord>()
        override fun revokeConsents(userId: UUID, revokedAt: Instant, circleId: UUID?, kind: LiveConsentKind?): Int {
            val owned = circles.filter { it.userId == userId }.map { it.id }.toSet()
            val matching = consents.values.filter {
                it.id !in revoked && it.circleId in owned &&
                    (circleId == null || it.circleId == circleId) && (kind == null || it.kind == kind)
            }
            matching.forEach { revoked[it.id] = revokedAt }
            return matching.size
        }
    }

    private data class SuppressionKey(
        val userId: UUID,
        val day: LocalDate,
        val kind: LiveMomentKind,
        val reason: SuppressionReason,
    )

    private class InMemoryLiveMomentRepository : LiveMomentRepository {
        val moments = linkedMapOf<UUID, StoredLiveMoment>()
        val outbox = linkedMapOf<UUID, LiveMomentOutboxRecord>()
        val suppressions = linkedMapOf<SuppressionKey, Int>()
        var forceInsertConflict: Boolean = false

        override fun lockVisibilityWriter(userId: UUID) = Unit

        override fun nextVisibleAt(userId: UUID, earliest: Instant): Instant {
            val previous = moments.values.filter { it.userId == userId }.maxOfOrNull { it.visibleAt }
            return if (previous == null || earliest.isAfter(previous)) earliest else previous.plusNanos(1_000)
        }

        override fun existsByDedupKey(userId: UUID, dedupKey: String): Boolean =
            moments.values.any { it.userId == userId && it.dedupKey == dedupKey }

        override fun insertMomentIfAbsent(moment: StoredLiveMoment): Boolean {
            require(moment.origin.isLive)
            if (forceInsertConflict || existsByDedupKey(moment.userId, moment.dedupKey)) return false
            moments[moment.id] = moment
            return true
        }

        override fun insertOutbox(outbox: LiveMomentOutboxRecord) {
            this.outbox[outbox.id] = outbox
        }

        override fun incrementSuppression(userId: UUID, day: LocalDate, kind: LiveMomentKind, reason: SuppressionReason) {
            val key = SuppressionKey(userId, day, kind, reason)
            suppressions[key] = (suppressions[key] ?: 0) + 1
        }

        override fun softDeleteBySourceRefs(userId: UUID, sourceRefs: Collection<String>, deletedAt: Instant): Int {
            val refs = sourceRefs.asSequence().map(String::trim).filter(String::isNotEmpty).toSet()
            val targets = moments.values.filter { it.userId == userId && it.sourceRef in refs && it.deletedAt == null }
            targets.forEach { m ->
                moments[m.id] = m.copy(deletedAt = deletedAt, revision = m.revision + 1)
                outbox.entries.removeIf { it.value.momentId == m.id && it.value.drainedAt == null }
            }
            return targets.size
        }

        override fun softDeleteById(userId: UUID, momentId: UUID, deletedAt: Instant): Boolean {
            val existing = moments[momentId] ?: return false
            if (existing.userId != userId || existing.deletedAt != null) return false
            moments[momentId] = existing.copy(deletedAt = deletedAt, revision = existing.revision + 1)
            outbox.entries.removeIf { it.value.momentId == momentId && it.value.drainedAt == null }
            return true
        }

        override fun findVisiblePage(
            userId: UUID,
            now: Instant,
            afterVisibleAt: Instant?,
            afterId: UUID?,
            limit: Int,
        ): List<StoredLiveMoment> {
            val visible = moments.values
                .filter { it.userId == userId && it.deletedAt == null && !it.visibleAt.isAfter(now) }
                .sortedWith(compareBy<StoredLiveMoment> { it.visibleAt }.thenBy { it.id })
            return if (afterVisibleAt == null || afterId == null) {
                visible.takeLast(limit)
            } else {
                visible.filter {
                    it.visibleAt.isAfter(afterVisibleAt) || (it.visibleAt == afterVisibleAt && it.id > afterId)
                }.take(limit)
            }
        }

        override fun purgeSuppressionsOlderThan(cutoffDay: LocalDate): Int {
            val before = suppressions.size
            suppressions.entries.removeIf { it.key.day.isBefore(cutoffDay) }
            return before - suppressions.size
        }
    }

    private val baseTime = Instant.parse("2026-12-24T12:00:00Z")
    private val localDate = LocalDate.of(2026, 12, 24)
    private val clock = MutableClock(baseTime)
    private val circleRepo = InMemoryCircleRepository()
    private val circles = SharingCircleService(circleRepo, clock)
    private val momentRepo = InMemoryLiveMomentRepository()
    private val recorder = LiveMomentRecorder(momentRepo, circles, clock)
    private val user = UUID.randomUUID()
    private val otherUser = UUID.randomUUID()
    private val placeId = UUID.randomUUID()

    private fun grantAllConsents(owner: UUID = user) {
        val previous = clock.current
        clock.current = previous.minusSeconds(60)
        try {
            val circleId = UUID.fromString(circles.createCircle(owner, "Family").id)
            LiveConsentKind.entries.forEach { circles.grantConsent(owner, circleId, it, null) }
        } finally {
            clock.current = previous
        }
    }

    private fun sampleEvent(
        userId: UUID = user,
        kind: LiveMomentKind = LiveMomentKind.AT_ATTRACTION,
        origin: LiveOrigin = LiveOrigin.LIVE_HERE_NOW,
        placeEntityId: UUID? = placeId,
        sourceRef: String = UUID.randomUUID().toString(),
        occurredAt: Instant = baseTime.minusSeconds(30),
        observedAt: Instant = baseTime.minusSeconds(10),
        processedAt: Instant? = null,
        confidence: LiveConfidence = LiveConfidence.USER_CONFIRMED,
        date: LocalDate = localDate,
        milestoneRef: String? = null,
    ) = LiveMomentRecordEvent(
        userId = userId,
        kind = kind,
        origin = origin,
        placeEntityId = placeEntityId,
        sourceRef = sourceRef,
        occurredAt = occurredAt,
        observedAt = observedAt,
        processedAt = processedAt,
        confidence = confidence,
        localDate = date,
        zoneId = ZoneId.of("Europe/Lisbon"),
        milestoneRef = milestoneRef,
    )

    @Test
    fun `every non-live origin is stored only as a suppression count across all kinds`() {
        grantAllConsents()
        val nonLive = LiveOrigin.entries.filterNot { it.isLive }
        assertEquals(7, nonLive.size)

        for (origin in nonLive) {
            for (kind in LiveMomentKind.entries) {
                val result = recorder.record(
                    sampleEvent(
                        kind = kind,
                        origin = origin,
                        placeEntityId = null,
                        sourceRef = "",
                        confidence = LiveConfidence.HIGH,
                    ),
                )
                assertEquals(LiveMomentRecordResult.Suppressed(SuppressionReason.NOT_LIVE_ORIGIN), result)
            }
        }

        assertTrue(momentRepo.moments.isEmpty(), "Non-live origins must never persist a live_moment row")
        assertTrue(momentRepo.outbox.isEmpty(), "Non-live origins must never enqueue an outbox row")
        for (kind in LiveMomentKind.entries) {
            assertEquals(
                nonLive.size,
                momentRepo.suppressions[SuppressionKey(user, localDate, kind, SuppressionReason.NOT_LIVE_ORIGIN)],
            )
        }
    }

    @Test
    fun `eligible live event sets visible_at and outbox due_at to processed_at plus 45 seconds`() {
        grantAllConsents()
        val result = recorder.record(sampleEvent()) as LiveMomentRecordResult.Recorded

        val stored = momentRepo.moments.getValue(result.momentId)
        val outbox = momentRepo.outbox.getValue(result.outboxId)
        assertEquals(baseTime, stored.processedAt)
        assertEquals(baseTime.plusSeconds(45), stored.visibleAt)
        assertEquals(baseTime, outbox.createdAt)
        assertEquals(baseTime.plusSeconds(45), outbox.dueAt)
        assertEquals(stored.visibleAt, outbox.dueAt)
        assertEquals(1, stored.revision)
        assertTrue(momentRepo.suppressions.isEmpty())
    }

    @Test
    fun `consent after occurrence does not consume a later eligible dedup key`() {
        val circleId = UUID.fromString(circles.createCircle(user, "Family").id)
        circles.grantConsent(user, circleId, LiveConsentKind.PLACES, null)
        assertEquals(
            LiveMomentRecordResult.Suppressed(SuppressionReason.NO_CONSENT),
            recorder.record(sampleEvent()),
        )
        assertTrue(momentRepo.moments.isEmpty())
        assertTrue(momentRepo.outbox.isEmpty())
        val next = recorder.record(sampleEvent(occurredAt = baseTime, observedAt = baseTime))
        assertTrue(next is LiveMomentRecordResult.Recorded)
        assertEquals(1, momentRepo.moments.size)
        assertEquals(1, momentRepo.outbox.size)
        assertTrue(circles.mayReachCircle(user, circleId, LiveMomentKind.AT_ATTRACTION, baseTime))
    }

    @Test
    fun `future grant never consumes a dedup key while the processing clock precedes it`() {
        val circleId = UUID.fromString(circles.createCircle(user, "Family").id)
        circles.grantConsent(user, circleId, LiveConsentKind.PLACES, null)
        // Both event timestamps are within the allowed client/server clock skew.
        // But the grant is not active at the processing clock yet.
        clock.current = baseTime.minusSeconds(1)
        val event = sampleEvent(occurredAt = baseTime, observedAt = baseTime)
        assertFalse(circles.mayReachCircle(user, circleId, LiveMomentKind.AT_ATTRACTION, baseTime))
        assertEquals(LiveMomentRecordResult.Suppressed(SuppressionReason.NO_CONSENT), recorder.record(event))
        assertTrue(momentRepo.moments.isEmpty())
        assertTrue(momentRepo.outbox.isEmpty())
        clock.current = baseTime
        assertTrue(circles.mayReachCircle(user, circleId, LiveMomentKind.AT_ATTRACTION, baseTime))
        assertTrue(recorder.record(event) is LiveMomentRecordResult.Recorded)
    }

    @Test
    fun `visibility stays ahead of a deleted cursor and aligns the outbox despite earlier processing`() {
        grantAllConsents()
        val first = recorder.record(sampleEvent()) as LiveMomentRecordResult.Recorded
        recorder.undo(user, first.momentId)
        val delayed = recorder.record(sampleEvent(
            placeEntityId = UUID.randomUUID(),
            processedAt = baseTime.minusSeconds(5),
        )) as LiveMomentRecordResult.Recorded
        assertEquals(first.visibleAt.plusNanos(1_000), delayed.visibleAt)
        assertEquals(delayed.visibleAt, momentRepo.outbox.getValue(delayed.outboxId).dueAt)
        assertEquals(baseTime.minusSeconds(5), momentRepo.moments.getValue(delayed.momentId).processedAt)
    }

    @Test
    fun `concurrent insert conflict enqueues no outbox row and records DUPLICATE suppression`() {
        grantAllConsents()
        momentRepo.forceInsertConflict = true

        val result = recorder.record(sampleEvent())
        assertEquals(LiveMomentRecordResult.Suppressed(SuppressionReason.DUPLICATE), result)
        assertTrue(momentRepo.moments.isEmpty())
        assertTrue(momentRepo.outbox.isEmpty())
        assertEquals(
            1,
            momentRepo.suppressions[SuppressionKey(user, localDate, LiveMomentKind.AT_ATTRACTION, SuppressionReason.DUPLICATE)],
        )
    }

    @Test
    fun `permanent key survives soft deletion and duplicate beats no-consent`() {
        grantAllConsents()
        val visitRef = UUID.randomUUID().toString()
        val first = recorder.record(
            sampleEvent(
                kind = LiveMomentKind.NEW_COUNTRY,
                sourceRef = visitRef,
                milestoneRef = null,
            ),
        ) as LiveMomentRecordResult.Recorded

        assertEquals(1, recorder.retract(user, visitRef))
        assertNotNull(momentRepo.moments.getValue(first.momentId).deletedAt)
        assertTrue(momentRepo.outbox.isEmpty())

        // Even after consent is revoked and on a later day, Rule 6 (DUPLICATE) beats Rule 7 (NO_CONSENT).
        circles.revokeAll(user)
        clock.current = baseTime.plus(Duration.ofDays(2))
        val retry = recorder.record(
            sampleEvent(
                kind = LiveMomentKind.NEW_COUNTRY,
                sourceRef = UUID.randomUUID().toString(),
                occurredAt = clock.current.minusSeconds(10),
                observedAt = clock.current,
                date = localDate.plusDays(2),
            ),
        )
        assertEquals(LiveMomentRecordResult.Suppressed(SuppressionReason.DUPLICATE), retry)
        assertEquals(1, momentRepo.moments.size)
        assertTrue(momentRepo.outbox.isEmpty())
    }

    @Test
    fun `retract and undo remove only undrained outbox rows and never cross account boundaries`() {
        grantAllConsents(user)
        grantAllConsents(otherUser)
        val sharedRef = "source-shared-ref"
        val userMoment = recorder.record(sampleEvent(userId = user, sourceRef = sharedRef)) as LiveMomentRecordResult.Recorded
        val otherMoment = recorder.record(sampleEvent(userId = otherUser, sourceRef = sharedRef)) as LiveMomentRecordResult.Recorded

        // Mark user's outbox row as drained to verify already-drained rows are left untouched.
        val drainedOutbox = momentRepo.outbox.values.single { it.momentId == userMoment.momentId }
        momentRepo.outbox[drainedOutbox.id] = drainedOutbox.copy(drainedAt = baseTime.plusSeconds(60))

        assertEquals(1, recorder.retract(user, sharedRef))
        assertNotNull(momentRepo.moments.getValue(userMoment.momentId).deletedAt)
        assertEquals(2, momentRepo.moments.getValue(userMoment.momentId).revision)
        assertTrue(momentRepo.outbox.containsKey(drainedOutbox.id), "Drained outbox history must not be removed")
        assertEquals(null, momentRepo.moments.getValue(otherMoment.momentId).deletedAt, "Another user's moment is untouched")

        // Foreign, already-deleted, and unknown IDs produce the exact same NotFoundException.
        val messages = listOf(otherMoment.momentId, userMoment.momentId, UUID.randomUUID()).map { id ->
            assertThrows(NotFoundException::class.java) { recorder.undo(user, id) }.message
        }
        assertEquals(1, messages.toSet().size)
        assertEquals(null, momentRepo.moments.getValue(otherMoment.momentId).deletedAt)

        // Owner undo of active moment soft-deletes it and removes its undrained outbox row.
        recorder.undo(otherUser, otherMoment.momentId)
        assertNotNull(momentRepo.moments.getValue(otherMoment.momentId).deletedAt)
        assertFalse(momentRepo.outbox.values.any { it.momentId == otherMoment.momentId })
    }

    @Test
    fun `scheduled suppression purge removes rows older than 30 days and keeps exact 30-day boundary`() {
        val scheduled = LiveMomentRecorder::class.java
            .getDeclaredMethod("purgeExpiredSuppressions")
            .getAnnotation(Scheduled::class.java)
        assertNotNull(scheduled, "purgeExpiredSuppressions must carry @Scheduled")
        assertTrue(scheduled.cron.isNotBlank(), "Daily suppression purge must define a cron schedule")

        momentRepo.incrementSuppression(user, localDate.minusDays(31), LiveMomentKind.AT_ATTRACTION, SuppressionReason.NO_CONSENT)
        momentRepo.incrementSuppression(user, localDate.minusDays(30), LiveMomentKind.AT_ATTRACTION, SuppressionReason.NO_CONSENT)
        momentRepo.incrementSuppression(user, localDate, LiveMomentKind.LANDED, SuppressionReason.NOT_LIVE_ORIGIN)

        assertEquals(1, recorder.purgeExpiredSuppressions())
        assertFalse(momentRepo.suppressions.containsKey(SuppressionKey(user, localDate.minusDays(31), LiveMomentKind.AT_ATTRACTION, SuppressionReason.NO_CONSENT)))
        assertTrue(momentRepo.suppressions.containsKey(SuppressionKey(user, localDate.minusDays(30), LiveMomentKind.AT_ATTRACTION, SuppressionReason.NO_CONSENT)))
        assertTrue(momentRepo.suppressions.containsKey(SuppressionKey(user, localDate, LiveMomentKind.LANDED, SuppressionReason.NOT_LIVE_ORIGIN)))
    }

    @Test
    fun `payload enforces valid counts and models expose no coordinate address or flight-number fields`() {
        assertThrows(IllegalArgumentException::class.java) { LiveMomentPayload(ordinal = 0, denominator = 193) }
        assertThrows(IllegalArgumentException::class.java) { LiveMomentPayload(ordinal = 5, denominator = 0) }
        assertThrows(IllegalArgumentException::class.java) { LiveMomentPayload(ordinal = 194, denominator = 193) }
        assertThrows(IllegalArgumentException::class.java) { LiveMomentPayload(count = 0) }

        val forbidden = listOf("lat", "lon", "lng", "coord", "geom", "point", "gps", "address", "street", "flightnumber", "flightno", "pnr")
        val propertyNames = (LiveMomentPayload::class.memberProperties + LiveMomentRecordEvent::class.memberProperties + StoredLiveMoment::class.memberProperties)
            .map { it.name.lowercase() }
        for (name in propertyNames) {
            assertTrue(forbidden.none { name.contains(it) }, "Unexpected sensitive property on live moment model: $name")
        }
    }
}
