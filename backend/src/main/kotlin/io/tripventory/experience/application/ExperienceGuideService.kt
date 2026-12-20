package io.tripventory.experience.application

import io.tripventory.shared.api.ExperienceGuideDto
import org.springframework.stereotype.Service
import java.util.UUID

fun interface ExperiencePlaceAvailability {
    fun isActiveAttraction(id: UUID): Boolean
}

/** Do not serve packaged guide data for a place retired after the catalogue was loaded. */
@Service
class ExperienceGuideService(
    private val catalogue: ExperienceCatalogue,
    private val availability: ExperiencePlaceAvailability,
) {
    fun guideFor(id: UUID, locale: String?): ExperienceGuideDto? {
        val guide = catalogue.guideFor(id, locale) ?: return null
        return guide.takeIf { availability.isActiveAttraction(id) }
    }
}
