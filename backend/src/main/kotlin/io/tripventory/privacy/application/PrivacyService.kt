package io.tripventory.privacy.application

import io.tripventory.achievements.application.AchievementService
import io.tripventory.common.ConflictException
import io.tripventory.common.NotFoundException
import io.tripventory.dashboard.application.OverviewStatsService
import io.tripventory.privacy.domain.RedactedSnapshotGuard
import io.tripventory.privacy.domain.RedactedSnapshotRecord
import io.tripventory.privacy.domain.SnapshotTokenCodec
import io.tripventory.privacy.infrastructure.jdbc.PrivacyRepository
import io.tripventory.shared.api.CreateRedactedSnapshotRequestDto
import io.tripventory.shared.api.CreatedRedactedSnapshotDto
import io.tripventory.shared.api.PrivacyScopeDto
import io.tripventory.shared.api.PrivacyScopeSettingDto
import io.tripventory.shared.api.PrivacySettingsResponseDto
import io.tripventory.shared.api.PrivacySnapshotCodec
import io.tripventory.shared.api.PrivacyVisibilityDto
import io.tripventory.shared.api.PublicRedactedSnapshotDto
import io.tripventory.shared.api.RedactedSnapshotItemDto
import io.tripventory.shared.api.TrophyFamilySnapshotDto
import io.tripventory.shared.api.TrophySnapshotSummaryDto
import io.tripventory.shared.api.WrappedSnapshotSummaryDto
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Duration
import java.time.ZoneOffset
import java.util.UUID
import kotlin.math.roundToLong

interface RedactedSummarySource {
    fun buildWrappedSummary(
        userId: UUID,
        year: Int?,
        timeZoneId: String?,
        acceptLanguage: String?,
        fromWrappedStudio: Boolean,
    ): WrappedSnapshotSummaryDto
    fun buildTrophySummary(userId: UUID): TrophySnapshotSummaryDto
}

@Component
class LiveRedactedSummarySource(
    private val overviewStats: OverviewStatsService,
    private val achievements: AchievementService
) : RedactedSummarySource {

    override fun buildWrappedSummary(
        userId: UUID,
        year: Int?,
        timeZoneId: String?,
        acceptLanguage: String?,
        fromWrappedStudio: Boolean,
    ): WrappedSnapshotSummaryDto {
        val stats = overviewStats.stats(
            userId = userId,
            requestedTimeZone = timeZoneId,
            year = year,
            acceptLanguage = acceptLanguage,
            studioFlightCalendar = fromWrappedStudio && year != null,
        )
        val totalTp = if (year == null) achievements.achievements(userId).totalTp.total else null
        return WrappedSnapshotSummaryDto(
            year = stats.year,
            visitedCountries = stats.visitedCountries,
            totalCountries = stats.totalCountries,
            worldPercent = stats.worldPercent,
            flights = stats.flights,
            distanceKm = stats.distanceKm.roundToLong(),
            airports = stats.airports,
            hoursInAir = stats.minutesInAir / 60L,
            airlines = stats.airlines,
            totalTp = totalTp
        )
    }

    override fun buildTrophySummary(userId: UUID): TrophySnapshotSummaryDto {
        val view = achievements.achievements(userId)
        val resolvedFamilies = view.families.filter { it.resolved }
        val unlockedCount = resolvedFamilies.sumOf { family -> family.tiers.count { it.unlocked } }
        return TrophySnapshotSummaryDto(
            totalTp = view.totalTp.total,
            entityTp = view.totalTp.entityTp,
            trophyBonusTp = view.totalTp.trophyTp,
            unlockedTrophyCount = unlockedCount,
            families = resolvedFamilies.map { family ->
                TrophyFamilySnapshotDto(
                    familyId = family.familyId,
                    collected = family.collected ?: 0,
                    total = family.total,
                    highestTier = family.highest?.name
                )
            }
        )
    }
}

/**
 * Granular `ONLY_ME` visibility engine and revocable redacted snapshot link manager (TV-271, OD-07).
 *
 * Fail-closed invariants:
 * - Every scope defaults to `ONLY_ME` when no explicit setting exists.
 * - Raw data scopes (`FLIGHTS_AND_ROUTES`, `TRIPS_AND_TRACKS`, `PROFILE_SUMMARY`) cannot be widened beyond `ONLY_ME`.
 * - Redacted snapshot links can be created for eligible aggregate scopes (`WRAPPED_SUMMARY`, `TROPHY_CABINET`);
 *   creating a share link automatically enables `SHARE_LINK_SNAPSHOT` for that scope.
 * - Switching a scope back to `ONLY_ME` in Settings immediately revokes all active snapshots for that scope.
 * - Public snapshot resolution fails closed (returns `null` -> 404) if revoked, expired, unknown, or scope is `ONLY_ME`.
 */
@Service
class PrivacyService(
    private val repository: PrivacyRepository,
    private val summarySource: RedactedSummarySource,
    private val clock: Clock = Clock.systemUTC()
) {
    @Transactional(readOnly = true)
    fun effectiveVisibility(userId: UUID, scope: PrivacyScopeDto): PrivacyVisibilityDto {
        if (!scope.supportsRedactedSnapshotLinks) return PrivacyVisibilityDto.ONLY_ME
        return repository.findScope(userId, scope)?.visibility ?: PrivacyVisibilityDto.ONLY_ME
    }

    @Transactional(readOnly = true)
    fun getSettings(userId: UUID): PrivacySettingsResponseDto {
        val stored = repository.findScopes(userId).associateBy { it.scope }
        val scopes = PrivacyScopeDto.entries.map { scope ->
            val record = stored[scope]
            val visibility = if (scope.supportsRedactedSnapshotLinks) {
                record?.visibility ?: PrivacyVisibilityDto.ONLY_ME
            } else {
                PrivacyVisibilityDto.ONLY_ME
            }
            PrivacyScopeSettingDto(
                scope = scope,
                visibility = visibility,
                shareLinkEligible = scope.supportsRedactedSnapshotLinks,
                updatedAt = record?.updatedAt?.toString()
            )
        }
        val activeSnapshots = repository.listActiveSnapshots(userId, clock.instant()).map(::toItemDto)
        return PrivacySettingsResponseDto(
            defaultVisibility = PrivacyVisibilityDto.ONLY_ME,
            scopes = scopes,
            activeSnapshots = activeSnapshots
        )
    }

    @Transactional
    fun updateScope(userId: UUID, scope: PrivacyScopeDto, visibility: PrivacyVisibilityDto): PrivacySettingsResponseDto {
        if (!scope.supportsRedactedSnapshotLinks && visibility != PrivacyVisibilityDto.ONLY_ME) {
            throw IllegalArgumentException(
                "Scope ${scope.name} is strictly locked to ONLY_ME and cannot be shared."
            )
        }
        repository.lockSnapshotConsent(userId)
        val now = clock.instant()
        repository.upsertScope(userId, scope, visibility, now)
        if (visibility == PrivacyVisibilityDto.ONLY_ME) {
            repository.revokeActiveSnapshotsForScope(userId, scope, now)
        }
        return getSettings(userId)
    }

    @Transactional
    fun createRedactedSnapshot(
        userId: UUID,
        request: CreateRedactedSnapshotRequestDto,
        timeZoneId: String? = null,
        acceptLanguage: String? = null,
        fromWrappedStudio: Boolean = false
    ): CreatedRedactedSnapshotDto {
        val scope = request.scope
        if (!scope.supportsRedactedSnapshotLinks) {
            throw IllegalArgumentException(
                "Scope ${scope.name} does not support redacted snapshot links."
            )
        }
        if (request.year != null) {
            require(scope == PrivacyScopeDto.WRAPPED_SUMMARY) {
                "Year filter is only supported for WRAPPED_SUMMARY snapshots."
            }
            require(request.year in 1900..2200) {
                "Year must be between 1900 and 2200."
            }
        }
        if (request.expiresInDays != null) {
            require(request.expiresInDays in 1..365) {
                "Expiry must be between 1 and 365 days."
            }
        }

        // Rechecking under the same lock as updateScope prevents a stale Studio click from re-enabling sharing.
        repository.lockSnapshotConsent(userId)
        val now = clock.instant()
        // Settings' explicit Share retains its existing opt-in behavior.
        // The user can later switch it back to ONLY_ME in Settings to revoke all active links for this scope.
        if (effectiveVisibility(userId, scope) != PrivacyVisibilityDto.SHARE_LINK_SNAPSHOT) {
            if (fromWrappedStudio) throw ConflictException("Turn on sharing for this scope in Privacy settings first.")
            repository.upsertScope(userId, scope, PrivacyVisibilityDto.SHARE_LINK_SNAPSHOT, now)
        }
        val generatedDate = now.atZone(ZoneOffset.UTC).toLocalDate().toString()
        val resolvedTitle = sanitizeTitle(request.title, scope, request.year)

        val publicPayload = when (scope) {
            PrivacyScopeDto.WRAPPED_SUMMARY -> PublicRedactedSnapshotDto(
                scope = scope,
                title = resolvedTitle,
                periodYear = request.year,
                generatedDate = generatedDate,
                wrappedSummary = summarySource.buildWrappedSummary(userId, request.year, timeZoneId, acceptLanguage, fromWrappedStudio)
            )
            PrivacyScopeDto.TROPHY_CABINET -> PublicRedactedSnapshotDto(
                scope = scope,
                title = resolvedTitle,
                periodYear = null,
                generatedDate = generatedDate,
                trophySummary = summarySource.buildTrophySummary(userId)
            )
            else -> throw IllegalArgumentException("Unsupported snapshot scope ${scope.name}.")
        }

        val encodedPayload = PrivacySnapshotCodec.encodePublicSnapshot(publicPayload)
        RedactedSnapshotGuard.assertRedacted(encodedPayload)

        val rawToken = SnapshotTokenCodec.generateToken()
        val record = RedactedSnapshotRecord(
            id = UUID.randomUUID(),
            userId = userId,
            scope = scope,
            tokenHash = SnapshotTokenCodec.sha256Hex(rawToken),
            tokenPrefix = SnapshotTokenCodec.prefixOf(rawToken),
            title = resolvedTitle,
            periodYear = request.year,
            payloadJson = encodedPayload,
            createdAt = now,
            expiresAt = request.expiresInDays?.let { now.plus(Duration.ofDays(it.toLong())) },
            revokedAt = null
        )
        repository.insertSnapshot(record)

        return CreatedRedactedSnapshotDto(
            snapshot = toItemDto(record),
            shareToken = rawToken,
            sharePath = "/api/v1/public/snapshots/$rawToken"
        )
    }

    @Transactional
    fun revokeSnapshot(userId: UUID, snapshotId: UUID) {
        val revoked = repository.revokeSnapshot(userId, snapshotId, clock.instant())
        if (!revoked) {
            throw NotFoundException("Active snapshot not found.")
        }
    }

    /**
     * Resolves a public redacted snapshot token, failing closed (returning `null`) if:
     * - token syntax is invalid or unknown,
     * - snapshot has been revoked or expired, or
     * - the owner's scope is currently `ONLY_ME`.
     */
    @Transactional(readOnly = true)
    fun resolvePublicSnapshot(rawToken: String): PublicRedactedSnapshotDto? {
        val trimmed = rawToken.trim()
        if (!SnapshotTokenCodec.isSyntacticallyValid(trimmed)) return null

        val record = repository.findSnapshotByTokenHash(SnapshotTokenCodec.sha256Hex(trimmed)) ?: return null
        val now = clock.instant()
        if (record.revokedAt != null) return null
        if (record.expiresAt != null && !record.expiresAt.isAfter(now)) return null
        if (effectiveVisibility(record.userId, record.scope) != PrivacyVisibilityDto.SHARE_LINK_SNAPSHOT) return null

        RedactedSnapshotGuard.assertRedacted(record.payloadJson)
        return PrivacySnapshotCodec.decodePublicSnapshot(record.payloadJson)
    }

    private fun sanitizeTitle(raw: String?, scope: PrivacyScopeDto, year: Int?): String {
        val cleaned = raw?.trim()?.takeIf(String::isNotBlank)?.take(120)
        if (cleaned != null) return cleaned
        return when (scope) {
            PrivacyScopeDto.WRAPPED_SUMMARY -> if (year != null) "$year Travel Wrapped" else "Lifetime Travel Wrapped"
            PrivacyScopeDto.TROPHY_CABINET -> "Trophy Cabinet"
            else -> scope.name
        }
    }

    private fun toItemDto(record: RedactedSnapshotRecord): RedactedSnapshotItemDto =
        RedactedSnapshotItemDto(
            id = record.id.toString(),
            scope = record.scope,
            tokenPrefix = record.tokenPrefix,
            title = record.title,
            periodYear = record.periodYear,
            createdAt = record.createdAt.toString(),
            expiresAt = record.expiresAt?.toString(),
            revokedAt = record.revokedAt?.toString()
        )
}
