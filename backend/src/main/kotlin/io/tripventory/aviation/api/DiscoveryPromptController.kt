package io.tripventory.aviation.api

import io.tripventory.aviation.application.DiscoveryPromptService
import io.tripventory.geography.api.LanguagePreferences
import io.tripventory.identity.CurrentUserProvider
import io.tripventory.shared.api.DiscoveryPromptDto
import io.tripventory.shared.api.DiscoveryPromptsResponseDto
import jakarta.validation.Valid
import jakarta.validation.constraints.Pattern
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** TV-256: derived Tier C prompts. GET is a pure read; the only write is a user's dismissal. */
@RestController
@RequestMapping("/api/v1/flights/discovery-prompts")
class DiscoveryPromptController(
    private val prompts: DiscoveryPromptService,
    private val currentUser: CurrentUserProvider
) {
    @GetMapping
    fun list(
        @RequestHeader(name = "Accept-Language", required = false) acceptLanguage: String?,
        @RequestParam(name = "radiusKm", required = false) radiusKm: Int? = null
    ): DiscoveryPromptsResponseDto {
        val view = prompts.prompts(currentUser.requireUserId(), LanguagePreferences.fromAcceptLanguage(acceptLanguage), radiusKm)
        return DiscoveryPromptsResponseDto(
            prompts = view.prompts.map {
                DiscoveryPromptDto(
                    it.key, it.kind.name, it.flightId, it.nextFlightId, it.sightId, it.sightCategory, it.unesco, it.args,
                    it.suggestedDate, it.suggestedTime, it.arrivalDate, it.arrivalTime, it.driveMinutes, it.airportIds,
                    it.roadTripId, it.gpxCandidateId, it.countedByDefault, it.artKey
                )
            },
            dismissedCount = view.dismissedCount,
            radiusKm = view.radiusKm,
            nextRadiusKm = view.nextRadiusKm
        )
    }

    @PostMapping("/dismiss")
    fun dismiss(@Valid @RequestBody request: DismissDiscoveryPromptRequest) {
        prompts.dismiss(currentUser.requireUserId(), request.key)
    }
}

data class DismissDiscoveryPromptRequest(
    @field:Pattern(
        regexp = "^(BORDERLINE_LAYOVER|DATE_ONLY_LAYOVER|OPEN_JAW_GAP|NEARBY_WONDER)\\|[0-9a-fA-F-]{36}(\\|[0-9a-fA-F-]{36})?$",
        message = "Unknown discovery prompt key"
    )
    val key: String
)
