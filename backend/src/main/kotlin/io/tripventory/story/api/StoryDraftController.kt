package io.tripventory.story.api

import io.tripventory.identity.CurrentUserProvider
import io.tripventory.shared.api.CreateStoryDraftRequestDto
import io.tripventory.shared.api.StoryDraftDto
import io.tripventory.shared.api.StoryReconstructionDto
import io.tripventory.shared.api.UpdateStoryDraftRequestDto
import io.tripventory.shared.api.UploadStoryAudioChunkRequestDto
import io.tripventory.shared.api.UploadStoryAudioChunkResponseDto
import io.tripventory.story.application.StoryDraftService
import org.springframework.http.CacheControl
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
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

/** Account-scoped temporary encrypted Travel Story drafts (OD-61); never cached. */
@RestController
@RequestMapping("/api/v1/stories/drafts")
class StoryDraftController(
    private val drafts: StoryDraftService,
    private val currentUser: CurrentUserProvider
) {
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    fun create(@RequestBody request: CreateStoryDraftRequestDto): ResponseEntity<StoryDraftDto> =
        ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
            .body(drafts.create(currentUser.requireUserId(), request))

    @GetMapping("/active")
    fun active(): ResponseEntity<StoryDraftDto> {
        val active = drafts.getActive(currentUser.requireUserId())
            ?: return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build()
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(active)
    }

    @GetMapping("/{id}")
    fun get(@PathVariable id: UUID): ResponseEntity<StoryDraftDto> =
        ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(drafts.get(currentUser.requireUserId(), id))

    @PutMapping("/{id}")
    fun updateTranscript(
        @PathVariable id: UUID,
        @RequestBody request: UpdateStoryDraftRequestDto
    ): ResponseEntity<StoryDraftDto> =
        ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(drafts.updateTranscript(currentUser.requireUserId(), id, request.transcript, request.expectedRowVersion))

    @PostMapping("/{id}/chunks")
    fun uploadChunk(
        @PathVariable id: UUID,
        @RequestBody request: UploadStoryAudioChunkRequestDto
    ): ResponseEntity<UploadStoryAudioChunkResponseDto> =
        ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(drafts.uploadChunk(currentUser.requireUserId(), id, request))

    @PostMapping("/{id}/chunks/{chunkIndex}/retry")
    fun retryChunk(
        @PathVariable id: UUID,
        @PathVariable chunkIndex: Int
    ): ResponseEntity<UploadStoryAudioChunkResponseDto> =
        ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(drafts.retryChunk(currentUser.requireUserId(), id, chunkIndex))

    @PostMapping("/{id}/finalize")
    fun finalizeDraft(
        @PathVariable id: UUID,
        @RequestBody(required = false) request: io.tripventory.shared.api.FinalizeStoryDraftRequestDto?
    ): ResponseEntity<StoryDraftDto> =
        ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(drafts.finalize(currentUser.requireUserId(), id, allowPartial = request?.allowPartial ?: false))

    @PostMapping("/{id}/parse")
    fun parseDraft(
        @PathVariable id: UUID,
        @RequestParam(required = false) hemisphereHint: String?,
        @RequestParam(defaultValue = "false") allowPartial: Boolean
    ): ResponseEntity<StoryReconstructionDto> =
        ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(drafts.parseDraft(currentUser.requireUserId(), id, hemisphereHint, allowPartial = allowPartial))

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun discard(@PathVariable id: UUID) = drafts.deleteForUser(currentUser.requireUserId(), id)
}
