package io.tripventory.sights.application

import io.tripventory.common.NotFoundException
import io.tripventory.common.UserTimelineLock
import io.tripventory.sights.domain.AchievementObservation
import io.tripventory.sights.domain.AttractionAchievement
import io.tripventory.sights.domain.AttractionAchievementKey
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

interface AttractionAchievementRepository {
    fun list(userId: UUID, parentId: UUID, language: String): List<AttractionAchievement>
    fun isTerritorialUnit(id: UUID): Boolean
    fun confirm(userId: UUID, key: AttractionAchievementKey, observation: AchievementObservation): Boolean
    fun revoke(userId: UUID, key: AttractionAchievementKey)
}

@Service
class AttractionAchievementService(
    private val repository: AttractionAchievementRepository,
    private val timelineLock: UserTimelineLock,
) {
    @Transactional(readOnly = true)
    fun list(userId: UUID, parentId: UUID, language: String) = repository.list(userId, parentId, language)

    @Transactional
    fun confirm(userId: UUID, key: AttractionAchievementKey, observation: AchievementObservation) {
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
}
