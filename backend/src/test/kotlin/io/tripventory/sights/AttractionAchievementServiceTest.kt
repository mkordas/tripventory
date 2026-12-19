package io.tripventory.sights

import io.tripventory.common.UserTimelineLock
import io.tripventory.sights.application.AttractionAchievementDefinition
import io.tripventory.sights.application.AttractionAchievementRepository
import io.tripventory.sights.application.AttractionAchievementService
import io.tripventory.sights.domain.AchievementObservation
import io.tripventory.sights.domain.AttractionAchievement
import io.tripventory.sights.domain.AttractionAchievementKey
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

/** Input validation runs before any lock or write, so no database is needed. */
class AttractionAchievementServiceTest {
    private val repository = object : AttractionAchievementRepository {
        override fun list(userId: UUID, parentId: UUID, language: String) = emptyList<AttractionAchievement>()
        override fun isTerritorialUnit(id: UUID) = true
        override fun confirm(userId: UUID, key: AttractionAchievementKey, observation: AchievementObservation) =
            error("must not be reached for invalid input")
        override fun elevationExtrema(userId: UUID, language: String, tieSample: Int) =
            io.tripventory.shared.api.AchievementElevationExtremaDto()
        override fun revoke(userId: UUID, key: AttractionAchievementKey) = Unit
        override fun syncCatalog(definitions: List<AttractionAchievementDefinition>) = Unit
    }
    private val service = AttractionAchievementService(repository, UserTimelineLock(JdbcTemplate()))
    private val key = AttractionAchievementKey(UUID.randomUUID(), "summit")

    @Test
    fun `elevation outside the catalogue range is rejected`() {
        listOf(-501, 9001).forEach {
            assertThrows(IllegalArgumentException::class.java) {
                service.confirm(UUID.randomUUID(), key, AchievementObservation(observedElevationMeters = it))
            }
        }
    }

    @Test
    fun `an observation date beyond tomorrow UTC is rejected`() {
        val tooLate = LocalDate.now(ZoneOffset.UTC).plusDays(2)
        assertThrows(IllegalArgumentException::class.java) {
            service.confirm(UUID.randomUUID(), key, AchievementObservation(observedOn = tooLate))
        }
    }
}
