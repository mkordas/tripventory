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

/** Optional port implemented by StoryDraftService so direct `/stories/parse` cannot bypass unfinished audio validation. */
interface StoryDraftValidationPort {
    /** Throws ConflictException when unsynced/failed chunks exist and [allowPartial] is false. Returns omission notices when partial is opted in. */
    fun assertReadyForParse(userId: UUID, draftId: UUID, allowPartial: Boolean): List<String>
}
