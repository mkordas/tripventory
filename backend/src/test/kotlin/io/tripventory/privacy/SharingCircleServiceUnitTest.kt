package io.tripventory.privacy

import io.tripventory.common.NotFoundException
import io.tripventory.common.ConflictException
import io.tripventory.privacy.application.SharingCircleService
import io.tripventory.privacy.domain.CircleConsentRecord
import io.tripventory.privacy.domain.CircleLinkRecord
import io.tripventory.privacy.domain.SharingCircleRecord
import io.tripventory.privacy.infrastructure.jdbc.SharingCircleRepository
import io.tripventory.shared.api.PrivacyVisibilityDto
import io.tripventory.shared.livemoments.LiveConsentKind
import io.tripventory.shared.livemoments.LiveMomentKind
import io.tripventory.shared.livemoments.consentKindOf
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID

/** TV-1051: circles and consent fail closed. */
class SharingCircleServiceUnitTest {
    private class MutableClock(var current: Instant) : Clock() {
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId) = this
        override fun instant(): Instant = current
    }

    private class InMemoryRepository : SharingCircleRepository {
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
        override fun insertConsent(consent: CircleConsentRecord) {
            check(consents.values.none { it.id !in revoked && it.circleId == consent.circleId && it.kind == consent.kind })
            consents[consent.id] = consent
        }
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

    private val start: Instant = Instant.parse("2026-07-01T10:00:00Z")
    private val clock = MutableClock(start)
    private val repository = InMemoryRepository()
    private val service = SharingCircleService(repository, clock)
    private val user = UUID.randomUUID()
    private val stranger = UUID.randomUUID()

    private fun circle(owner: UUID = user, name: String = "Family"): UUID = UUID.fromString(service.createCircle(owner, name).id)
    private fun days(count: Long) = start.plus(Duration.ofDays(count))

    @Test
    fun `without consent nothing reaches a circle`() {
        assertTrue(service.circles(user).circles.isEmpty())
        assertEquals(PrivacyVisibilityDto.ONLY_ME, service.circles(user).defaultVisibility)
        val id = circle()
        assertTrue(service.circles(user).circles.single().consents.isEmpty())
        assertTrue(service.consentedKinds(user).isEmpty())
        LiveMomentKind.entries.forEach { assertFalse(service.mayReachCircle(user, id, it, start), it.name) }
    }

    @Test
    fun `each kind opens only its own moments and the sensitive kinds stay off`() {
        LiveConsentKind.entries.forEach { granted ->
            val id = circle(name = granted.name)
            service.grantConsent(user, id, granted, null)
            LiveMomentKind.entries.forEach { moment ->
                assertEquals(consentKindOf(moment) == granted, service.mayReachCircle(user, id, moment, start), "$granted/$moment")
            }
            service.deleteCircle(user, id)
        }
        val id = circle()
        listOf(LiveConsentKind.PLACES, LiveConsentKind.FLIGHTS, LiveConsentKind.COLLECTIBLES)
            .forEach { service.grantConsent(user, id, it, null) }
        val kinds = service.consentedKinds(user)
        assertFalse(LiveConsentKind.UPCOMING in kinds || LiveConsentKind.NOTIFICATION_DETAIL in kinds)
    }

    @Test
    fun `consent of one circle does not open another`() {
        val family = circle()
        val friends = circle(name = "Friends")
        service.grantConsent(user, family, LiveConsentKind.PLACES, null)
        assertTrue(service.mayReachCircle(user, family, LiveMomentKind.AT_ATTRACTION, start))
        assertFalse(service.mayReachCircle(user, friends, LiveMomentKind.AT_ATTRACTION, start))
    }

    @Test
    fun `expiry defaults to 14 days and never exceeds 30`() {
        val id = circle()
        fun grant(expiresAt: String?) = service.grantConsent(user, id, LiveConsentKind.PLACES, expiresAt).expiresAt
        assertEquals(days(14).toString(), grant(null))
        assertEquals(days(3).toString(), grant(days(3).toString()))
        assertEquals(days(3).toString(), grant(null), "a repeated request keeps what the owner chose")
        assertEquals(days(30).toString(), grant(days(30).toString()))
        assertEquals(days(30).toString(), grant(days(30).plusSeconds(120).toString()), "a fast device clock is clamped")
        listOf(days(30).plusSeconds(301).toString(), start.toString(), days(-1).toString(), "tomorrow", "").forEach {
            assertThrows(IllegalArgumentException::class.java, { grant(it) }, it)
        }
        assertEquals(days(30).toString(), service.circles(user).circles.single().consents.single().expiresAt, "a refused change keeps the old one")
    }

    @Test
    fun `an expired consent is off at its exact end`() {
        val id = circle()
        service.grantConsent(user, id, LiveConsentKind.PLACES, days(1).toString())
        clock.current = days(1).minusMillis(1)
        assertTrue(service.mayReachCircle(user, id, LiveMomentKind.AT_ATTRACTION, start))
        clock.current = days(1)
        assertFalse(service.mayReachCircle(user, id, LiveMomentKind.AT_ATTRACTION, start))
        assertTrue(service.consentedKinds(user).isEmpty())
        assertTrue(service.circles(user).circles.single().consents.isEmpty())
    }

    @Test
    fun `extending keeps the window but a new grant never covers the gap`() {
        val id = circle()
        fun visible(at: Instant) = service.mayReachCircle(user, id, LiveMomentKind.LANDED, at)
        service.grantConsent(user, id, LiveConsentKind.FLIGHTS, days(5).toString())
        clock.current = days(3)
        service.grantConsent(user, id, LiveConsentKind.FLIGHTS, days(10).toString())
        assertTrue(visible(days(1)), "still the same consent")
        assertFalse(visible(start.minusMillis(1)), "before the first grant")

        clock.current = days(12)
        service.grantConsent(user, id, LiveConsentKind.FLIGHTS, null)
        assertFalse(visible(days(1)))
        assertFalse(visible(days(11)))
        assertTrue(visible(days(12)))

        service.revokeConsent(user, id, LiveConsentKind.FLIGHTS)
        clock.current = days(13)
        service.grantConsent(user, id, LiveConsentKind.FLIGHTS, null)
        assertFalse(visible(days(12)), "revoked in between")
    }

    @Test
    fun `expiry edit changes only the exact active set atomically and never revives a grant`() {
        val id = circle()
        val places = service.grantConsent(user, id, LiveConsentKind.PLACES, days(1).toString())
        val flights = service.grantConsent(user, id, LiveConsentKind.FLIGHTS, days(3).toString())
        val snapshot = listOf(places, flights)
        service.updateActiveExpiry(user, id, days(2).toString(), snapshot)
        val changed = service.circles(user).circles.single().consents
        assertTrue(changed.all { it.expiresAt == days(2).toString() })
        assertEquals(snapshot.map { it.id }.toSet(), changed.map { it.id }.toSet())
        assertThrows(ConflictException::class.java) { service.updateActiveExpiry(user, id, days(4).toString(), snapshot) }
        assertEquals(changed, service.circles(user).circles.single().consents)
        service.revokeConsent(user, id, LiveConsentKind.PLACES)
        assertThrows(ConflictException::class.java) { service.updateActiveExpiry(user, id, days(4).toString(), changed) }
        assertEquals(listOf(LiveConsentKind.FLIGHTS), service.circles(user).circles.single().consents.map { it.kind })
        assertEquals(days(2).toString(), service.circles(user).circles.single().consents.single().expiresAt)
        clock.current = days(2)
        assertThrows(ConflictException::class.java) { service.updateActiveExpiry(user, id, days(4).toString(), changed) }
        assertTrue(service.consentedKinds(user).isEmpty())
        val replacement = service.grantConsent(user, id, LiveConsentKind.FLIGHTS, days(4).toString())
        assertThrows(ConflictException::class.java) { service.updateActiveExpiry(user, id, days(5).toString(), changed) }
        assertEquals(listOf(replacement), service.circles(user).circles.single().consents)
    }

    @Test
    fun `revokes count from the next read`() {
        val family = circle()
        val friends = circle(name = "Friends")
        for (id in listOf(family, friends)) for (kind in LiveConsentKind.entries) service.grantConsent(user, id, kind, null)
        val other = circle(stranger)
        service.grantConsent(stranger, other, LiveConsentKind.PLACES, null)

        service.revokeConsent(user, family, LiveConsentKind.PLACES)
        service.revokeConsent(user, family, LiveConsentKind.PLACES)
        assertFalse(service.mayReachCircle(user, family, LiveMomentKind.ARRIVED_CITY, start))
        assertTrue(service.mayReachCircle(user, family, LiveMomentKind.LANDED, start))
        assertTrue(service.mayReachCircle(user, friends, LiveMomentKind.ARRIVED_CITY, start))

        service.revokeAll(user)
        assertTrue(service.consentedKinds(user).isEmpty())
        assertEquals(2, service.circles(user).circles.size, "circles stay")
        assertEquals(setOf(LiveConsentKind.PLACES), service.consentedKinds(stranger), "another account is untouched")
    }

    @Test
    fun `a deleted circle shares nothing and its consents are closed`() {
        val id = circle()
        service.grantConsent(user, id, LiveConsentKind.PLACES, null)
        service.deleteCircle(user, id)
        assertTrue(service.circles(user).circles.isEmpty())
        assertFalse(service.mayReachCircle(user, id, LiveMomentKind.AT_ATTRACTION, start))
        repository.deleted.clear() // Restored.
        assertFalse(service.mayReachCircle(user, id, LiveMomentKind.AT_ATTRACTION, start))
    }

    @Test
    fun `foreign, deleted and unknown circles are equally not found`() {
        val foreign = circle(stranger)
        service.grantConsent(stranger, foreign, LiveConsentKind.PLACES, null)
        val gone = circle().also { service.deleteCircle(user, it) }
        val messages = listOf(foreign, gone, UUID.randomUUID()).flatMap { id ->
            listOf<() -> Unit>(
                { service.deleteCircle(user, id) },
                { service.grantConsent(user, id, LiveConsentKind.PLACES, null) },
                { service.revokeConsent(user, id, LiveConsentKind.PLACES) },
            ).map { call -> assertThrows(NotFoundException::class.java) { call() }.message }
        }
        assertEquals(1, messages.toSet().size)
        assertFalse(service.mayReachCircle(user, foreign, LiveMomentKind.AT_ATTRACTION, start))
        assertTrue(service.mayReachCircle(stranger, foreign, LiveMomentKind.AT_ATTRACTION, start))
    }

    @Test
    fun `circle names are trimmed and bounded`() {
        assertEquals("Family", service.createCircle(user, "  Family ").name)
        assertEquals(60, service.createCircle(user, "ł".repeat(60)).name.length)
        listOf("", "   ", "x".repeat(61), "a\nb").forEach {
            assertThrows(IllegalArgumentException::class.java) { service.createCircle(user, it) }
        }
    }
}
