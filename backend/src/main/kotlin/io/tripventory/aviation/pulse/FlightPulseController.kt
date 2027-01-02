package io.tripventory.aviation.pulse

import io.tripventory.identity.CurrentUserProvider
import io.tripventory.shared.api.PulseDeviceDto
import io.tripventory.shared.api.PulseSaveDto
import org.springframework.http.CacheControl
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.*
import java.util.UUID

@RestController
@RequestMapping("/api/v1/flights/pulse")
class FlightPulseController(private val users: CurrentUserProvider, private val store: FlightPulseStore) {
    private fun <T : Any> privateResponse(value: T) = ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(value)

    @GetMapping
    fun batch() = privateResponse(store.batch(users.requireUserId()))

    @GetMapping("/{id}")
    fun detail(@PathVariable id: UUID, @RequestParam(required = false) before: Long?) =
        privateResponse(store.detail(users.requireUserId(), id, before))

    @PostMapping("/{id}")
    fun save(@PathVariable id: UUID, @RequestBody request: PulseSaveDto) =
        privateResponse(store.save(users.requireUserId(), id, request))

    @PostMapping("/devices")
    fun register(@RequestBody device: PulseDeviceDto) {
        val user = users.requireUserId()
        val auth = org.springframework.security.core.context.SecurityContextHolder.getContext().authentication
        val principal = (auth as? io.tripventory.identity.security.FirstPartySessionAuthenticationToken)?.sessionPrincipal
            ?: throw org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN)
        store.register(user, device, principal.sessionId)
    }

    @DeleteMapping("/devices/{id}")
    fun forget(@PathVariable id: UUID) {
        store.forget(users.requireUserId(), id)
    }
}
