package io.tripventory.collections.api

import io.tripventory.collections.application.CollectionService
import io.tripventory.collections.application.MemberEvidenceService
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
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

@RestController
@RequestMapping("/api/v1/collections")
class CollectionController(
    private val collections: CollectionService,
    private val evidence: MemberEvidenceService,
    private val currentUser: CurrentUserProvider,
) {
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

    /** Paged only when `filter` is present (TV-327); without it the response is the unchanged full list. */
    @GetMapping("/{collectionId}/members", params = ["filter"])
    fun pagedMembers(
        @PathVariable collectionId: UUID,
        @RequestParam filter: String,
        @RequestParam(required = false) cursor: String?,
        @RequestParam(required = false) limit: Int?,
        @RequestParam(required = false) q: String?,
        @RequestHeader(name = "Accept-Language", required = false) acceptLanguage: String?
    ) = collections.pagedMembers(currentUser.requireUserId(), collectionId, filter, cursor, limit, acceptLanguage ?: "en", q)

    /** Progress for up to 100 system sets; omit `collectionIds` to get every set the user has touched. */
    @PostMapping("/progress")
    fun progress(@Valid @RequestBody request: CollectionProgressRequest) =
        collections.progress(currentUser.requireUserId(), request.collectionIds)

    /** Entities that would finish started, almost-complete system sets (TV-335). */
    @GetMapping("/last-members")
    fun lastMembers(@RequestHeader(name = "Accept-Language", required = false) acceptLanguage: String?) =
        collections.lastMembers(currentUser.requireUserId(), acceptLanguage ?: "en")

    /** Owner-scoped batch evidence for visible collected members (TV-334); no per-member calls. */
    @PostMapping("/evidence")
    fun memberEvidence(
        @Valid @RequestBody request: MemberEvidenceRequest,
        @RequestHeader(name = "Accept-Language", required = false) acceptLanguage: String?
    ) = evidence.explainMembers(
        userId = currentUser.requireUserId(),
        geoEntityIds = request.geoEntityIds,
        includeOtherSources = request.includeOtherSources,
        languageTag = acceptLanguage ?: "en",
        seal = request.seal,
    )

    /** Paged owner-scoped receipt grouped by shared source for a completed set (TV-334). */
    @GetMapping("/{collectionId}/receipt")
    fun receipt(
        @PathVariable collectionId: UUID,
        @RequestParam(required = false) cursor: String?,
        @RequestParam(required = false) limit: Int?,
        @RequestHeader(name = "Accept-Language", required = false) acceptLanguage: String?
    ) = evidence.collectionReceipt(
        userId = currentUser.requireUserId(),
        collectionId = collectionId,
        cursor = cursor,
        limit = limit,
        languageTag = acceptLanguage ?: "en",
    )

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

data class CollectionProgressRequest(
    @field:Size(max = 100) val collectionIds: List<UUID>? = null
)

data class MemberEvidenceRequest(
    @field:Size(min = 1, max = 50) val geoEntityIds: List<UUID>,
    val includeOtherSources: Boolean = false,
    val seal: Boolean = false,
)
