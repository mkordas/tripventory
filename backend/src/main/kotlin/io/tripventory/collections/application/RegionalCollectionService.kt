package io.tripventory.collections.application

import io.tripventory.footprint.application.UserFootprintService
import io.tripventory.shared.api.EvidenceTargetDto
import io.tripventory.shared.api.RegionalCollectionDto
import io.tripventory.shared.api.RegionalEvidenceDto
import io.tripventory.shared.api.RegionalMemberDto
import io.tripventory.shared.domain.footprint.GeoType
import io.tripventory.shared.domain.footprint.RegionalPresenceCriterion
import io.tripventory.shared.domain.footprint.RegionalPresenceEvaluator
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/**
 * Server-only input from a reviewed catalogue resolver. Bind the complete roster in edition
 * order. The resolver supplies canonical OD-11 and ISO-249 identities independently of the
 * user's country preferences. Missing or ambiguous targets withhold the entire edition.
 */
class RegionalEdition(
    val code: String,
    val edition: String,
    expectedCriterionIds: List<String>,
    resolved: List<RegionalPresenceCriterion>,
    visibleCityIds: Set<UUID>,
    fixedIsoIds: Set<UUID>,
) {
    val criteria = java.util.List.copyOf(resolved.map {
        it.copy(alternatives = java.util.Set.copyOf(it.alternatives))
    })
    val territories: Set<String>

    init {
        require(code.matches(Regex("[a-zA-Z0-9_-]{1,64}")) && edition.isNotBlank())
        require(criteria.size in 1..32 && criteria.map { it.id } == expectedCriterionIds)
        require(expectedCriterionIds.distinct().size == criteria.size)
        val targets = criteria.flatMap { it.alternatives }
        targets.forEach {
            val id = UUID.fromString(it.entityId)
            require(id.toString() == it.entityId)
            when (it.type) {
                GeoType.CITY -> require(id in visibleCityIds)
                GeoType.TERRITORIAL_UNIT -> require(id in fixedIsoIds)
                GeoType.AIRPORT, GeoType.ATTRACTION -> Unit
                GeoType.TRANSPORT_HUB -> error("Unsupported regional target")
            }
        }
        territories = java.util.Set.copyOf(targets.filter { it.type == GeoType.TERRITORIAL_UNIT }.map { it.entityId })
    }
}

/** No published edition beans until catalogue review and publication. Never accept targets from the client. */
@Service
class RegionalCollectionService(
    private val footprint: UserFootprintService,
    editions: List<RegionalEdition>,
) {
    private val published = editions.associateBy { it.code }.also { require(it.size == editions.size) }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun read(userId: UUID, code: String): RegionalCollectionDto {
        val edition = published[code] ?: return RegionalCollectionDto(code)
        val projection = footprint.regionalProjection(userId)
        val progress = RegionalPresenceEvaluator.evaluateBounded(
            edition.criteria, projection.result, projection.facts.flights, edition.territories,
        )
        val sources = footprint.describeEvidenceSources(
            userId, progress.flatMap { it.evidence }.groupBy(
                { it.because.sourceKind }, { it.because.sourceId },
            ).mapValues { it.value.toSet() },
        )
        val members = progress.map { slot ->
            val evidence = slot.evidence.mapNotNull { match ->
                val reason = match.because
                val source = sources[reason.sourceKind to reason.sourceId] ?: return@mapNotNull null
                RegionalEvidenceDto(
                    match.target.entityId, match.target.type.name, reason.kind.name,
                    reason.sourceKind.name, reason.sourceId, reason.path,
                    EvidenceTargetDto(source.targetKind, source.targetId, source.targetEntityId),
                )
            }.distinctBy { it.target.kind to it.target.id }
            // Never disclose a count or label a member missing when its private proof cannot be resolved.
            if (slot.collected && evidence.isEmpty()) return RegionalCollectionDto(code)
            RegionalMemberDto(slot.criterionId, slot.collected, evidence)
        }
        val missing = members.filterNot { it.collected }.map { it.criterionId }
        return RegionalCollectionDto(
            code = code,
            edition = edition.edition,
            state = when (missing.size) {
                0 -> "COMPLETE"
                members.size -> "UNVISITED"
                else -> "PARTIAL"
            },
            collected = members.size - missing.size,
            total = members.size,
            members = members,
            missingCriterionIds = missing,
        )
    }
}
