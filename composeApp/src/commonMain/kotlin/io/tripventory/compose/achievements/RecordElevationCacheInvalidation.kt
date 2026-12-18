package io.tripventory.compose

import io.tripventory.shared.api.AchievementObservationDto
import io.tripventory.shared.offline.OfflineReadCache

/** Invalidate the same account's Records copy before the achievement UI reports a successful edit. */
internal fun TravelDataApi.invalidateObservedElevationsAfterAchievementWrites(cache: OfflineReadCache): TravelDataApi {
    val upstream = this
    return object : TravelDataApi by upstream {
        override suspend fun confirmAttractionAchievement(attractionId: String, slug: String, observation: AchievementObservationDto) {
            upstream.confirmAttractionAchievement(attractionId, slug, observation)
            cache.remove(OfflineReadCache.KEY_OBSERVED_ELEVATIONS)
        }

        override suspend fun revokeAttractionAchievement(attractionId: String, slug: String) {
            upstream.revokeAttractionAchievement(attractionId, slug)
            cache.remove(OfflineReadCache.KEY_OBSERVED_ELEVATIONS)
        }
    }
}
