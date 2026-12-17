package io.tripventory.explore.api

import io.tripventory.explore.application.ExploreService
import io.tripventory.identity.CurrentUserProvider
import io.tripventory.shared.api.ExploreStateDto
import io.tripventory.shared.api.WantAction
import io.tripventory.shared.api.WantMutationDto
import io.tripventory.shared.api.WantMutationResultDto
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.ModelAttribute
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.context.request.WebRequest
import java.util.UUID

@RestController
@RequestMapping("/api/v1/explore")
class ExploreStateController(
    private val currentUser: CurrentUserProvider,
    private val service: ExploreService,
) {
    @ModelAttribute
    fun privateResponse(response: HttpServletResponse) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "private, no-store")
    }

    @GetMapping("/state")
    fun state(request: WebRequest): ResponseEntity<ExploreStateDto> {
        val state = service.state(currentUser.requireUserId())
        val etag = "\"${state.revision}\""
        return if (request.checkNotModified(etag)) {
            ResponseEntity.status(304).eTag(etag).build()
        } else {
            ResponseEntity.ok().eTag(etag).body(state)
        }
    }

    @GetMapping("/state/history")
    fun history(
        @RequestParam revision: String,
        @RequestParam(defaultValue = "0") offset: Int,
        @RequestParam(defaultValue = "50") limit: Int,
        @RequestParam(required = false) geoEntityId: UUID? = null,
    ) = service.history(currentUser.requireUserId(), revision, offset, limit, geoEntityId)

    @PutMapping("/want/{geoEntityId}")
    fun want(@PathVariable geoEntityId: UUID, @RequestBody command: WantMutationDto) =
        act(geoEntityId, command, setOf(WantAction.SET))

    @DeleteMapping("/want/{geoEntityId}")
    fun clear(@PathVariable geoEntityId: UUID, @RequestBody command: WantMutationDto) =
        act(geoEntityId, command, setOf(WantAction.CLEAR))

    @PostMapping("/want/{geoEntityId}/fulfilment")
    fun fulfilment(@PathVariable geoEntityId: UUID, @RequestBody command: WantMutationDto) =
        act(geoEntityId, command, setOf(WantAction.LINK, WantAction.UNLINK))

    @PostMapping("/want/{geoEntityId}/undo")
    fun undo(@PathVariable geoEntityId: UUID, @RequestBody command: WantMutationDto) =
        act(geoEntityId, command, setOf(WantAction.UNDO))

    @DeleteMapping("/want/{geoEntityId}/history")
    fun deleteHistory(@PathVariable geoEntityId: UUID, @RequestBody command: WantMutationDto) =
        act(geoEntityId, command, setOf(WantAction.DELETE_HISTORY))

    private fun act(geoEntityId: UUID, command: WantMutationDto, actions: Set<WantAction>): WantMutationResultDto {
        val owner = currentUser.requireUserId()
        require(command.action in actions) { "Want action does not match the endpoint." }
        return service.mutate(owner, geoEntityId, command)
    }
}
