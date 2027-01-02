package io.tripventory.experience.api

import io.tripventory.sights.application.CuratedSightCatalogLoader
import io.tripventory.experience.application.ExperienceGuideReader
import io.tripventory.geography.api.LanguagePreferences
import io.tripventory.shared.api.ExperienceGuideDto
import io.tripventory.shared.api.ExperienceCalendarEntryDto
import io.tripventory.shared.api.ExperienceCoverageDto
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.time.Clock
import java.time.LocalDate
import java.util.UUID

/** `GET /api/v1/places/{id}/experience`: returns structured Experience Intelligence or `204` when absent/stale. */
@RestController
@RequestMapping("/api/v1/places")
class ExperienceController(
    private val reader: ExperienceGuideReader,
    private val clock: Clock,
) {
    @GetMapping("/experience-coverage")
    fun coverage(): ExperienceCoverageDto = reader.coverage(LocalDate.now(clock))

    @GetMapping("/experience-calendar")
    fun calendar(): List<ExperienceCalendarEntryDto> = reader.calendar(LocalDate.now(clock))

    @GetMapping("/{id}/experience")
    fun experience(
        @PathVariable id: UUID,
        @RequestHeader(name = "Accept-Language", required = false) acceptLanguage: String?,
    ): ResponseEntity<ExperienceGuideDto> {
        val dto = reader.guide(CuratedSightCatalogLoader.currentId(id), LanguagePreferences.fromAcceptLanguage(acceptLanguage), LocalDate.now(clock))
            ?.copy(attractionId = id.toString())
        return if (dto != null) {
            ResponseEntity.ok().varyBy(HttpHeaders.ACCEPT_LANGUAGE).body(dto)
        } else {
            ResponseEntity.noContent().varyBy(HttpHeaders.ACCEPT_LANGUAGE).build()
        }
    }
}
