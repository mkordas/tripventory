package io.tripventory.geography.api

import io.tripventory.geography.infrastructure.jdbc.JdbcPlaceSearchRepository
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

@RestController
@RequestMapping("/api/v1/places")
class PlaceController(private val places: JdbcPlaceSearchRepository) {
    @GetMapping
    fun search(
        @RequestParam query: String,
        @RequestParam(required = false) type: String?,
        @RequestParam(defaultValue = "20") limit: Int,
        @RequestHeader(name = "Accept-Language", required = false) acceptLanguage: String?
    ): List<PlaceResponse> {
        require(query.isNotBlank()) { "Place query must not be blank" }
        require(limit in 1..100) { "Limit must be between 1 and 100" }
        val normalizedType = type?.uppercase()?.also {
            require(it in setOf("CITY", "ATTRACTION", "TERRITORIAL_UNIT", "TRANSPORT_HUB", "AIRPORT")) { "Unsupported place type" }
        }
        val language = LanguagePreferences.fromAcceptLanguage(acceptLanguage)
        return places.search(query, normalizedType, limit, language)
    }
}

data class PlaceResponse(
    val geoEntityId: UUID,
    val entityType: String,
    val name: String,
    val lifecycleStatus: String,
    val latitude: Double?,
    val longitude: Double?,
    val countryName: String? = null
)
