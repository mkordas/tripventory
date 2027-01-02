package io.tripventory.collections.application

import io.tripventory.common.NotFoundException
import io.tripventory.countries.application.CountryCatalogService
import io.tripventory.sets.application.CountrySealWorldSetSync
import io.tripventory.shared.domain.footprint.FootprintResult
import io.tripventory.shared.domain.analytics.AnalyticsEvidence
import io.tripventory.footprint.application.DescribedEntity
import io.tripventory.footprint.application.DescribedEvidenceSource
import io.tripventory.footprint.application.UserFootprintService
import io.tripventory.geography.api.LanguagePreferences
import io.tripventory.shared.api.CollectionReceiptPageDto
import io.tripventory.shared.api.EvidencePathStepDto
import io.tripventory.shared.api.EvidenceReasonDto
import io.tripventory.shared.api.EvidenceTargetDto
import io.tripventory.shared.api.MemberEvidenceBatchResponseDto
import io.tripventory.shared.api.MemberEvidenceItemDto
import io.tripventory.shared.api.ReceiptGroupDto
import io.tripventory.shared.api.ReceiptMemberDto
import io.tripventory.shared.api.UnavailableReceiptMemberDto
import io.tripventory.shared.domain.footprint.EvidenceSourceKind
import io.tripventory.shared.domain.footprint.FootprintEvidenceSelector
import io.tripventory.shared.domain.footprint.SufficientEvidenceChain
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.util.Base64
import java.util.UUID

/**
 * Owner-scoped batch evidence resolution and completed-set receipts (TV-334).
 * Never runs per-member SQL and never returns cross-account records; incomplete chains fail closed as UNAVAILABLE.
 */
@Service
class MemberEvidenceService(
    private val jdbc: JdbcTemplate,
    private val footprint: UserFootprintService,
    private val countries: CountryCatalogService,
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun explainMembers(
        userId: UUID,
        geoEntityIds: List<UUID>,
        includeOtherSources: Boolean = false,
        languageTag: String = "en",
        seal: Boolean = false,
    ): MemberEvidenceBatchResponseDto {
        require(geoEntityIds.isNotEmpty()) { "At least one geoEntityId is required" }
        val distinctIds = geoEntityIds.distinct()
        require(distinctIds.size <= MAX_EVIDENCE_ENTITIES) { "At most $MAX_EVIDENCE_ENTITIES entities can be explained per request" }

        val result = footprint.footprint(userId)
        val canonical = if (seal) countries.canonicalCountryEvidence(userId).groupBy { it.entityId } else null
        val selections = distinctIds.associate { id ->
            val key = id.toString()
            key to if (canonical == null) {
                if (FootprintEvidenceSelector.isCollected(result, key)) FootprintEvidenceSelector.select(result, key) else null
            } else canonicalSealSelection(result, key, canonical[key])
        }

        val allChains = buildList {
            selections.values.filterNotNull().forEach { (primary, others) ->
                primary?.let(::add)
                others.take(MAX_OTHER_SOURCES).forEach(::add)
            }
        }
        val (describedSources, describedEntities) = batchDescribe(userId, allChains, languageTag)

        val items = distinctIds.map { id ->
            val key = id.toString()
            val selected = selections[key]
            if (selected == null) {
                MemberEvidenceItemDto(key, STATUS_UNAVAILABLE, REASON_NOT_COLLECTED)
            } else {
                val (primary, others) = selected
                if (primary == null) {
                    MemberEvidenceItemDto(key, STATUS_UNAVAILABLE, REASON_INCOMPLETE_CHAIN)
                } else {
                    when (val resolvedPrimary = resolveChain(primary, describedSources, describedEntities)) {
                        is ChainResolution.Unavailable -> MemberEvidenceItemDto(key, STATUS_UNAVAILABLE, resolvedPrimary.reason)
                        is ChainResolution.Available -> {
                            val primaryTargetKey = resolvedPrimary.reason.target.kind to resolvedPrimary.reason.target.id
                            val seenTargets = mutableSetOf(primaryTargetKey)
                            val resolvedOthers = buildList {
                                for (chain in others) {
                                    if (size >= MAX_OTHER_SOURCES) break
                                    val candidate = (resolveChain(chain, describedSources, describedEntities) as? ChainResolution.Available)?.reason
                                        ?: continue
                                    if (seenTargets.add(candidate.target.kind to candidate.target.id)) {
                                        add(candidate)
                                    }
                                }
                            }
                            MemberEvidenceItemDto(
                                geoEntityId = key,
                                status = STATUS_AVAILABLE,
                                unavailableReason = null,
                                primary = resolvedPrimary.reason,
                                otherSourceCount = resolvedOthers.size,
                                otherSources = if (includeOtherSources) resolvedOthers else emptyList(),
                            )
                        }
                    }
                }
            }
        }
        return MemberEvidenceBatchResponseDto(items)
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun collectionReceipt(
        userId: UUID,
        collectionId: UUID,
        cursor: String? = null,
        limit: Int? = null,
        languageTag: String = "en",
    ): CollectionReceiptPageDto {
        val pageSize = limit ?: DEFAULT_RECEIPT_PAGE_SIZE
        require(pageSize in 1..MAX_RECEIPT_PAGE_SIZE) { "limit must be between 1 and $MAX_RECEIPT_PAGE_SIZE" }

        val (edition, seal) = jdbc.query(
            "SELECT row_version, collection_kind, system_code FROM collection WHERE id = ? AND (owner_user_id = ? OR collection_kind = 'SYSTEM_SET')",
            { rs, _ -> rs.getLong(1) to (rs.getString(2) == "SYSTEM_SET" &&
                rs.getString(3)?.startsWith(CountrySealWorldSetSync.SYSTEM_CODE_PREFIX) == true) }, collectionId, userId
        ).firstOrNull() ?: throw NotFoundException("Collection was not found")

        val after = cursor?.let { ReceiptCursor.decode(it, edition) }
        val language = LanguagePreferences.fromAcceptLanguage(languageTag)
        val members = jdbc.query(
            """SELECT e.id, e.entity_type, COALESCE(local_name.name, e.canonical_name) AS display_name
                 FROM collection_member cm
                 JOIN geo_entity e ON e.id = cm.geo_entity_id
                 LEFT JOIN LATERAL (
                     SELECT n.name FROM geo_entity_name n
                      WHERE n.geo_entity_id = e.id AND lower(n.language_tag) IN (?, ?, 'en')
                      ORDER BY CASE lower(n.language_tag) WHEN ? THEN 0 WHEN ? THEN 1 ELSE 2 END,
                               n.is_preferred_name DESC, n.name_type, n.name LIMIT 1
                 ) local_name ON TRUE
                WHERE cm.collection_id = ? AND cm.removed_at IS NULL
                ORDER BY e.canonical_name, e.id""".trimIndent(),
            { rs, _ ->
                ReceiptMemberRow(
                    entityId = rs.getObject("id", UUID::class.java).toString(),
                    entityType = rs.getString("entity_type"),
                    name = rs.getString("display_name"),
                )
            },
            language.exactTag, language.baseTag, language.exactTag, language.baseTag, collectionId
        )

        val result = footprint.footprint(userId)
        val canonical = if (seal) countries.canonicalCountryEvidence(userId).groupBy { it.entityId } else null
        val collectedCount = members.count {
            if (canonical == null) FootprintEvidenceSelector.isCollected(result, it.entityId) else it.entityId in canonical
        }
        if (members.isEmpty() || collectedCount < members.size) {
            return CollectionReceiptPageDto(
                collectionId = collectionId.toString(),
                completed = false,
                totalMembers = members.size,
                collectedMembers = collectedCount,
                editionToken = edition,
            )
        }

        val primaryByMember = members.associate { m ->
            m.entityId to if (canonical == null) FootprintEvidenceSelector.select(result, m.entityId).first
                else canonicalSealSelection(result, m.entityId, canonical[m.entityId])?.first
        }
        val (describedSources, describedEntities) = batchDescribe(
            userId = userId,
            chains = primaryByMember.values.filterNotNull(),
            languageTag = languageTag,
        )

        val grouped = linkedMapOf<Pair<String, String>, Pair<EvidenceReasonDto, MutableList<ReceiptMemberDto>>>()
        val unavailable = mutableListOf<UnavailableReceiptMemberDto>()

        for (member in members) {
            val primary = primaryByMember[member.entityId]
            if (primary == null) {
                unavailable += UnavailableReceiptMemberDto(member.entityId, member.entityType, member.name, REASON_INCOMPLETE_CHAIN)
                continue
            }
            when (val resolved = resolveChain(primary, describedSources, describedEntities)) {
                is ChainResolution.Unavailable -> {
                    unavailable += UnavailableReceiptMemberDto(member.entityId, member.entityType, member.name, resolved.reason)
                }
                is ChainResolution.Available -> {
                    val reason = resolved.reason
                    val groupKey = reason.target.kind to reason.target.id
                    val entry = grouped.getOrPut(groupKey) { reason to mutableListOf() }
                    entry.second += ReceiptMemberDto(member.entityId, member.entityType, member.name, reason.path)
                }
            }
        }

        val orderedGroups = grouped.values
            .map { (source, groupMembers) ->
                ReceiptGroupDto(
                    source = source,
                    members = groupMembers.sortedWith(compareBy({ it.name }, { it.geoEntityId })),
                )
            }
            .sortedWith(compareBy({ it.source.sourceKind }, { it.source.target.kind }, { it.source.target.id }))

        return receiptPage(collectionId, members.size, edition, orderedGroups, unavailable, pageSize, after)
    }

    /** A general footprint chain is not proof of a fixed seal: admit only exact canonical fact witnesses. */
    private fun canonicalSealSelection(
        result: FootprintResult, entityId: String, evidence: List<AnalyticsEvidence>?,
    ): Pair<SufficientEvidenceChain?, List<SufficientEvidenceChain>>? {
        if (evidence.isNullOrEmpty()) return null
        val admitted = evidence.mapTo(hashSetOf()) { it.source.factKind to it.source.id }
        val ordered = FootprintEvidenceSelector.orderedChains(result, entityId)
            .filter { (it.sourceKind to it.sourceId) in admitted }
        // An authoritative country credit without a reconstructable chain is honestly unavailable.
        return ordered.firstOrNull() to ordered.drop(1)
    }

    private fun batchDescribe(
        userId: UUID,
        chains: List<SufficientEvidenceChain>,
        languageTag: String,
    ): Pair<Map<Pair<EvidenceSourceKind, String>, DescribedEvidenceSource>, Map<String, DescribedEntity>> {
        if (chains.isEmpty()) return emptyMap<Pair<EvidenceSourceKind, String>, DescribedEvidenceSource>() to emptyMap()
        val sourceRequests = chains.groupBy({ it.sourceKind }, { it.sourceId }).mapValues { it.value.toSet() }
        val pathEntityIds = chains.flatMap { it.path }.toSet()
        return footprint.describeEvidenceSources(userId, sourceRequests, languageTag) to
            footprint.describeEntities(pathEntityIds, languageTag)
    }

    private fun resolveChain(
        chain: SufficientEvidenceChain,
        describedSources: Map<Pair<EvidenceSourceKind, String>, DescribedEvidenceSource>,
        describedEntities: Map<String, DescribedEntity>,
    ): ChainResolution {
        val source = describedSources[chain.sourceKind to chain.sourceId]
            ?: return ChainResolution.Unavailable(REASON_SOURCE_UNAVAILABLE)
        if (chain.path.isEmpty()) return ChainResolution.Unavailable(REASON_INCOMPLETE_CHAIN)
        val steps = chain.path.map { stepId ->
            val entity = describedEntities[stepId] ?: return ChainResolution.Unavailable(REASON_INCOMPLETE_CHAIN)
            EvidencePathStepDto(entity.entityId, entity.entityType, entity.name)
        }
        return ChainResolution.Available(
            EvidenceReasonDto(
                sourceKind = source.sourceKind.name,
                sourceId = source.sourceId,
                title = source.title,
                subtitle = source.subtitle,
                authority = source.authority,
                precision = source.precision,
                occurredOn = evidenceDate(chain, source),
                endedOn = source.endedOn,
                airportRole = chain.airportRole?.name,
                path = steps,
                target = EvidenceTargetDto(
                    kind = source.targetKind,
                    id = source.targetId,
                    entityId = source.targetEntityId,
                    checklistSlug = source.checklistSlug,
                ),
            )
        )
    }

    private sealed interface ChainResolution {
        data class Available(val reason: EvidenceReasonDto) : ChainResolution
        data class Unavailable(val reason: String) : ChainResolution
    }

    private data class ReceiptMemberRow(val entityId: String, val entityType: String, val name: String)

    companion object {
        const val STATUS_AVAILABLE = "AVAILABLE"
        const val STATUS_UNAVAILABLE = "UNAVAILABLE"
        const val REASON_NOT_COLLECTED = "NOT_COLLECTED"
        const val REASON_INCOMPLETE_CHAIN = "INCOMPLETE_CHAIN"
        const val REASON_SOURCE_UNAVAILABLE = "SOURCE_UNAVAILABLE"
        const val MAX_EVIDENCE_ENTITIES = 50
        const val MAX_OTHER_SOURCES = 20
        const val DEFAULT_RECEIPT_PAGE_SIZE = 20
        const val MAX_RECEIPT_PAGE_SIZE = 50
    }
}

private const val UNAVAILABLE_CURSOR = "UNAVAILABLE"

internal fun receiptPage(
    collectionId: UUID,
    memberCount: Int,
    edition: Long,
    orderedGroups: List<ReceiptGroupDto>,
    unavailable: List<UnavailableReceiptMemberDto>,
    pageSize: Int,
    after: ReceiptCursorPosition?,
): CollectionReceiptPageDto {
    val filtered = when {
        after == null -> orderedGroups
        after.sourceKind == UNAVAILABLE_CURSOR -> emptyList()
        else -> orderedGroups.filter { group ->
            compareGroupPosition(
                group.source.sourceKind, group.source.target.kind, group.source.target.id,
                after.sourceKind, after.targetKind, after.targetId,
            ) > 0
        }
    }
    val pageGroups = filtered.take(pageSize)
    // Unavailable members follow source groups in the same bounded cursor stream.
    val remaining = unavailable.sortedBy { it.geoEntityId }.filter {
        after?.sourceKind != UNAVAILABLE_CURSOR || it.geoEntityId > after.targetId
    }
    val pageUnavailable = remaining.take(pageSize - pageGroups.size)
    val nextCursor = if (remaining.size > pageUnavailable.size && pageUnavailable.isNotEmpty()) {
        ReceiptCursor.encode(edition, UNAVAILABLE_CURSOR, "", pageUnavailable.last().geoEntityId)
    } else if (filtered.size > pageSize || remaining.size > pageUnavailable.size) {
        val last = pageGroups.last().source
        ReceiptCursor.encode(edition, last.sourceKind, last.target.kind, last.target.id)
    } else null

    return CollectionReceiptPageDto(
        collectionId = collectionId.toString(),
        completed = true,
        totalMembers = memberCount,
        collectedMembers = memberCount,
        editionToken = edition,
        groups = pageGroups,
        unavailableMembers = pageUnavailable,
        nextCursor = nextCursor,
    )
}

private fun compareGroupPosition(
    sk1: String, tk1: String, id1: String,
    sk2: String, tk2: String, id2: String,
): Int {
    val c1 = sk1.compareTo(sk2)
    if (c1 != 0) return c1
    val c2 = tk1.compareTo(tk2)
    if (c2 != 0) return c2
    return id1.compareTo(id2)
}

internal data class ReceiptCursorPosition(val sourceKind: String, val targetKind: String, val targetId: String)

internal object ReceiptCursor {
    private const val SEPARATOR = "|"
    private val encoder = Base64.getUrlEncoder().withoutPadding()
    private val decoder = Base64.getUrlDecoder()

    fun encode(editionToken: Long, sourceKind: String, targetKind: String, targetId: String): String =
        encoder.encodeToString(listOf(editionToken.toString(), sourceKind, targetKind, targetId).joinToString(SEPARATOR).toByteArray(Charsets.UTF_8))

    fun decode(cursor: String, editionToken: Long): ReceiptCursorPosition {
        val parts = try {
            String(decoder.decode(cursor), Charsets.UTF_8).split(SEPARATOR, limit = 4)
        } catch (_: IllegalArgumentException) {
            throw IllegalArgumentException("receipt cursor is invalid")
        }
        if (parts.size != 4) throw IllegalArgumentException("receipt cursor is invalid")
        if (parts[0] != editionToken.toString()) throw IllegalArgumentException("receipt cursor is stale: the collection changed, restart from the first page")
        return ReceiptCursorPosition(parts[1], parts[2], parts[3])
    }
}

// The same segment can explain both endpoints. Historical span boundaries are not exact days.
internal fun evidenceDate(chain: SufficientEvidenceChain, source: DescribedEvidenceSource): String? {
    if (chain.sourceKind != EvidenceSourceKind.FLIGHT) return source.occurredOn ?: chain.occurredOn?.toString()
    val date = chain.occurredOn?.toString() ?: return null
    return when (source.precision) {
        "YEAR" -> date.take(4)
        "MONTH" -> date.take(7)
        else -> date
    }
}
