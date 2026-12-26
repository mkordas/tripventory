package io.tripventory.privacy.application

import io.tripventory.common.UserTimelineLock
import io.tripventory.countries.application.CountryCatalogService
import io.tripventory.footprint.application.UserFootprintService
import io.tripventory.imports.application.ConfirmedChangeCapture
import io.tripventory.privacy.domain.LiveMomentPayload
import io.tripventory.privacy.domain.LiveMomentRecordEvent
import io.tripventory.shared.api.DiscoveryKind
import io.tripventory.shared.domain.footprint.FootprintResult
import io.tripventory.shared.domain.reveal.ConfirmedChangeDiff
import io.tripventory.shared.domain.reveal.ResolvedCollectibles
import io.tripventory.shared.livemoments.LiveConsentKind
import io.tripventory.shared.livemoments.LiveMomentKind
import org.springframework.stereotype.Service
import java.util.UUID

/** Both snapshots and all recorder calls belong to the live writer's locked transaction. */
@Service
class LiveCollectibles(
    private val lock: UserTimelineLock,
    private val circles: SharingCircleService,
    private val countries: CountryCatalogService,
    private val footprints: UserFootprintService,
    private val changes: ConfirmedChangeCapture,
    private val recorder: LiveMomentRecorder,
) {
    internal data class Snapshot(
        val footprint: FootprintResult,
        val universe: Set<String>,
        val counted: Set<String>,
    )

    internal fun beforeWrite(userId: UUID): Snapshot? {
        lock.lockIfExists(userId)
        if (LiveConsentKind.COLLECTIBLES !in circles.consentedKinds(userId)) return null
        return snapshot(userId)
    }

    private fun snapshot(userId: UUID): Snapshot {
        val progress = countries.progress(userId, null)
        val included = progress.categoryProgress.filter { it.included }.mapTo(mutableSetOf()) { it.code }
        val universe = progress.countries.filter { it.counts(included) }
        return Snapshot(
            footprints.footprint(userId),
            universe.mapTo(mutableSetOf()) { it.geoEntityId.toString() },
            universe.filter { it.visited }.mapTo(mutableSetOf()) { it.geoEntityId.toString() },
        )
    }

    internal fun afterWrite(before: Snapshot?, source: LiveMomentRecordEvent) {
        if (before == null || !source.origin.isLive) return
        val after = snapshot(source.userId)
        if (before.universe != after.universe) return
        val (priorSets, completedSets) = changes.diffCompletedSets(before.footprint, after.footprint)
        liveCollectibleEvents(
            source, before.counted, after.counted, after.universe.size,
            priorSets, completedSets, after.footprint.countedCountries - before.footprint.countedCountries,
        ).forEach { recorder.record(it) }
    }
}

/** Diff only the two eligible facets. Chunk additions so TV-331's reveal limit never drops a completion. */
internal fun liveCollectibleEvents(
    source: LiveMomentRecordEvent,
    before: Set<String>,
    after: Set<String>,
    denominator: Int,
    priorSets: Set<String>,
    completedSets: Set<String>,
    newEntities: Set<String>,
): List<LiveMomentRecordEvent> = buildList {
    if (!source.origin.isLive) return@buildList
    fun milestone(ref: String, payload: LiveMomentPayload) = source.copy(
        kind = LiveMomentKind.COLLECTION_MILESTONE,
        placeEntityId = null,
        milestoneRef = ref,
        payload = payload,
    )

    val prior = ResolvedCollectibles(entityIds = before, completedSetIds = priorSets)
    val countries = after.intersect(newEntities)
    for (batch in countries.chunked(ConfirmedChangeDiff.MAX_DISCOVERIES)) {
        val current = ResolvedCollectibles(entityIds = batch.toSet())
        for (discovery in ConfirmedChangeDiff.diff(prior, current).discoveries) {
            if (discovery.kind != DiscoveryKind.NEW_ENTITY) continue
            val id = UUID.fromString(discovery.refId)
            add(
                source.copy(
                    kind = LiveMomentKind.NEW_COUNTRY,
                    placeEntityId = id,
                    payload = LiveMomentPayload(countryEntityId = id, ordinal = after.size, denominator = denominator),
                ),
            )
        }
    }
    for (batch in completedSets.chunked(ConfirmedChangeDiff.MAX_DISCOVERIES)) {
        val current = ResolvedCollectibles(completedSetIds = batch.toSet())
        for (discovery in ConfirmedChangeDiff.diff(prior, current).discoveries) {
            if (discovery.kind != DiscoveryKind.SET_COMPLETED) continue
            val id = UUID.fromString(discovery.refId)
            add(milestone("SET:$id", LiveMomentPayload(collectionId = id)))
        }
    }
    for (threshold in setOf(10, 25, 50, 75, 100, 150, denominator)) {
        if (before.size < threshold && threshold <= after.size) {
            add(milestone("COUNTRIES:$threshold", LiveMomentPayload(count = threshold)))
        }
    }
}
