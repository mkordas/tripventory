package io.tripventory.experience.api

import io.tripventory.experience.application.ExperienceGuideService
import io.tripventory.geography.api.LanguagePreferences
import io.tripventory.shared.api.ExperienceGuideDto
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** Public catalogue data: no user scope. `204` when the place has no verified experience field (TV-1035). */
@RestController
@RequestMapping("/api/v1/places")
class ExperienceController(private val guides: ExperienceGuideService) {
    @GetMapping("/{id}/experience")
    fun experience(
        @PathVariable id: UUID,
        @RequestHeader(name = "Accept-Language", required = false) acceptLanguage: String?,
    ): ResponseEntity<ExperienceGuideDto> {
        val locale = LanguagePreferences.fromAcceptLanguage(acceptLanguage).baseTag
        val guide = guides.guideFor(id, locale)
        return if (guide == null) {
            ResponseEntity.noContent().varyBy(HttpHeaders.ACCEPT_LANGUAGE).build()
        } else {
            ResponseEntity.ok().varyBy(HttpHeaders.ACCEPT_LANGUAGE).body(guide)
        }
    }
}
