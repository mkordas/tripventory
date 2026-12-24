package io.tripventory.achievements.api

import io.tripventory.achievements.application.AchievementService
import io.tripventory.achievements.application.PlaceImpact
import io.tripventory.achievements.application.PlaceImpactPlace
import io.tripventory.achievements.application.PlaceImpactSelection
import io.tripventory.achievements.application.PlaceImpactService
import io.tripventory.achievements.application.PlaceImpactSetProgress
import io.tripventory.achievements.application.PlaceImpactTrophyTier
import io.tripventory.achievements.application.PlaceImpactTravelPoints
import io.tripventory.identity.CurrentUserProvider
import io.tripventory.shared.api.PlaceImpactPlaceRequestDto
import io.tripventory.shared.api.PlaceImpactRequestDto
import io.tripventory.shared.domain.RarityTier
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`

class PlaceImpactControllerTest {
    private val userId = UUID.randomUUID()
    private val placeId = UUID.randomUUID()
    private val countryId = UUID.randomUUID()
    private val collectionId = UUID.randomUUID()
    private val achievements = mock(AchievementService::class.java)
    private val service = mock(PlaceImpactService::class.java)
    private val currentUser = object : CurrentUserProvider {
        override fun requireUserId(): UUID = userId
    }
    private val controller = AchievementController(achievements, service, currentUser)

    @Test
    fun `place impact is private non-cacheable and maps canonical ids and unknowns`() {
        `when`(service.evaluate(userId, listOf(PlaceImpactSelection(placeId, setOf(countryId))))).thenReturn(
            PlaceImpact(
                places = listOf(PlaceImpactPlace(placeId, false, listOf(countryId), listOf(countryId), false)),
                travelPoints = PlaceImpactTravelPoints(0, 2, 1, 1, 2, true),
                setProgress = listOf(PlaceImpactSetProgress(collectionId, "TEST_SET", 1, 0, 1, 2)),
                newlyUnlockedTrophyTiers = listOf(PlaceImpactTrophyTier("test-family", "test.family", RarityTier.COMMON)),
                unavailableFamilyIds = listOf("missing-family"),
            )
        )

        val response = controller.placeImpact(
            PlaceImpactRequestDto(listOf(PlaceImpactPlaceRequestDto(placeId.toString(), listOf(countryId.toString()))))
        )
        val body = response.body!!

        assertEquals(200, response.statusCode.value())
        assertEquals("no-store", response.headers.cacheControl)
        assertEquals(placeId.toString(), body.places.single().placeId)
        assertEquals(2, body.travelPoints.totalDelta)
        assertEquals(1, body.setProgress.single().afterCollected)
        assertEquals("test.family", body.newlyUnlockedTrophyTiers.single().titleKey)
        assertEquals(listOf("missing-family"), body.unavailableFamilyIds)
        verify(service).evaluate(userId, listOf(PlaceImpactSelection(placeId, setOf(countryId))))
    }
}
