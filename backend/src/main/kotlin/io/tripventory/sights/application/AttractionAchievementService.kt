package io.tripventory.sights.application

import io.tripventory.common.NotFoundException
import io.tripventory.common.UserTimelineLock
import io.tripventory.sights.domain.AchievementObservation
import io.tripventory.sights.domain.AttractionAchievement
import io.tripventory.sights.domain.AttractionAchievementKey
import io.tripventory.shared.api.AchievementElevationExtremaDto
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

interface AttractionAchievementRepository {
    fun list(userId: UUID, parentId: UUID, language: String): List<AttractionAchievement>
    fun isTerritorialUnit(id: UUID): Boolean

    /** Highest and lowest observed elevation over the user's active confirmations, with at most [tieSample] tied sites each. */
    fun elevationExtrema(userId: UUID, language: String, tieSample: Int): AchievementElevationExtremaDto
    fun confirm(userId: UUID, key: AttractionAchievementKey, observation: AchievementObservation): Boolean
    fun revoke(userId: UUID, key: AttractionAchievementKey)

    /** Upserts and publishes the catalogue; definitions that left it are unpublished, never deleted, so confirmations survive. */
    fun syncCatalog(definitions: List<AttractionAchievementDefinition>)
}

@Service
class AttractionAchievementService(
    private val repository: AttractionAchievementRepository,
    private val timelineLock: UserTimelineLock,
) {
    @Transactional(readOnly = true)
    fun list(userId: UUID, parentId: UUID, language: String) = repository.list(userId, parentId, language)

    /** One bounded read for the Record Book; never fans out per parent and never reads an archive export. */
    @Transactional(readOnly = true)
    fun elevationExtrema(userId: UUID, language: String) = repository.elevationExtrema(userId, language, ELEVATION_TIE_SAMPLE)

    @Transactional
    fun confirm(userId: UUID, key: AttractionAchievementKey, observation: AchievementObservation) {
        observation.observedElevationMeters?.let { require(it in -500..9000) { "Observed elevation must be between -500 and 9000 m" } }
        // Local dates may already be "tomorrow" in UTC+14; anything later is a date nobody can have stood there yet.
        observation.observedOn?.let { require(!it.isAfter(LocalDate.now(ZoneOffset.UTC).plusDays(1))) { "Observation date cannot be in the future" } }
        observation.observedTerritoryId?.let {
            require(repository.isTerritorialUnit(it)) { "Observation territory must be a territorial unit" }
        }
        timelineLock.lock(userId)
        if (!repository.confirm(userId, key, observation)) throw NotFoundException("Achievement is unavailable")
    }

    @Transactional
    fun revoke(userId: UUID, key: AttractionAchievementKey) {
        timelineLock.lockIfExists(userId)
        repository.revoke(userId, key)
    }

    private companion object {
        const val ELEVATION_TIE_SAMPLE = 5
    }
}
