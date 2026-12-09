package io.tripventory.achievements.api

import io.tripventory.achievements.application.AchievementService
import io.tripventory.achievements.application.AchievementsView
import io.tripventory.identity.CurrentUserProvider
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** Explorer progress, `TP` breakdown and trophy tiers with their qualifying evidence IDs (TV-241). */
@RestController
@RequestMapping("/api/v1/achievements")
class AchievementController(
    private val achievements: AchievementService,
    private val currentUser: CurrentUserProvider,
) {
    @GetMapping
    fun achievements(): AchievementsView = achievements.achievements(currentUser.requireUserId())
}
