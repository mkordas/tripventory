package io.tripventory.story.application

import java.util.UUID

/** Optional port implemented by StoryDraftService (OD-61) so confirming a story deletes its temporary draft atomically. */
interface StoryDraftCleanupPort {
    fun deleteForUser(userId: UUID, draftId: UUID)
}

/** Optional port implemented by TravelContextService (OD-60) so confirming a story may persist a user-accepted inferred base. */
interface StoryBaseAcceptancePort {
    fun acceptInferredBase(userId: UUID, geoEntityId: UUID, periodStartYear: Int?, periodEndYear: Int?)
}
