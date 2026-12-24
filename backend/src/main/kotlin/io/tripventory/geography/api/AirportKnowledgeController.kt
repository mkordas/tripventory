package io.tripventory.geography.api

import io.tripventory.geography.application.AirportKnowledgeReader
import io.tripventory.shared.api.AirportKnowledgeDto
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RestController
import java.time.Clock
import java.time.LocalDate

/** `GET /api/v1/airports/{iata}/knowledge` (TV-1040). */
@RestController
@RequestMapping("/api/v1/airports")
class AirportKnowledgeController(
    private val knowledge: AirportKnowledgeReader,
    private val clock: Clock,
) {
    @GetMapping("/{iata}/knowledge")
    fun airportKnowledge(
        @PathVariable iata: String,
        @RequestHeader(name = "Accept-Language", required = false) acceptLanguage: String?,
    ): AirportKnowledgeDto =
        knowledge.knowledge(iata, LocalDate.now(clock), acceptLanguage.orEmpty())
}
