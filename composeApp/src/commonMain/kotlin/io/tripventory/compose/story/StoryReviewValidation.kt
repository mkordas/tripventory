package io.tripventory.compose.story

import io.tripventory.shared.api.StoryReconstructionDto

internal fun StoryReconstructionDto.hasUnresolvedSelectedVisit(): Boolean =
    (journeys.filter { it.included }.flatMap { it.visits } + standaloneVisits).any {
        it.included && (it.needsResolution || it.geoEntityId == null)
    }
