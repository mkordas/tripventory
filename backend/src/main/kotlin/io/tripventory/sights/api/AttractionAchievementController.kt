package io.tripventory.sights.api

import io.tripventory.sights.application.CuratedSightCatalogLoader
import io.tripventory.geography.api.LanguagePreferences
import io.tripventory.identity.CurrentUserProvider
import io.tripventory.sights.application.AttractionAchievementService
import io.tripventory.sights.domain.AchievementObservation
import io.tripventory.sights.domain.AttractionAchievementKey
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

@RestController
@RequestMapping("/api/v1/sights/{parentId}/achievements")
class AttractionAchievementController(
    private val achievements: AttractionAchievementService,
    private val currentUser: CurrentUserProvider,
) {
    @GetMapping
    fun list(
        @PathVariable parentId: UUID,
        @RequestHeader(name = "Accept-Language", required = false) acceptLanguage: String?,
    ) = achievements.list(currentUser.requireUserId(), CuratedSightCatalogLoader.currentId(parentId), LanguagePreferences.fromAcceptLanguage(acceptLanguage).baseTag)

    @PutMapping("/{slug}/confirmation")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun confirm(
        @PathVariable parentId: UUID,
        @PathVariable slug: String,
        @RequestBody observation: AchievementObservation,
    ) = achievements.confirm(currentUser.requireUserId(), AttractionAchievementKey(CuratedSightCatalogLoader.currentId(parentId), slug), observation)

    @DeleteMapping("/{slug}/confirmation")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun revoke(@PathVariable parentId: UUID, @PathVariable slug: String) =
        achievements.revoke(currentUser.requireUserId(), AttractionAchievementKey(CuratedSightCatalogLoader.currentId(parentId), slug))
}
