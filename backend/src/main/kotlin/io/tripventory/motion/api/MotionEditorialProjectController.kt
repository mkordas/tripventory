package io.tripventory.motion.api

import io.tripventory.motion.application.editorial.MotionEditorialActorProvider
import io.tripventory.motion.application.editorial.MotionEditorialProjectService
import io.tripventory.shared.api.MotionScriptValidationDto
import org.springframework.http.CacheControl
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/**
 * Product-owner-only editorial Motion projects (OD-20, TV-1267).
 *
 * Every endpoint resolves the verified server-side actor and enforces deny-by-default product-owner
 * authorization before any lookup, validation, or write. All responses are `Cache-Control: no-store`.
 */
@RestController
@RequestMapping("/api/v1/motion/editorial/projects")
class MotionEditorialProjectController(
    private val actorProvider: MotionEditorialActorProvider,
    private val projects: MotionEditorialProjectService,
) {
    @GetMapping("/access")
    fun access(): ResponseEntity<Boolean> =
        noStore(projects.hasAccess(actorProvider.requireActor()))

    @GetMapping
    fun list(): ResponseEntity<MotionEditorialProjectsResponseDto> =
        noStore(projects.list(actorProvider.requireActor()))

    @PostMapping("/facts")
    fun facts(
        @RequestBody request: MotionEditorialFactsRequestDto,
    ): ResponseEntity<MotionEditorialFactsResponseDto> =
        noStore(projects.previewFacts(actorProvider.requireActor(), request.subjects, request.locale))

    @PostMapping("/validate")
    fun validate(
        @RequestBody request: ValidateEditorialMotionScriptRequestDto,
    ): ResponseEntity<MotionScriptValidationDto> =
        noStore(projects.validate(actorProvider.requireActor(), request.script, request.factSubjects, request.approvedFactsHash))

    @PostMapping
    fun create(
        @RequestBody request: CreateEditorialMotionProjectRequestDto,
    ): ResponseEntity<MotionEditorialProjectRevisionDto> = noStore(
        projects.create(
            actor = actorProvider.requireActor(),
            rawRequestId = request.requestId,
            topicRef = request.topicRef,
            script = request.script,
            factSubjects = request.factSubjects,
            approvedFactsHash = request.approvedFactsHash,
        ),
        HttpStatus.CREATED,
    )

    @GetMapping("/{projectId}")
    fun read(@PathVariable projectId: UUID): ResponseEntity<MotionEditorialProjectRevisionDto> =
        noStore(projects.read(actorProvider.requireActor(), projectId))

    @GetMapping("/{projectId}/revisions/{revision}")
    fun revision(
        @PathVariable projectId: UUID,
        @PathVariable revision: Int,
    ): ResponseEntity<MotionEditorialProjectRevisionDto> =
        noStore(projects.read(actorProvider.requireActor(), projectId, revision))

    @PostMapping("/{projectId}/revisions")
    fun revise(
        @PathVariable projectId: UUID,
        @RequestBody request: ReviseEditorialMotionProjectRequestDto,
    ): ResponseEntity<MotionEditorialProjectRevisionDto> = noStore(
        projects.revise(
            actor = actorProvider.requireActor(),
            projectId = projectId,
            expectedRevision = request.expectedRevision,
            script = request.script,
            factSubjects = request.factSubjects,
            approvedFactsHash = request.approvedFactsHash,
        ),
        HttpStatus.CREATED,
    )

    @PostMapping("/{projectId}/revisions/{revision}/approve")
    fun approve(
        @PathVariable projectId: UUID,
        @PathVariable revision: Int,
        @RequestBody request: ApproveEditorialMotionRevisionRequestDto,
    ): ResponseEntity<MotionEditorialProjectRevisionDto> = noStore(
        projects.approve(
            actor = actorProvider.requireActor(),
            projectId = projectId,
            revision = revision,
            expectedScriptHash = request.expectedScriptHash,
            approvedFactsHash = request.approvedFactsHash,
        ),
    )

    @DeleteMapping("/{projectId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun delete(@PathVariable projectId: UUID) =
        projects.delete(actorProvider.requireActor(), projectId)

    private fun <T : Any> noStore(body: T, status: HttpStatus = HttpStatus.OK): ResponseEntity<T> =
        ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(body)
}
