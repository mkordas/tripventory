package io.tripventory.achievements.application

import io.tripventory.shared.api.AchievementMemberDto
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.domain.achievements.AchievementEvaluator
import io.tripventory.shared.domain.achievements.AchievementManifest
import io.tripventory.shared.domain.achievements.CanonicalTpEntity
import io.tripventory.shared.domain.achievements.ExplorerRank
import io.tripventory.shared.domain.achievements.FamilyProgress
import io.tripventory.shared.domain.achievements.KeyedAward
import io.tripventory.shared.domain.achievements.TpScore
import io.tripventory.shared.domain.achievements.TpScoreCalculator
import org.springframework.stereotype.Service
import java.util.UUID

/** Resolves the distinct canonical member IDs a user holds for each Achievement set (read-time, nothing stored). */
interface AchievementMembershipSource {
    /** Keys are set ids from the manifest; values are canonical member IDs the user holds. */
    fun collectedBySet(userId: UUID): Map<String, Set<String>>

    /** Entities that earn entity TP for this user (canonical IDs with their fixed tier). */
    fun tpEntities(userId: UUID): List<CanonicalTpEntity>

    /** Sets and TP entities together; override to compute both from one read instead of two. */
    fun resolve(userId: UUID): ResolvedMembership = ResolvedMembership(collectedBySet(userId), tpEntities(userId))

    /** The user's touched canonical IDs: the only per-user read (`O(U)`); everything else is looked up by these IDs. */
    fun load(userId: UUID): AchievementInputs = throw UnsupportedOperationException("This source cannot load inputs")

    /** Membership for any supplied [inputs], so equal inputs always give equal sets and TP (`TV-330`). */
    fun resolve(inputs: AchievementInputs): ResolvedMembership = throw UnsupportedOperationException("This source cannot resolve inputs")

    /** Localized rows for editions with a complete list of eligible members. */
    fun checklists(resolved: ResolvedMembership, language: String): Map<String, List<AchievementMemberDto>> = emptyMap()

    /** Set ids this source resolves; every other set reports zero progress and `resolved = false`. */
    fun resolvedSets(): Set<String>
}

/**
 * The canonical IDs a score is computed from (pinned interface, TV-330): the cabinet resolves membership from these alone.
 * Countries, airports and places are `geo_entity` IDs; aircraft types are upper-case ICAO codes.
 */
data class AchievementInputs(
    val countryIds: Set<UUID> = emptySet(),
    val airportIds: Set<UUID> = emptySet(),
    val aircraftTypeIds: Set<String> = emptySet(),
    val placeIds: Set<UUID> = emptySet(),
    /** Null means an ID-only projection cannot infer flight-event achievements. */
    val completedFlightFacts: List<CompletedFlightFact>? = null,
    /** Known local years of canonical counted-country presence; null year denotes an undated prior visit. */
    val countryPresenceYears: Map<UUID, Set<Int?>>? = null,
    /** Optional canonical provenance; ID-only projections cannot infer place and city depth or quarters. */
    val footprint: io.tripventory.shared.domain.footprint.FootprintResult? = null,
    /** Fixed ISO-249 visited country IDs independent of personal lens toggles (TV-349 Country Seals). */
    val canonicalCountryIds: Set<UUID>? = null,
)

data class ResolvedMembership(
    val collected: Map<String, Set<String>>,
    val tpEntities: List<CanonicalTpEntity>,
    val resolvedSets: Set<String>? = null,
    val measuredCounts: Map<String, Int> = emptyMap(),
    val periodYears: Map<String, Int> = emptyMap(),
    val monthlyFlights: List<Int>? = null,
    val countryCodes: Map<String, String> = emptyMap(),
    val airportCodes: Map<String, String> = emptyMap(),
    val keyedAwards: List<KeyedAward> = emptyList(),
)

data class TierEvidenceArt(val id: String, val name: String?, val artKey: String?, val categoryCode: String?)

interface AchievementArtworkResolver {
    /** Resolves only the supplied canonical IDs; non-place and invalid IDs return no artwork. */
    fun resolve(entityIds: Set<String>): Map<String, TierEvidenceArt>
}

data class TierEvidence(
    val tier: RarityTier,
    val threshold: Int,
    val unlocked: Boolean,
    val evidenceIds: List<String>,
    val evidenceArt: List<TierEvidenceArt> = emptyList()
)

data class FamilyView(
    val familyId: String,
    val titleKey: String,
    val setId: String,
    /** False when this family's set has no membership source yet; its count is then not a real progress figure. */
    val resolved: Boolean,
    val collected: Int?,
    val total: Int?,
    val highest: RarityTier?,
    val next: RarityTier?,
    val tiers: List<TierEvidence>,
    val periodYear: Int? = null,
    val checklist: List<AchievementMemberDto> = emptyList(),
    /** January through December across all years. Null when flight history is unavailable or inapplicable. */
    val monthlyFlights: List<Int>? = null,
)

data class AchievementsView(
    val totalTp: TpScore,
    /** Explorer Rank name (OD-14, derived from total TP); null while the user has no TP or the bands are not yet owner-confirmed. */
    val explorerRank: String?,
    val families: List<FamilyView>,
)

@Service
class AchievementService(
    private val manifest: AchievementManifest,
    private val membership: AchievementMembershipSource,
    private val artwork: AchievementArtworkResolver,
    /** Explorer Rank bands (`OD-14`) are proposed, not confirmed: the rank stays hidden until the owner approves them. */
    @org.springframework.beans.factory.annotation.Value("\${tripventory.achievements.explorer-rank-enabled:false}")
    private val explorerRankEnabled: Boolean = false,
) {
    fun achievements(userId: UUID): AchievementsView = view(membership.resolve(userId))

    /** The same view for supplied [inputs] (no user read), so a what-if or imported set scores exactly like the cabinet. */
    fun achievements(inputs: AchievementInputs): AchievementsView = view(membership.resolve(inputs))

    /** The private cabinet alone needs localized member lists. Score projections stay lightweight. */
    fun cabinet(userId: UUID, language: String): AchievementsView {
        val resolved = membership.resolve(userId)
        return view(resolved, membership.checklists(resolved, language))
    }

    private fun view(
        resolvedMembership: ResolvedMembership,
        checklists: Map<String, List<AchievementMemberDto>> = emptyMap(),
    ): AchievementsView {
        require(resolvedMembership.collected.keys.all { it in manifest.setsById }) { "Unknown achievement membership set" }
        val resolvedSets = resolvedMembership.resolvedSets ?: membership.resolvedSets()
        val collected = resolvedMembership.collected.filterKeys { it in resolvedSets }
        val progress = AchievementEvaluator.evaluate(manifest, collected, resolvedMembership.measuredCounts.filterKeys { it in resolvedSets })
        val progressByFamily: Map<String, FamilyProgress> = progress.associateBy { it.familyId }
        val artworkIds = manifest.families.flatMap { family ->
            val familyProgress = progressByFamily.getValue(family.id)
            val members = collected[family.setId].orEmpty().sorted()
            family.tiers.filter { it.tier in familyProgress.unlocked }.flatMap { tier ->
                members.take(minOf(tier.threshold, TROPHY_MEMBER_ART_LIMIT))
            }
        }.toSet()
        val artworkById = artwork.resolve(artworkIds)
        val families = manifest.families.map { family ->
            val set = manifest.setsById.getValue(family.setId)
            val p: FamilyProgress = progressByFamily.getValue(family.id)
            val members = collected[family.setId].orEmpty().sorted()
            val isResolved = family.setId in resolvedSets
            FamilyView(
                familyId = family.id,
                titleKey = family.titleKey,
                setId = family.setId,
                resolved = isResolved,
                // Unresolved sets are unknown, not zero: progress fields stay null until their source lands.
                collected = if (isResolved) p.collected else null,
                total = set.total,
                highest = if (isResolved) p.highest else null,
                next = if (isResolved) p.next?.tier else null,
                checklist = checklists[family.setId]?.takeIf { rows ->
                    isResolved && (set.total == null || rows.size == set.total) &&
                        rows.count { it.collected } == p.collected
                }.orEmpty(),
                monthlyFlights = if (isResolved && family.setId == "FLIGHT_MONTHS") resolvedMembership.monthlyFlights else null,
                periodYear = if (isResolved) resolvedMembership.periodYears[family.setId] else null,
                // Unresolved families expose no tiers: a locked tier there would read as a real miss.
                tiers = if (!isResolved) emptyList() else family.tiers.map { tier ->
                    val unlocked = tier.tier in p.unlocked
                    val evidenceIds = if (unlocked) {
                        // A scalar has flight witnesses rather than one fabricated ID per kilometre.
                        val limit = if (set.measure == io.tripventory.shared.domain.achievements.AchievementMeasure.DISTANCE_KM) TROPHY_MEMBER_ART_LIMIT else tier.threshold
                        members.take(limit)
                    } else emptyList()
                    TierEvidence(
                        tier = tier.tier,
                        threshold = tier.threshold,
                        unlocked = unlocked,
                        // The first `threshold` members are the evidence for this tier; locked tiers list none.
                        evidenceIds = evidenceIds,
                        evidenceArt = if (unlocked) {
                            evidenceIds.take(TROPHY_MEMBER_ART_LIMIT).mapNotNull { artworkById[it] }
                        } else emptyList(),
                    )
                },
            )
        }
        val declaredKeyedFamilies = manifest.keyedFamilies.mapTo(hashSetOf()) { it.id }
        val activeKeyedAwards = resolvedMembership.keyedAwards.filter { it.familyId in declaredKeyedFamilies }
        val totalTp = TpScoreCalculator.score(resolvedMembership.tpEntities, progress, activeKeyedAwards)
        return AchievementsView(
            totalTp = totalTp,
            explorerRank = if (explorerRankEnabled) ExplorerRank.of(totalTp.total)?.name else null,
            families = families,
        )
    }

    private companion object {
        const val TROPHY_MEMBER_ART_LIMIT = 5
    }
}
