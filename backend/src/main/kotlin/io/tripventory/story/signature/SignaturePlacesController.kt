package io.tripventory.story.signature

import io.tripventory.shared.api.CityEquivalentDto
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** Authenticated read-only catalogue endpoint for OD-64 city-becomes-attraction substitution across every trip form. */
@RestController
@RequestMapping("/api/v1/places")
class SignaturePlacesController(
    private val engine: SignaturePlaceEngine
) {
    @GetMapping("/city-equivalents")
    fun cityEquivalents(@RequestParam("cityIds") cityIds: String): List<CityEquivalentDto> {
        val parsed = cityIds.split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .take(100)
            .mapNotNull { runCatching { UUID.fromString(it) }.getOrNull() }
        return engine.lookupCityEquivalents(parsed)
    }
}
