package io.tripventory.collections.api

import io.tripventory.collections.application.CollectionService
import io.tripventory.identity.CurrentUserProvider
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

@RestController
@RequestMapping("/api/v1/collections")
class CollectionController(private val collections: CollectionService, private val currentUser: CurrentUserProvider) {
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    fun create(@Valid @RequestBody request: CreateCollectionRequest) =
        collections.create(currentUser.requireUserId(), request.name, request.description)

    @GetMapping
    fun list() = collections.list(currentUser.requireUserId())

    @GetMapping("/{collectionId}/members")
    fun members(
        @PathVariable collectionId: UUID,
        @RequestHeader(name = "Accept-Language", required = false) acceptLanguage: String?
    ) = collections.members(currentUser.requireUserId(), collectionId, acceptLanguage ?: "en")

    @PutMapping("/{collectionId}/members/{geoEntityId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun add(@PathVariable collectionId: UUID, @PathVariable geoEntityId: UUID) =
        collections.addMember(currentUser.requireUserId(), collectionId, geoEntityId)

    @DeleteMapping("/{collectionId}/members/{geoEntityId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun remove(@PathVariable collectionId: UUID, @PathVariable geoEntityId: UUID) =
        collections.removeMember(currentUser.requireUserId(), collectionId, geoEntityId)
}

data class CreateCollectionRequest(
    @field:NotBlank @field:Size(max = 160) val name: String,
    @field:Size(max = 2000) val description: String? = null
)
