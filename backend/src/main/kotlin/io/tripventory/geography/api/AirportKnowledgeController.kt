package io.tripventory.geography.api

import io.tripventory.geography.application.AirportKnowledgeReader
import io.tripventory.shared.api.AirportKnowledgeBatchRequestDto
import io.tripventory.shared.api.AirportKnowledgeBatchResponseDto
import io.tripventory.shared.api.AirportKnowledgeDto
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.time.Clock
import java.time.LocalDate

/** `GET /api/v1/airports/{iata}/knowledge` (TV-1040) and opt-in details/batch (TV-1198). */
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
        @RequestParam(name = "includeDetails", defaultValue = "false") includeDetails: Boolean = false,
    ): AirportKnowledgeDto =
        if (includeDetails) {
            knowledge.knowledgeWithDetails(iata, LocalDate.now(clock), acceptLanguage.orEmpty(), true)
        } else {
            knowledge.knowledge(iata, LocalDate.now(clock), acceptLanguage.orEmpty())
        }

    @PostMapping("/knowledge/batch")
    fun airportKnowledgeBatch(
        @RequestBody request: AirportKnowledgeBatchRequestDto,
        @RequestHeader(name = "Accept-Language", required = false) acceptLanguage: String?,
    ): AirportKnowledgeBatchResponseDto =
        knowledge.knowledgeBatch(request.iataCodes, LocalDate.now(clock), acceptLanguage.orEmpty(), request.includeDetails)
}
