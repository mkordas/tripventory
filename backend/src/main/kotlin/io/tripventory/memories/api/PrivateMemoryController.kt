package io.tripventory.memories.api

import io.tripventory.identity.CurrentUserProvider
import io.tripventory.memories.application.PrivateMemoryService
import io.tripventory.shared.api.SavePrivateMemoryDto
import org.springframework.http.CacheControl
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

@RestController
@RequestMapping("/api/v1/account/memories")
class PrivateMemoryController(
    private val currentUser: CurrentUserProvider,
    private val service: PrivateMemoryService
) {
    @GetMapping
    fun list() = privateResponse(service.list(currentUser.requireUserId()))

    @GetMapping("/{id}")
    fun get(@PathVariable id: UUID) = privateResponse(service.get(currentUser.requireUserId(), id))

    @PutMapping("/{id}")
    fun save(@PathVariable id: UUID, @RequestBody request: SavePrivateMemoryDto) =
        privateResponse(service.save(currentUser.requireUserId(), id, request))

    @DeleteMapping("/{id}")
    fun delete(@PathVariable id: UUID, @RequestParam expectedVersion: Long): ResponseEntity<Void> {
        service.delete(currentUser.requireUserId(), id, expectedVersion)
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build()
    }

    private fun <T : Any> privateResponse(body: T) = ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body)
}
