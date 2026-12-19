package io.tripventory.privacy

import io.tripventory.common.ConflictException
import io.tripventory.common.NotFoundException
import io.tripventory.privacy.application.PrivacyService
import io.tripventory.privacy.application.RedactedSummarySource
import io.tripventory.privacy.domain.PrivacyScopeRecord
import io.tripventory.privacy.domain.RedactedSnapshotGuard
import io.tripventory.privacy.domain.RedactedSnapshotRecord
import io.tripventory.privacy.infrastructure.jdbc.PrivacyRepository
import io.tripventory.shared.api.CreateRedactedSnapshotRequestDto
import io.tripventory.shared.api.PrivacyScopeDto
import io.tripventory.shared.api.PrivacyVisibilityDto
import io.tripventory.shared.api.TrophyFamilySnapshotDto
import io.tripventory.shared.api.TrophySnapshotSummaryDto
import io.tripventory.shared.api.WrappedSnapshotSummaryDto
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

class PrivacyServiceUnitTest {

    private class MutableClock(var current: Instant) : Clock() {
        override fun getZone() = ZoneOffset.UTC
        override fun withZone(zone: java.time.ZoneId) = this
        override fun instant(): Instant = current
    }

    private class InMemoryPrivacyRepository : PrivacyRepository {
        override fun lockSnapshotConsent(userId: UUID) = Unit

        val scopes = linkedMapOf<Pair<UUID, PrivacyScopeDto>, PrivacyScopeRecord>()
        val snapshots = linkedMapOf<UUID, RedactedSnapshotRecord>()

        override fun findScopes(userId: UUID): List<PrivacyScopeRecord> =
            scopes.values.filter { it.userId == userId }

        override fun findScope(userId: UUID, scope: PrivacyScopeDto): PrivacyScopeRecord? =
            scopes[userId to scope]

        override fun upsertScope(
            userId: UUID,
            scope: PrivacyScopeDto,
            visibility: PrivacyVisibilityDto,
            updatedAt: Instant
        ) {
            scopes[userId to scope] = PrivacyScopeRecord(userId, scope, visibility, updatedAt)
        }

        override fun insertSnapshot(record: RedactedSnapshotRecord) {
            snapshots[record.id] = record
        }

        override fun listActiveSnapshots(userId: UUID, now: Instant): List<RedactedSnapshotRecord> =
            snapshots.values
                .filter { it.userId == userId && it.revokedAt == null && (it.expiresAt == null || it.expiresAt.isAfter(now)) }
                .sortedByDescending { it.createdAt }

        override fun findSnapshotByTokenHash(tokenHash: String): RedactedSnapshotRecord? =
            snapshots.values.firstOrNull { it.tokenHash == tokenHash }

        override fun revokeSnapshot(userId: UUID, snapshotId: UUID, revokedAt: Instant): Boolean {
            val existing = snapshots[snapshotId] ?: return false
            if (existing.userId != userId || existing.revokedAt != null) return false
            snapshots[snapshotId] = existing.copy(revokedAt = revokedAt)
            return true
        }

        override fun revokeActiveSnapshotsForScope(userId: UUID, scope: PrivacyScopeDto, revokedAt: Instant): Int {
            var count = 0
            snapshots.values.filter { it.userId == userId && it.scope == scope && it.revokedAt == null }.forEach {
                snapshots[it.id] = it.copy(revokedAt = revokedAt)
                count++
            }
            return count
        }
    }

    private val fakeSummaries = object : RedactedSummarySource {
        override fun buildWrappedSummary(
            userId: UUID,
            year: Int?,
            timeZoneId: String?,
            acceptLanguage: String?,
            fromWrappedStudio: Boolean,
        ) = WrappedSnapshotSummaryDto(
            year = year,
            visitedCountries = 42,
            totalCountries = 193,
            worldPercent = 21.8,
            flights = 88,
            distanceKm = 142_500L,
            airports = 31,
            hoursInAir = 196L,
            airlines = 14,
            totalTp = if (year == null) 3450 else null
        )

        override fun buildTrophySummary(userId: UUID) = TrophySnapshotSummaryDto(
            totalTp = 3450,
            entityTp = 2900,
            trophyBonusTp = 550,
            unlockedTrophyCount = 7,
            families = listOf(
                TrophyFamilySnapshotDto(
                    familyId = "un_193",
                    collected = 42,
                    total = 193,
                    highestTier = "RARE"
                )
            )
        )
    }

    @Test
    fun `studio does not recreate consent after another client revokes it`() {
        val user = UUID.randomUUID()
        val repo = InMemoryPrivacyRepository()
        val service = PrivacyService(repo, fakeSummaries)
        val scope = PrivacyScopeDto.WRAPPED_SUMMARY
        val request = CreateRedactedSnapshotRequestDto(scope, year = 2025)
        assertThrows(ConflictException::class.java) {
            service.createRedactedSnapshot(user, request, fromWrappedStudio = true)
        }
        assertTrue(repo.snapshots.isEmpty())
        service.updateScope(user, scope, PrivacyVisibilityDto.SHARE_LINK_SNAPSHOT)
        val first = service.createRedactedSnapshot(user, request, fromWrappedStudio = true)
        assertNotNull(service.resolvePublicSnapshot(first.shareToken))
        service.updateScope(user, scope, PrivacyVisibilityDto.ONLY_ME)
        assertThrows(ConflictException::class.java) {
            service.createRedactedSnapshot(user, request, fromWrappedStudio = true)
        }
        assertEquals(PrivacyVisibilityDto.ONLY_ME, service.effectiveVisibility(user, scope))
        assertEquals(1, repo.snapshots.size)
        assertNull(service.resolvePublicSnapshot(first.shareToken))
    }

    @Test
    fun `defaults all scopes to ONLY_ME fail-closed`() {
        val repo = InMemoryPrivacyRepository()
        val clock = MutableClock(Instant.parse("2026-06-01T12:00:00Z"))
        val service = PrivacyService(repo, fakeSummaries, clock)
        val userId = UUID.randomUUID()

        val settings = service.getSettings(userId)

        assertEquals(PrivacyVisibilityDto.ONLY_ME, settings.defaultVisibility)
        assertEquals(PrivacyScopeDto.entries.size, settings.scopes.size)
        assertTrue(settings.scopes.all { it.visibility == PrivacyVisibilityDto.ONLY_ME })
        assertTrue(settings.activeSnapshots.isEmpty())
    }

    @Test
    fun `rejects widening raw data scopes beyond ONLY_ME`() {
        val repo = InMemoryPrivacyRepository()
        val clock = MutableClock(Instant.parse("2026-06-01T12:00:00Z"))
        val service = PrivacyService(repo, fakeSummaries, clock)
        val userId = UUID.randomUUID()

        for (lockedScope in listOf(
            PrivacyScopeDto.FLIGHTS_AND_ROUTES,
            PrivacyScopeDto.TRIPS_AND_TRACKS,
            PrivacyScopeDto.PROFILE_SUMMARY
        )) {
            assertThrows(IllegalArgumentException::class.java) {
                service.updateScope(userId, lockedScope, PrivacyVisibilityDto.SHARE_LINK_SNAPSHOT)
            }
            assertEquals(PrivacyVisibilityDto.ONLY_ME, service.effectiveVisibility(userId, lockedScope))
        }
    }

    @Test
    fun `creating snapshot from ONLY_ME auto-enables eligible scope and resolves publicly`() {
        val repo = InMemoryPrivacyRepository()
        val clock = MutableClock(Instant.parse("2026-06-01T12:00:00Z"))
        val service = PrivacyService(repo, fakeSummaries, clock)
        val userId = UUID.randomUUID()

        // Raw scopes still cannot be shared.
        assertThrows(IllegalArgumentException::class.java) {
            service.createRedactedSnapshot(
                userId,
                CreateRedactedSnapshotRequestDto(scope = PrivacyScopeDto.FLIGHTS_AND_ROUTES)
            )
        }

        // Scope starts ONLY_ME; pressing Share automatically enables SHARE_LINK_SNAPSHOT for that scope.
        assertEquals(PrivacyVisibilityDto.ONLY_ME, service.effectiveVisibility(userId, PrivacyScopeDto.WRAPPED_SUMMARY))
        val created = service.createRedactedSnapshot(
            userId,
            CreateRedactedSnapshotRequestDto(scope = PrivacyScopeDto.WRAPPED_SUMMARY, year = 2026, expiresInDays = 7)
        )

        assertEquals(
            PrivacyVisibilityDto.SHARE_LINK_SNAPSHOT,
            service.effectiveVisibility(userId, PrivacyScopeDto.WRAPPED_SUMMARY)
        )
        assertTrue(created.shareToken.startsWith("tvs_snap_"))
        val resolved = service.resolvePublicSnapshot(created.shareToken)
        assertNotNull(resolved)
        assertEquals(PrivacyScopeDto.WRAPPED_SUMMARY, resolved!!.scope)
        assertEquals("2026-06-01", resolved.generatedDate)
        assertEquals(42, resolved.wrappedSummary?.visitedCountries)
        assertEquals(88, resolved.wrappedSummary?.flights)
        assertNull(resolved.trophySummary)
    }

    @Test
    fun `revoking snapshot or returning scope to ONLY_ME immediately invalidates token`() {
        val repo = InMemoryPrivacyRepository()
        val clock = MutableClock(Instant.parse("2026-06-01T12:00:00Z"))
        val service = PrivacyService(repo, fakeSummaries, clock)
        val userId = UUID.randomUUID()
        val otherUserId = UUID.randomUUID()

        service.updateScope(userId, PrivacyScopeDto.TROPHY_CABINET, PrivacyVisibilityDto.SHARE_LINK_SNAPSHOT)
        val first = service.createRedactedSnapshot(
            userId,
            CreateRedactedSnapshotRequestDto(scope = PrivacyScopeDto.TROPHY_CABINET)
        )
        val second = service.createRedactedSnapshot(
            userId,
            CreateRedactedSnapshotRequestDto(scope = PrivacyScopeDto.TROPHY_CABINET)
        )

        // Another user cannot revoke someone else's snapshot.
        assertThrows(NotFoundException::class.java) {
            service.revokeSnapshot(otherUserId, UUID.fromString(first.snapshot.id))
        }
        assertNotNull(service.resolvePublicSnapshot(first.shareToken))

        // Owner revokes first snapshot; second remains active.
        service.revokeSnapshot(userId, UUID.fromString(first.snapshot.id))
        assertNull(service.resolvePublicSnapshot(first.shareToken))
        assertNotNull(service.resolvePublicSnapshot(second.shareToken))

        // Switching scope back to ONLY_ME immediately revokes remaining active snapshots for that scope.
        val updated = service.updateScope(userId, PrivacyScopeDto.TROPHY_CABINET, PrivacyVisibilityDto.ONLY_ME)
        assertNull(service.resolvePublicSnapshot(second.shareToken))
        assertTrue(updated.activeSnapshots.isEmpty())
    }

    @Test
    fun `expired snapshot fails closed`() {
        val repo = InMemoryPrivacyRepository()
        val clock = MutableClock(Instant.parse("2026-06-01T12:00:00Z"))
        val service = PrivacyService(repo, fakeSummaries, clock)
        val userId = UUID.randomUUID()

        service.updateScope(userId, PrivacyScopeDto.WRAPPED_SUMMARY, PrivacyVisibilityDto.SHARE_LINK_SNAPSHOT)
        val created = service.createRedactedSnapshot(
            userId,
            CreateRedactedSnapshotRequestDto(scope = PrivacyScopeDto.WRAPPED_SUMMARY, expiresInDays = 1)
        )

        assertNotNull(service.resolvePublicSnapshot(created.shareToken))
        clock.current = Instant.parse("2026-06-02T12:00:00Z")
        assertNull(service.resolvePublicSnapshot(created.shareToken))
        assertFalse(service.getSettings(userId).activeSnapshots.any { it.id == created.snapshot.id })
    }

    @Test
    fun `redaction guard rejects forbidden raw fields and exact timestamps`() {
        assertThrows(IllegalArgumentException::class.java) {
            RedactedSnapshotGuard.assertRedacted("""{"flightNumber":"LO123"}""")
        }
        assertThrows(IllegalArgumentException::class.java) {
            RedactedSnapshotGuard.assertRedacted("""{"bookingCode":"ABC123"}""")
        }
        assertThrows(IllegalArgumentException::class.java) {
            RedactedSnapshotGuard.assertRedacted("""{"latitude":52.2297,"longitude":21.0122}""")
        }
        assertThrows(IllegalArgumentException::class.java) {
            RedactedSnapshotGuard.assertRedacted("""{"generatedAt":"2026-06-01T14:25:00Z"}""")
        }
        assertThrows(IllegalArgumentException::class.java) {
            RedactedSnapshotGuard.assertRedacted("""{"evidenceIds":["PL","FR"]}""")
        }
    }
}
