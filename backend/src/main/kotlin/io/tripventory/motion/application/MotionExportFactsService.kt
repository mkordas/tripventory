package io.tripventory.motion.application

import io.tripventory.achievements.application.AchievementService
import io.tripventory.common.ConflictException
import io.tripventory.countries.application.CountryCatalogService
import io.tripventory.motion.infrastructure.jdbc.JdbcMotionFlightFacts
import io.tripventory.shared.domain.motion.MotionFactLimits
import io.tripventory.shared.domain.motion.MotionFactSnapshot
import io.tripventory.shared.domain.motion.MotionFactValidator
import io.tripventory.shared.domain.motion.MotionFactValue
import io.tripventory.shared.domain.motion.MotionLimits
import io.tripventory.shared.domain.wrapped.WrappedCountry
import io.tripventory.shared.domain.wrapped.WrappedCountryDefinition
import io.tripventory.shared.domain.wrapped.WrappedInput
import io.tripventory.shared.domain.wrapped.WrappedMotionCoverage
import io.tripventory.shared.domain.wrapped.WrappedMotionSnapshot
import io.tripventory.shared.domain.wrapped.WrappedReadCoverage
import io.tripventory.shared.domain.wrapped.WrappedSetProgress
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.security.MessageDigest
import java.util.HexFormat
import java.util.UUID

data class MotionExportFacts internal constructor(
    val snapshot: MotionFactSnapshot,
    val privacySnapshotHash: String,
    val timeZonePolicy: String,
    val rulesVersion: String,
    val catalogueVersion: String
)

@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
class MotionExportFactsService(
    private val flights: JdbcMotionFlightFacts,
    private val countries: CountryCatalogService,
    private val achievements: AchievementService,
    private val stories: MotionStoryContextService,
    @Value("\${tripventory.motion.catalogue-version:catalogue-2026.12}")
    private val catalogueVersion: String
) {
    init {
        require(catalogueVersion.startsWith("catalogue-") && MotionFactLimits.versionPattern.matches(catalogueVersion))
    }

    /** Build the redacted personal preview from one committed database snapshot. */
    fun preview(ownerId: UUID, year: Int?, locale: String): MotionExportFacts = resolve(ownerId, year, locale, null, null)

    fun preview(ownerId: UUID, year: Int?, locale: String, context: String?, ref: String?): MotionExportFacts =
        resolve(ownerId, year, locale, context, ref)

    /** Revision and export callers must submit the server hash the owner approved and only reference known facts. */
    fun requireConfirmed(
        ownerId: UUID, year: Int?, locale: String, approvedHash: String, factIds: Set<String>
    ): MotionExportFacts = requireConfirmed(ownerId, year, locale, approvedHash, factIds, null, null)

    fun requireConfirmed(
        ownerId: UUID, year: Int?, locale: String, approvedHash: String, factIds: Set<String>,
        context: String?, ref: String?,
    ): MotionExportFacts {
        require(hashPattern.matches(approvedHash)) { "An approved Motion preview hash is required" }
        require(factIds.size <= MotionFactLimits.MAX_FACTS && factIds.all(MotionFactLimits.idPattern::matches)) {
            "Invalid Motion fact references"
        }
        val resolved = resolve(ownerId, year, locale, context, ref)
        if (resolved.privacySnapshotHash != approvedHash) {
            throw ConflictException("Motion facts changed. Preview and confirm the current facts again.", "motion_facts_changed")
        }
        val eligible = resolved.snapshot.facts.filter { it.value != MotionFactValue.Unknown }.mapTo(hashSetOf()) { it.id }
        require(eligible.containsAll(factIds)) { "Motion fact is unknown or not approved for personal export" }
        return resolved
    }

    private fun resolve(ownerId: UUID, year: Int?, locale: String, context: String?, ref: String?): MotionExportFacts {
        require(year == null || year in 1900..2200) { "Year must be between 1900 and 2200" }
        require(locale in MotionLimits.locales) { "Unsupported Motion locale" }
        val story = stories.resolve(ownerId, context, ref, year)
        val scopedYear = if (story.kind == io.tripventory.shared.domain.motion.StoryContextKind.YEAR) story.year else year.takeIf {
            story.kind == io.tripventory.shared.domain.motion.StoryContextKind.LIFETIME || context.isNullOrBlank()
        }
        val periodInput = if (scopedYear == null) lifetimeInput(ownerId) else WrappedInput()
        val input = periodInput.copy(
            flights = flights.timedFlownSegments(ownerId, scopedYear),
            motionCoverage = periodInput.motionCoverage.copy(timedFlights = WrappedReadCoverage.SUPPLIED)
        )
        val snapshot = WrappedMotionSnapshot.buildExportFacts(input, scopedYear, locale, catalogueVersion)
        // The canonical snapshot includes the redaction preset and fact values. Bind approval to the owner
        // and methodology as well, even when two accounts' redacted previews are byte-for-byte identical.
        val snapshotHash = MotionFactValidator.hash(snapshot)
        val contextual = story.kind != io.tripventory.shared.domain.motion.StoryContextKind.LIFETIME &&
            story.kind != io.tripventory.shared.domain.motion.StoryContextKind.YEAR
        val bound = if (!contextual) snapshotHash else "$snapshotHash\u0000${story.kind}\u0000${story.ref.orEmpty()}\u0000${story.year ?: ""}"
        val hash = motionApprovalHash(ownerId, TIME_ZONE_POLICY, RULES_VERSION, catalogueVersion, bound)
        return MotionExportFacts(snapshot, hash, TIME_ZONE_POLICY, RULES_VERSION, catalogueVersion)
    }

    private fun lifetimeInput(ownerId: UUID): WrappedInput {
        val progress = countries.progress(ownerId, null)
        val included = progress.categoryProgress.filter { it.included }.mapTo(mutableSetOf()) { it.code }
        val listed = progress.countries.filter { it.counts(included) }
        val resolvedFamilies = achievements.achievements(ownerId).families.filter { it.resolved }
        return WrappedInput(
            // Only the list size enters the motion facts. Supply no name, date, or map fields.
            countries = List(listed.count { it.visited }) { WrappedCountry(name = "") },
            countriesTotal = listed.size.takeIf { it > 0 },
            setProgress = resolvedFamilies.mapNotNull { family ->
                val total = family.total ?: return@mapNotNull null
                WrappedSetProgress(family.familyId, family.titleKey, family.collected ?: 0, total, family.highest,
                    collectedKnown = family.collected != null)
            },
            trophies = resolvedFamilies.takeIf { it.isNotEmpty() }?.sumOf { f -> f.tiers.count { it.unlocked } },
            motionCoverage = WrappedMotionCoverage(
                countries = WrappedReadCoverage.SUPPLIED,
                countryDefinition = WrappedCountryDefinition(
                    included, progress.countWesternSaharaCityVisits, progress.countIntegralOverseasInSovereign,
                    progress.transitThresholdMinutes, progress.allowManualCountryMarking
                )
            )
        )
    }

    private companion object {
        const val TIME_ZONE_POLICY = "SCHEDULED_DEPARTURE_LOCAL"
        const val RULES_VERSION = "wrapped-export-v2"
        val hashPattern = Regex("[0-9a-f]{64}")
    }
}

/** The release pin is explicit even if the underlying snapshot hash happens to be unchanged. */
internal fun motionApprovalHash(ownerId: UUID, timeZonePolicy: String, rulesVersion: String, catalogueVersion: String, snapshotHash: String): String {
    val binding = listOf(ownerId, timeZonePolicy, rulesVersion, catalogueVersion, snapshotHash).joinToString("\u0000")
    return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(binding.encodeToByteArray()))
}
