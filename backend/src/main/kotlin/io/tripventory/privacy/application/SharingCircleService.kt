package io.tripventory.privacy.application

import io.tripventory.common.NotFoundException
import io.tripventory.common.ConflictException
import io.tripventory.privacy.domain.CircleConsentRecord
import io.tripventory.privacy.domain.CircleLinkRecord
import io.tripventory.privacy.domain.SharingCircleRecord
import io.tripventory.privacy.infrastructure.jdbc.SharingCircleRepository
import io.tripventory.shared.api.CircleConsentDto
import io.tripventory.shared.api.CircleLinkDto
import io.tripventory.shared.api.SharingCircleDto
import io.tripventory.shared.api.SharingCirclesResponseDto
import io.tripventory.shared.livemoments.LiveConsentKind
import io.tripventory.shared.livemoments.LiveMomentKind
import io.tripventory.shared.livemoments.consentKindOf
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit
import java.util.UUID

/**
 * Sharing circles and their live-sharing consent (TV-1051, `docs/architecture/LIVE_MOMENTS.md`).
 *
 * Fails closed: without a circle and an active consent for the exact kind, nothing may be shared. Consent is read from
 * the database for every decision, so a revoke counts from the next read.
 */
@Service
class SharingCircleService(
    private val repository: SharingCircleRepository,
    private val clock: Clock = Clock.systemUTC(),
) {
    @Transactional(readOnly = true)
    fun circles(userId: UUID): SharingCirclesResponseDto {
        val active = activeConsents(userId).groupBy { it.circleId }
        val links = repository.openLinks(userId, clock.instant()).groupBy { it.circleId }
        return SharingCirclesResponseDto(
            circles = repository.listCircles(userId).map { toDto(it, active[it.id].orEmpty(), links[it.id].orEmpty()) },
        )
    }

    @Transactional
    fun createCircle(userId: UUID, name: String): SharingCircleDto {
        val cleaned = name.trim()
        require(cleaned.isNotEmpty()) { "Circle name is required." }
        require(cleaned.length <= MAX_NAME_LENGTH) { "Circle name can have at most $MAX_NAME_LENGTH characters." }
        require(cleaned.none(Char::isISOControl)) { "Circle name cannot contain control characters." }
        repository.lockSharing(userId)
        val circle = SharingCircleRecord(UUID.randomUUID(), userId, cleaned, now())
        repository.insertCircle(circle)
        return toDto(circle, emptyList())
    }

    /** Soft delete. Its consents end too, so restoring the circle later never resumes sharing by itself. */
    @Transactional
    fun deleteCircle(userId: UUID, circleId: UUID) {
        repository.lockSharing(userId)
        val now = now()
        if (!repository.softDeleteCircle(userId, circleId, now)) throw circleNotFound()
        repository.revokeConsents(userId, now, circleId)
    }

    /**
     * Grants one kind, or changes the expiry of a consent that is still active; without [expiresAt] an active consent
     * stays as it is, so a repeated request never lengthens or shortens what the owner chose. After an expiry or a revoke a new
     * window starts, so what happened in between is never shared.
     */
    @Transactional
    fun grantConsent(userId: UUID, circleId: UUID, kind: LiveConsentKind, expiresAt: String?): CircleConsentDto {
        repository.lockSharing(userId)
        requireCircle(userId, circleId)
        val now = now()
        val requested = expiresAt?.let { parseExpiry(it, now) }
        val current = activeConsents(userId).firstOrNull { it.circleId == circleId && it.kind == kind }
        if (current != null) {
            if (requested == null) return toDto(current)
            check(repository.updateConsentExpiry(userId, current.id, requested)) { "The consent changed under the sharing lock" }
            return toDto(current.copy(expiresAt = requested))
        }
        repository.revokeConsents(userId, now, circleId, kind) // Closes an expired row, if there is one.
        val granted = CircleConsentRecord(UUID.randomUUID(), circleId, kind, now, requested ?: now.plus(DEFAULT_CONSENT))
        repository.insertConsent(granted)
        return toDto(granted)
    }

    /** Changes existing active windows atomically under the same per-owner lock as revocation.
     * A stale snapshot (including expiry, revoke or a newly granted kind) cannot create a new window.
     */
    @Transactional
    fun updateActiveExpiry(userId: UUID, circleId: UUID, expiresAt: String, expected: List<CircleConsentDto>) {
        require(expected.isNotEmpty() && expected.size <= LiveConsentKind.entries.size &&
            expected.map { it.kind }.toSet().size == expected.size && expected.all { !it.id.isNullOrBlank() }) {
            "An exact active consent snapshot is required."
        }
        repository.lockSharing(userId)
        requireCircle(userId, circleId)
        val now = now()
        val requested = parseExpiry(expiresAt, now)
        val active = repository.openConsents(userId).filter {
            it.circleId == circleId && !it.grantedAt.isAfter(now) && it.expiresAt.isAfter(now)
        }
        if (active.map(::toDto).toSet() != expected.toSet()) throw ConflictException("The active consents changed. Reload and try again.")
        active.forEach { consent ->
            check(repository.updateConsentExpiry(userId, consent.id, requested)) { "The consent changed under the sharing lock" }
        }
    }

    /** Repeating a revoke is fine; only an unknown circle is an error. */
    @Transactional
    fun revokeConsent(userId: UUID, circleId: UUID, kind: LiveConsentKind) {
        repository.lockSharing(userId)
        requireCircle(userId, circleId)
        repository.revokeConsents(userId, now(), circleId, kind)
    }

    @Transactional
    fun revokeAll(userId: UUID) {
        repository.lockSharing(userId)
        val at = now()
        repository.revokeConsents(userId, at)
        repository.revokeAllLinks(userId, at)
    }

    /** Kinds that at least one circle may receive now, for `LiveMomentState.consentedKinds`. */
    @Transactional(readOnly = true)
    fun consentedKinds(userId: UUID): Set<LiveConsentKind> = activeConsents(userId).mapTo(mutableSetOf()) { it.kind }

    /** Kinds that at least one circle may receive now and whose active window covers the occurrence. */
    @Transactional(readOnly = true)
    fun consentedKinds(userId: UUID, occurredAt: Instant): Set<LiveConsentKind> =
        activeConsents(userId).filter { coversOccurrence(it, occurredAt) }.mapTo(mutableSetOf()) { it.kind }

    /** Names of circles whose consent covers the event, using the same real-time and event-time gate as delivery. */
    @Transactional(readOnly = true)
    fun consentedCircleNames(userId: UUID, kind: LiveConsentKind, occurredAt: Instant): List<String> {
        val eligibleIds = eligibleConsents(userId, kind, occurredAt).mapTo(mutableSetOf()) { it.circleId }
        if (eligibleIds.isEmpty()) return emptyList()
        return repository.listCircles(userId).filter { it.id in eligibleIds }.map { it.name }
    }

    /** The gate for one moment and one circle: consent is active now and already was when the moment happened. */
    @Transactional(readOnly = true)
    fun mayReachCircle(userId: UUID, circleId: UUID, moment: LiveMomentKind, occurredAt: Instant): Boolean {
        return eligibleConsents(userId, consentKindOf(moment), occurredAt).any { it.circleId == circleId }
    }

    private fun eligibleConsents(userId: UUID, kind: LiveConsentKind, occurredAt: Instant): List<CircleConsentRecord> =
        activeConsents(userId).filter {
            it.kind == kind && coversOccurrence(it, occurredAt)
        }

    private fun coversOccurrence(consent: CircleConsentRecord, occurredAt: Instant): Boolean =
        !occurredAt.isBefore(consent.grantedAt) && occurredAt.isBefore(consent.expiresAt)

    private fun activeConsents(userId: UUID): List<CircleConsentRecord> {
        val now = clock.instant()
        return repository.openConsents(userId).filter { !it.grantedAt.isAfter(now) && it.expiresAt.isAfter(now) }
    }

    private fun parseExpiry(requested: String, now: Instant): Instant {
        val expiry = try {
            Instant.parse(requested.trim()).truncatedTo(ChronoUnit.MILLIS)
        } catch (_: DateTimeParseException) {
            throw IllegalArgumentException("expiresAt must be an ISO-8601 instant.")
        }
        require(expiry.isAfter(now)) { "expiresAt must be in the future." }
        val latest = now.plus(MAX_CONSENT)
        // A device clock slightly ahead must not fail a "30 days" choice; it still never gets more than 30 days.
        require(!expiry.isAfter(latest.plus(CLOCK_TOLERANCE))) { "expiresAt can be at most ${MAX_CONSENT.toDays()} days ahead." }
        return minOf(expiry, latest)
    }

    private fun requireCircle(userId: UUID, circleId: UUID) {
        if (!repository.circleExists(userId, circleId)) throw circleNotFound()
    }

    /** Unknown, deleted and foreign circles are indistinguishable. */
    private fun circleNotFound() = NotFoundException("Sharing circle not found.")

    private fun now(): Instant = clock.instant().truncatedTo(ChronoUnit.MILLIS)

    private fun toDto(
        circle: SharingCircleRecord,
        consents: List<CircleConsentRecord>,
        links: List<CircleLinkRecord> = emptyList(),
    ) = SharingCircleDto(
        id = circle.id.toString(),
        name = circle.name,
        createdAt = circle.createdAt.toString(),
        consents = consents.sortedBy { it.kind }.map(::toDto),
        links = links.map { CircleLinkDto(it.id.toString(), it.createdAt.toString(), it.expiresAt.toString()) },
    )

    private fun toDto(consent: CircleConsentRecord) =
        CircleConsentDto(consent.kind, consent.grantedAt.toString(), consent.expiresAt.toString(), consent.id.toString())

    private companion object {
        const val MAX_NAME_LENGTH = 60
        val DEFAULT_CONSENT: Duration = Duration.ofDays(14)
        val MAX_CONSENT: Duration = Duration.ofDays(30)
        val CLOCK_TOLERANCE: Duration = Duration.ofMinutes(5)
    }
}
