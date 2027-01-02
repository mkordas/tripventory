package io.tripventory.story.api

import io.tripventory.identity.CurrentUserProvider
import io.tripventory.shared.api.StoryCommitRequestDto
import io.tripventory.shared.api.StoryCommitResponseDto
import io.tripventory.shared.api.StoryParseRequestDto
import io.tripventory.shared.api.StoryRecomputeRequestDto
import io.tripventory.shared.api.StoryReconstructionDto
import io.tripventory.shared.api.TravelParserStatusDto
import io.tripventory.story.application.StoryCommitService
import io.tripventory.story.application.TimelineUndoStore
import io.tripventory.shared.api.TimelineUndoResultDto
import io.tripventory.shared.api.TimelineImportReceiptDto
import java.util.UUID
import org.springframework.web.bind.annotation.PathVariable
import io.tripventory.story.application.StoryReconstructionService
import org.springframework.http.HttpHeaders
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/v1/stories")
class StoryController(
    private val reconstruction: StoryReconstructionService,
    private val commitService: StoryCommitService,
    private val currentUser: CurrentUserProvider,
    private val timelineUndo: TimelineUndoStore,
) {
    @GetMapping("/status")
    fun status(): TravelParserStatusDto = TravelParserStatusDto(
        available = reconstruction.isAvailable(),
        flightLookupAvailable = false
    )

    @PostMapping("/parse")
    fun parse(@RequestBody request: StoryParseRequestDto): StoryReconstructionDto =
        reconstruction.parse(currentUser.requireUserId(), request)

    @PostMapping("/recompute")
    fun recompute(@RequestBody request: StoryRecomputeRequestDto): StoryReconstructionDto =
        reconstruction.recompute(currentUser.requireUserId(), request)

    @PostMapping("/commit")
    fun commit(
        @RequestBody request: StoryCommitRequestDto,
        @RequestHeader(HttpHeaders.ACCEPT_LANGUAGE, defaultValue = "en") languageTag: String
    ): StoryCommitResponseDto = commitService.commit(currentUser.requireUserId(), request, languageTag)
    @PostMapping("/timeline/commit")
    fun commitTimeline(
        @RequestBody request: StoryCommitRequestDto,
        @RequestHeader(HttpHeaders.ACCEPT_LANGUAGE, defaultValue = "en") languageTag: String,
    ): StoryCommitResponseDto = commitService.commit(currentUser.requireUserId(), request, languageTag, timelineV1 = true)

    @GetMapping("/timeline/receipts")
    fun timelineReceipts(): List<TimelineImportReceiptDto> = timelineUndo.recent(currentUser.requireUserId())

    @PostMapping("/timeline/receipts/{id}/undo")
    fun undoTimeline(@PathVariable id: UUID): TimelineUndoResultDto = timelineUndo.undo(currentUser.requireUserId(), id)
}
