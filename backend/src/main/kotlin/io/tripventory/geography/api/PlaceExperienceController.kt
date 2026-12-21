package io.tripventory.geography.api

import io.tripventory.geography.application.ExperienceGuideReader
import io.tripventory.shared.api.ExperienceGuideDto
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
class PlaceExperienceController(
    private val reader: ExperienceGuideReader,
    private val clock: Clock,
) {
    @GetMapping("/{id}/experience")
    fun experience(
        @PathVariable id: UUID,
        @RequestHeader(name = "Accept-Language", required = false) acceptLanguage: String?,
    ): ResponseEntity<ExperienceGuideDto> {
        val dto = reader.guide(id, LanguagePreferences.fromAcceptLanguage(acceptLanguage), LocalDate.now(clock))
        return if (dto != null) ResponseEntity.ok(dto) else ResponseEntity.noContent().build()
    }
}
