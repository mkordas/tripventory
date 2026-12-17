package io.tripventory.compose.explore

import io.tripventory.shared.api.WantAction
import io.tripventory.shared.explore.EvidenceChronology
import io.tripventory.shared.explore.ExploreState
import io.tripventory.shared.explore.FulfilmentStatus
import io.tripventory.shared.explore.InkState
import io.tripventory.shared.explore.WantEpisode
import io.tripventory.shared.offline.MutationState
import io.tripventory.shared.offline.PendingMutation
import io.tripventory.shared.offline.WantMutationEnvelope
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.Json

/** Want control shared by the list and the entity page. Want never awards Travel Points. */
internal enum class WantControl { WANT, GO_AGAIN }

/** One active evidence the owner may explicitly count toward an open dream. */
internal data class LinkableVisit(val evidenceId: String, val on: LocalDate?)

/**
 * Derived Been/Want actions for one place.
 *
 * Fulfilment comes only from [ExploreState.project]. A historical import, a same-day visit,
 * or an indeterminate date leaves the dream open. Nothing here writes a visit or TP.
 */
internal data class PlaceActionModel(
    val ink: InkState,
    val been: Boolean,
    val wantControl: WantControl,
    val wantSelected: Boolean,
    val wantAction: WantAction,
    val offerFulfilmentLink: Boolean,
    val linkableVisits: List<LinkableVisit>,
    val offerUnlink: Boolean,
    val closedEpisodeIds: List<String>,
    val conflictIds: List<String>,
    /** Conflicted UNDO cannot be retried: the server also requires the original receipt revision. */
    val retryableConflictIds: Set<String> = conflictIds.toSet(),
    val beenUncertain: Boolean,
    val wantBlocked: Boolean,
    val awardsTravelPoints: Boolean = false,
)

internal data class BulkWantStep(val placeId: String, val action: WantAction)

internal fun placeActionModel(
    state: ExploreState,
    placeId: String,
    conflictIds: List<String> = emptyList(),
    retryableConflictIds: Set<String> = conflictIds.toSet(),
): PlaceActionModel {
    val projection = state.project(placeId)
    val episodes = state.wantEpisodesByPlace[placeId].orEmpty().filter { it.placeId == placeId }
    val open = openEpisode(episodes, projection.fulfilment)
    val active = state.evidencesByPlace[placeId].orEmpty().filter { it.active && it.placeId == placeId }
    val linkable = if (open == null) {
        emptyList()
    } else {
        active.mapNotNull { evidence ->
            if (ExploreState.evaluateChronology(evidence, open) == EvidenceChronology.INDETERMINATE) {
                LinkableVisit(evidence.evidenceId, evidence.earliestKnownDate)
            } else {
                null
            }
        }
    }
    val fulfilmentOpen = projection.fulfilment as? FulfilmentStatus.Open
    val fulfilled = projection.fulfilment as? FulfilmentStatus.Fulfilled
    val blocked = conflictIds.isNotEmpty()
    return PlaceActionModel(
        ink = projection.inkState,
        been = projection.isBeen,
        wantControl = if (projection.isBeen) WantControl.GO_AGAIN else WantControl.WANT,
        wantSelected = projection.hasOpenWant,
        wantAction = if (projection.hasOpenWant) WantAction.CLEAR else WantAction.SET,
        offerFulfilmentLink = !blocked && fulfilmentOpen?.hasIndeterminateEvidence == true && linkable.isNotEmpty(),
        linkableVisits = if (blocked) emptyList() else linkable,
        offerUnlink = !blocked && fulfilled?.explicit == true,
        closedEpisodeIds = episodes.filter { !it.isOpen }.map { it.episodeId },
        conflictIds = conflictIds,
        retryableConflictIds = retryableConflictIds,
        beenUncertain = projection.isBeenUncertain,
        wantBlocked = blocked,
        awardsTravelPoints = false,
    )
}

/** Bulk Want never includes Been. Steps skip places the action would not change, so undo is exact. */
internal fun bulkWantSteps(
    placeIds: Iterable<String>,
    action: WantAction,
    hasOpenWant: (String) -> Boolean,
): List<BulkWantStep> {
    require(action == WantAction.SET || action == WantAction.CLEAR) { "Bulk Want is set or clear only" }
    val steps = ArrayList<BulkWantStep>()
    val seen = HashSet<String>()
    for (placeId in placeIds) {
        if (!seen.add(placeId)) continue
        val open = hasOpenWant(placeId)
        if (action == WantAction.SET && !open) steps.add(BulkWantStep(placeId, WantAction.SET))
        if (action == WantAction.CLEAR && open) steps.add(BulkWantStep(placeId, WantAction.CLEAR))
    }
    return steps
}

/** Inverse of [bulkWantSteps], last change first. */
internal fun undoBulkWant(applied: List<BulkWantStep>): List<BulkWantStep> =
    applied.asReversed().map { step ->
        val inverse = if (step.action == WantAction.SET) WantAction.CLEAR else WantAction.SET
        step.copy(action = inverse)
    }

internal data class WantConflictRef(val id: String, val retryable: Boolean)

internal fun wantConflictRefs(conflicts: List<PendingMutation>, placeId: String): List<WantConflictRef> =
    conflicts.mapNotNull { mutation ->
        if (mutation.mutationType != "WANT_MUTATE" || mutation.state != MutationState.CONFLICT) return@mapNotNull null
        val command = runCatching { conflictJson.decodeFromString(WantMutationEnvelope.serializer(), mutation.payloadJson) }
            .getOrNull()
            ?.wantMutation
            ?: return@mapNotNull null
        if (command.geoEntityId != placeId) return@mapNotNull null
        WantConflictRef(mutation.clientMutationId, retryable = command.action != WantAction.UNDO)
    }

internal fun wantConflictIds(conflicts: List<PendingMutation>, placeId: String): List<String> =
    wantConflictRefs(conflicts, placeId).map { it.id }

/** Bulk undo is only for operations the server can still reverse. A conflicted or discarded one is not. */
internal fun offeredUndoSteps(steps: List<AppliedBulkWant>, conflicts: List<PendingMutation>): List<AppliedBulkWant> {
    val blocked = conflicts.mapNotNullTo(HashSet()) { mutation ->
        if (mutation.mutationType == "WANT_MUTATE" && mutation.state == MutationState.CONFLICT) {
            mutation.clientMutationId
        } else {
            null
        }
    }
    return steps.filterNot { it.operationId in blocked }
}

private fun openEpisode(episodes: List<WantEpisode>, fulfilment: FulfilmentStatus): WantEpisode? {
    val episodeId = when (fulfilment) {
        is FulfilmentStatus.Open -> fulfilment.episodeId
        is FulfilmentStatus.Fulfilled -> fulfilment.episodeId
        FulfilmentStatus.None -> null
    }
    val matched = episodeId?.let { id -> episodes.firstOrNull { it.isOpen && it.episodeId == id } }
    if (matched != null) return matched
    return episodes.filter { it.isOpen }.maxWithOrNull(
        compareBy<WantEpisode> { it.wantedOn }
            .thenBy { it.wantedAtEpochMs ?: Long.MIN_VALUE }
            .thenBy { it.version }
            .thenBy { it.episodeId },
    )
}

private val conflictJson = Json { ignoreUnknownKeys = true }
