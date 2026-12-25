package io.tripventory.achievements.api

import io.tripventory.achievements.application.AchievementService
import io.tripventory.achievements.application.AchievementsView
import io.tripventory.achievements.application.PlaceImpact
import io.tripventory.achievements.application.PlaceImpactSelection
import io.tripventory.achievements.application.PlaceImpactPlace
import io.tripventory.achievements.application.PlaceImpactService
import io.tripventory.achievements.application.PlaceImpactSetProgress
import io.tripventory.achievements.application.PlaceImpactTravelPoints
import io.tripventory.achievements.application.PlaceImpactTrophyTier
import io.tripventory.identity.CurrentUserProvider
import io.tripventory.geography.api.LanguagePreferences
import org.springframework.web.bind.annotation.RequestHeader
import io.tripventory.shared.api.PlaceImpactDto
import io.tripventory.shared.api.PlaceImpactPlaceDto
import io.tripventory.shared.api.PlaceImpactPlaceRequestDto
import io.tripventory.shared.api.PlaceImpactRequestDto
import io.tripventory.shared.api.PlaceImpactSetProgressDto
import io.tripventory.shared.api.PlaceImpactTrophyTierDto
import io.tripventory.shared.api.PlaceImpactTravelPointsDto
import jakarta.validation.Valid
import org.springframework.http.CacheControl
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** Explorer progress, `TP` breakdown and trophy tiers with their qualifying evidence IDs (TV-241). */
@RestController
@RequestMapping("/api/v1/achievements")
class AchievementController(
    private val achievements: AchievementService,
    private val placeImpact: PlaceImpactService,
    private val currentUser: CurrentUserProvider,
) {
    @GetMapping
    fun achievements(@RequestHeader(name = "Accept-Language", required = false) language: String? = null): AchievementsView =
        achievements.cabinet(currentUser.requireUserId(), LanguagePreferences.fromAcceptLanguage(language).baseTag)

    /** Private, non-cacheable read-only what-if for selected places; nothing is written. */
    @PostMapping("/place-impact")
    fun placeImpact(@Valid @RequestBody request: PlaceImpactRequestDto): ResponseEntity<PlaceImpactDto> =
        ResponseEntity.ok()
            .cacheControl(CacheControl.noStore())
            .body(
                placeImpact.evaluate(
                    currentUser.requireUserId(),
                    request.places.map {
                        PlaceImpactSelection(
                            placeId = UUID.fromString(it.placeId),
                            countryGeoEntityIds = it.countryGeoEntityIds.orEmpty().map(UUID::fromString).toSet(),
                        )
                    },
                ).toDto()
            )
}

private fun PlaceImpact.toDto() = PlaceImpactDto(
    places = places.map { it.toDto() },
    travelPoints = travelPoints.toDto(),
    setProgress = setProgress.map { it.toDto() },
    newlyUnlockedTrophyTiers = newlyUnlockedTrophyTiers.map { it.toDto() },
    unavailableFamilyIds = unavailableFamilyIds,
)

private fun PlaceImpactPlace.toDto() = PlaceImpactPlaceDto(
    placeId = placeId.toString(),
    alreadyBeen = alreadyBeen,
    availableCountrySideIds = availableCountrySideIds.map(UUID::toString),
    selectedCountrySideIds = selectedCountrySideIds.map(UUID::toString),
    requiresCountrySide = requiresCountrySide,
)

private fun PlaceImpactTravelPoints.toDto() = PlaceImpactTravelPointsDto(
    beforeTotal = beforeTotal,
    afterTotal = afterTotal,
    entityDelta = entityDelta,
    trophyDelta = trophyDelta,
    totalDelta = totalDelta,
    resolved = resolved,
)

private fun PlaceImpactSetProgress.toDto() = PlaceImpactSetProgressDto(
    collectionId = collectionId.toString(),
    systemCode = systemCode,
    editionToken = editionToken,
    beforeCollected = beforeCollected,
    afterCollected = afterCollected,
    total = total,
)

private fun PlaceImpactTrophyTier.toDto() = PlaceImpactTrophyTierDto(
    familyId = familyId,
    titleKey = titleKey,
    tier = tier.name,
)
