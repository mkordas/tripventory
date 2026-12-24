package io.tripventory.motion.api

import io.tripventory.identity.CurrentUserProvider
import io.tripventory.motion.application.MotionProjectService
import io.tripventory.shared.api.CreateMotionProjectRequestDto
import io.tripventory.shared.api.MotionProjectRevisionDto
import io.tripventory.shared.api.MotionProjectsResponseDto
import io.tripventory.shared.api.MotionScriptValidationDto
import io.tripventory.shared.api.ReviseMotionProjectRequestDto
import io.tripventory.shared.api.ValidateMotionScriptRequestDto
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

/** Owner-only Motion projects (TV-513). There is no public link, render job or video endpoint. */
@RestController
@RequestMapping("/api/v1/motion/projects")
class MotionProjectController(
    private val currentUser: CurrentUserProvider,
    private val projects: MotionProjectService,
) {
    @GetMapping
    fun list(): ResponseEntity<MotionProjectsResponseDto> = noStore(projects.list(currentUser.requireUserId()))

    @PostMapping
    fun create(@RequestBody request: CreateMotionProjectRequestDto): ResponseEntity<MotionProjectRevisionDto> = noStore(
        projects.create(currentUser.requireUserId(), requestId(request.requestId), request.script, request.approvedFactsHash),
        HttpStatus.CREATED,
    )

    /** Checks a script and an approval without saving anything. */
    @PostMapping("/validate")
    fun validate(@RequestBody request: ValidateMotionScriptRequestDto): ResponseEntity<MotionScriptValidationDto> =
        noStore(projects.validate(currentUser.requireUserId(), request.script, request.approvedFactsHash))

    @GetMapping("/{projectId}")
    fun read(@PathVariable projectId: UUID): ResponseEntity<MotionProjectRevisionDto> =
        noStore(projects.read(currentUser.requireUserId(), projectId))

    @GetMapping("/{projectId}/revisions/{revision}")
    fun revision(@PathVariable projectId: UUID, @PathVariable revision: Int): ResponseEntity<MotionProjectRevisionDto> =
        noStore(projects.read(currentUser.requireUserId(), projectId, revision))

    @PostMapping("/{projectId}/revisions")
    fun revise(
        @PathVariable projectId: UUID,
        @RequestBody request: ReviseMotionProjectRequestDto,
    ): ResponseEntity<MotionProjectRevisionDto> = noStore(
        projects.revise(currentUser.requireUserId(), projectId, request.expectedRevision, request.script, request.approvedFactsHash),
        HttpStatus.CREATED,
    )

    @DeleteMapping("/{projectId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun delete(@PathVariable projectId: UUID) = projects.delete(currentUser.requireUserId(), projectId)

    /** `UUID.fromString` accepts short forms and repeats the input in its message. */
    private fun requestId(value: String): UUID =
        runCatching { UUID.fromString(value) }.getOrNull()?.takeIf { it.toString().equals(value, ignoreCase = true) }
            ?: throw IllegalArgumentException("requestId must be a UUID")

    private fun <T : Any> noStore(body: T, status: HttpStatus = HttpStatus.OK): ResponseEntity<T> =
        ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(body)
}
