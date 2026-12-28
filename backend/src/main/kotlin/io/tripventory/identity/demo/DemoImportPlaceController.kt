package io.tripventory.identity.demo

import io.tripventory.story.application.JdbcPlaceCandidateResolver
import org.springframework.http.HttpStatus
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.server.ResponseStatusException

@RestController
class DemoImportPlaceController(private val places: JdbcPlaceCandidateResolver, private val sessions: DemoSessions) {
    data class Place(val name: String, val countryCode: String, val type: String)

    @PostMapping("/api/v1/stories/import-place")
    fun resolve(@RequestBody place: Place): Map<String, String?> {
        if (!sessions.importEnabled || SecurityContextHolder.getContext().authentication !is DemoAuthentication) {
            throw ResponseStatusException(HttpStatus.FORBIDDEN)
        }
        return mapOf("geoEntityId" to places.exactImportPlace(place.name, place.countryCode, place.type))
    }
}
