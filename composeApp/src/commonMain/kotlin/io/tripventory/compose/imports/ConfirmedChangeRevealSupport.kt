package io.tripventory.compose.imports

import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.isAuthoritativeDenial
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

/** A label can fail on a different endpoint than the authoritative review. Do not
 * turn a collection/entity ACL into an unrelated achievements-scope revocation. */
internal class DiscoveryLabelDenied(
    val kind: DiscoveryKind,
    val keys: Set<String>,
    cause: Throwable,
) : RuntimeException("Discovery label unavailable", cause)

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
    val achievements = if (change.discoveries.any { it.kind == DiscoveryKind.TROPHY_TIER }) cancellableRunCatching { api.achievements() }.onFailure { if (isAuthoritativeDenial(it)) throw DiscoveryLabelDenied(DiscoveryKind.TROPHY_TIER,
        change.discoveries.filter { it.kind == DiscoveryKind.TROPHY_TIER }.mapTo(linkedSetOf()) { it.key }, it) }.getOrNull() else null
    val collections = if (change.discoveries.any { it.kind == DiscoveryKind.SET_COMPLETED }) cancellableRunCatching { api.listCollections() }.onFailure { if (isAuthoritativeDenial(it)) throw DiscoveryLabelDenied(DiscoveryKind.SET_COMPLETED,
        change.discoveries.filter { it.kind == DiscoveryKind.SET_COMPLETED }.mapTo(linkedSetOf()) { it.key }, it) }.getOrDefault(emptyList())
        .associateBy { it.id } else emptyMap()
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
                    cancellableRunCatching { api.entityDetail(discovery.refId)?.name }.onFailure { if (isAuthoritativeDenial(it)) throw DiscoveryLabelDenied(DiscoveryKind.NEW_ENTITY, setOf(discovery.key), it) }.getOrNull()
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
