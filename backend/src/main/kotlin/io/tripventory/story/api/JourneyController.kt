package io.tripventory.story.api

import io.tripventory.identity.CurrentUserProvider
import io.tripventory.shared.api.SavedJourneyDto
import io.tripventory.shared.api.UpdateJourneyRequestDto
import io.tripventory.story.application.JourneyService
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

@RestController
@RequestMapping("/api/v1/journeys")
class JourneyController(
    private val journeys: JourneyService,
    private val currentUser: CurrentUserProvider
) {
    @GetMapping
    fun list(): List<SavedJourneyDto> = journeys.list(currentUser.requireUserId())

    @GetMapping("/{id}")
    fun get(@PathVariable id: UUID): SavedJourneyDto = journeys.get(currentUser.requireUserId(), id)

    @PutMapping("/{id}")
    fun update(@PathVariable id: UUID, @RequestBody request: UpdateJourneyRequestDto): SavedJourneyDto =
        journeys.update(currentUser.requireUserId(), id, request)

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun delete(
        @PathVariable id: UUID,
        @RequestParam(defaultValue = "false") deleteCreatedActivities: Boolean
    ) = journeys.softDelete(currentUser.requireUserId(), id, deleteCreatedActivities)

    @PostMapping("/{id}/restore")
    fun restore(
        @PathVariable id: UUID,
        @RequestParam(defaultValue = "true") restoreCreatedActivities: Boolean
    ): SavedJourneyDto = journeys.restore(currentUser.requireUserId(), id, restoreCreatedActivities)
}
