package io.tripventory.compose.imports

import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.shared.api.AchievementsDto
import io.tripventory.shared.api.ConfirmedChangeDto
import io.tripventory.shared.api.CsvImportPreviewDto
import io.tripventory.shared.api.DiscoveryKind
import io.tripventory.shared.api.IcsCommitRequestDto
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer

internal data class ConfirmedChangeCommit(
    val preview: CsvImportPreviewDto,
    val change: ConfirmedChangeDto,
)

internal data class DiscoveryLabel(
    val title: String,
    val detail: String? = null,
)

internal suspend fun ImportCommitRecovery.commitCsvResult(
    api: TravelDataApi,
    batchId: String,
): ConfirmedChangeCommit = commitThenReload(
    kind = ImportSourceKind.CSV,
    batchId = batchId,
    write = { api.commitFlightCsvResult(batchId) },
    load = { api.getFlightCsvPreview(batchId) },
)

internal suspend fun ImportCommitRecovery.commitIcsResult(
    api: TravelDataApi,
    batchId: String,
    request: IcsCommitRequestDto,
): ConfirmedChangeCommit = commitThenReload(
    kind = ImportSourceKind.ICS,
    batchId = batchId,
    write = { api.commitFlightIcsResult(batchId, request) },
    load = { api.getFlightIcsPreview(batchId) },
)

private suspend fun ImportCommitRecovery.commitThenReload(
    kind: ImportSourceKind,
    batchId: String,
    write: suspend () -> ConfirmedChangeDto,
    load: suspend () -> CsvImportPreviewDto,
): ConfirmedChangeCommit {
    require(begin(kind, batchId))
    currentCoroutineContext().ensureActive()
    val change = write()
    currentCoroutineContext().ensureActive()
    val preview = load()
    currentCoroutineContext().ensureActive()
    require(finish(kind, batchId, preview))
    return ConfirmedChangeCommit(preview, change)
}

internal suspend fun loadDiscoveryLabels(
    api: TravelDataApi,
    change: ConfirmedChangeDto,
    firstStamp: String,
    setFallback: String,
    trophyFallback: String,
    placeFallback: String,
    titleForFamily: (String) -> String,
    titleForSet: (String?, String) -> String,
): Map<String, DiscoveryLabel> {
    if (change.discoveries.isEmpty()) return emptyMap()
    val achievements = cancellableRunCatching { api.achievements() }.getOrNull()
    val collections = cancellableRunCatching { api.listCollections() }.getOrDefault(emptyList())
        .associateBy { it.id }
    val labels = linkedMapOf<String, DiscoveryLabel>()
    var entityLookups = 0
    for (discovery in change.discoveries) {
        labels[discovery.key] = when (discovery.kind) {
            DiscoveryKind.FIRST_ITEM -> DiscoveryLabel(firstStamp)
            DiscoveryKind.SET_COMPLETED -> {
                val collection = collections[discovery.refId]
                DiscoveryLabel(collection?.let { titleForSet(it.nameKey, it.name) } ?: setFallback)
            }
            DiscoveryKind.TROPHY_TIER -> {
                val family = achievements?.families?.firstOrNull { it.familyId == discovery.refId }
                val title = family?.titleKey?.let(titleForFamily) ?: trophyFallback
                DiscoveryLabel(title, discovery.tier)
            }
            DiscoveryKind.NEW_ENTITY -> {
                val name = if (entityLookups < 20) {
                    entityLookups++
                    cancellableRunCatching { api.entityDetail(discovery.refId)?.name }.getOrNull()
                } else {
                    null
                }
                DiscoveryLabel(name ?: placeFallback)
            }
        }
    }
    return labels
}

internal fun coordinateSeenUnlocks(
    readCache: OfflineReadCache,
    change: ConfirmedChangeDto,
) {
    if (change.attribution != io.tripventory.shared.api.DiscoveryAttribution.AVAILABLE) return
    if (change.totalDiscoveries <= 0) return
    val seen = readCache.load(OfflineReadCache.KEY_ACHIEVEMENTS_SEEN_UNLOCKS, ListSerializer(String.serializer()))
        ?.toSet() ?: return
    val batchKeys = ConfirmedChangeRevealLogic.trophyUnlockKeys(change)
    readCache.save(
        OfflineReadCache.KEY_ACHIEVEMENTS_SEEN_UNLOCKS,
        ListSerializer(String.serializer()),
        (seen + batchKeys).sorted(),
    )
}

private val ENTITY_ID = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

internal fun looksLikeEntityId(value: String): Boolean = ENTITY_ID.matches(value)

internal fun collectedEntityIds(achievements: AchievementsDto?): Set<String> {
    val families = achievements?.families.orEmpty()
    val fromChecklist = families.flatMap { family ->
        family.checklist.filter { it.collected }.mapNotNull { member ->
            member.entityId?.takeIf(::looksLikeEntityId) ?: member.code.takeIf(::looksLikeEntityId)
        }
    }
    val fromEvidence = families.flatMap { family ->
        family.tiers.filter { it.unlocked }.flatMap { it.evidenceIds }.filter(::looksLikeEntityId)
    }
    return (fromChecklist + fromEvidence).toSet()
}

internal data class BatchPlaceLookup(
    val visitedIds: Set<String> = emptySet(),
    val absentIds: Set<String> = emptySet(),
    val names: Map<String, String> = emptyMap(),
    val complete: Boolean = false,
)

internal suspend fun lookupBatchPlaces(
    api: TravelDataApi,
    entityIds: List<String>,
): BatchPlaceLookup {
    val visited = linkedSetOf<String>()
    val absent = linkedSetOf<String>()
    val names = linkedMapOf<String, String>()
    var complete = true
    for (entityId in entityIds.distinct().take(BATCH_REVIEW_KEY_LIMIT)) {
        val result = cancellableRunCatching { api.entityDetail(entityId) }
        val detail = result.getOrNull()
        when {
            result.isFailure -> complete = false
            detail == null -> absent += entityId
            detail.visited -> {
                visited += entityId
                names[entityId] = detail.name
            }
            else -> absent += entityId
        }
    }
    return BatchPlaceLookup(visitedIds = visited, absentIds = absent, names = names, complete = complete)
}

internal fun collectedEntityIdsForReview(
    cabinetIds: Set<String>,
    pendingPlaceIds: Set<String>,
    lookup: BatchPlaceLookup,
): Set<String> {
    val unresolved = if (lookup.complete) emptySet() else pendingPlaceIds - lookup.absentIds
    return cabinetIds + lookup.visitedIds + unresolved
}

internal fun completedSetIds(achievements: AchievementsDto?): Set<String> =
    achievements?.families.orEmpty().mapNotNull { family ->
        val total = family.total ?: return@mapNotNull null
        val collected = family.collected ?: return@mapNotNull null
        family.setId.takeIf { family.resolved && total > 0 && collected >= total }
    }.toSet()
