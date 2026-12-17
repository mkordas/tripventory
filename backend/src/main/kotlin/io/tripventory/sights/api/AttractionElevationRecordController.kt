package io.tripventory.sights.api

import io.tripventory.geography.api.LanguagePreferences
import io.tripventory.identity.CurrentUserProvider
import io.tripventory.sights.application.AttractionAchievementService
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** Owner-only observed-elevation extremes for the Record Book (TV-346). */
@RestController
@RequestMapping("/api/v1/sights/achievement-elevations")
class AttractionElevationRecordController(
    private val achievements: AttractionAchievementService,
    private val currentUser: CurrentUserProvider,
) {
    @GetMapping
    fun extrema(@RequestHeader(name = "Accept-Language", required = false) acceptLanguage: String?) =
        achievements.elevationExtrema(currentUser.requireUserId(), LanguagePreferences.fromAcceptLanguage(acceptLanguage).baseTag)
}
