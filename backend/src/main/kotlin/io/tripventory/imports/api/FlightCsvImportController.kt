package io.tripventory.imports.api

import io.tripventory.identity.CurrentUserProvider
import io.tripventory.imports.application.ImportedFlightConfirmFlownRequest
import io.tripventory.imports.application.ImportedFlightConfirmationService
import io.tripventory.imports.application.CsvReviewDecision
import io.tripventory.imports.application.FlightCsvImportService
import io.tripventory.imports.application.FlightImportViews
import io.tripventory.imports.application.importViewIsCompact
import jakarta.validation.Valid
import jakarta.validation.constraints.NotEmpty
import jakarta.validation.constraints.Size
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

@RestController
@RequestMapping("/api/v1/imports/flights/csv")
class FlightCsvImportController(
    private val imports: FlightCsvImportService,
    private val confirmations: ImportedFlightConfirmationService,
    private val views: FlightImportViews,
    private val currentUser: CurrentUserProvider
) {
    /** `?view=compact` returns batch status and row counts only (`TV-326`). */
    @PostMapping("/preview")
    @ResponseStatus(HttpStatus.CREATED)
    fun preview(@Valid @RequestBody request: CsvPreviewRequest, @RequestParam(required = false) view: String?): Any {
        val userId = currentUser.requireUserId()
        if (!importViewIsCompact(view)) return imports.preview(userId, request.csvText)
        val staged = imports.stagePreview(userId, request.csvText)
        return views.compact(userId, staged.batchId, staged.reused)
    }

    @GetMapping("/{batchId}")
    fun get(@PathVariable batchId: UUID) = imports.readPreview(currentUser.requireUserId(), batchId)

    /** Pages rows by row number: `?state=&cursor=&limit=` (default 30, max 100) (`TV-326`). */
    @GetMapping("/{batchId}/rows")
    fun rows(
        @PathVariable batchId: UUID,
        @RequestParam(required = false) state: String?,
        @RequestParam(required = false) cursor: Int?,
        @RequestParam(required = false) limit: Int?
    ) = views.rows(currentUser.requireUserId(), batchId, state, cursor, limit)

    @PostMapping("/{batchId}/review")
    fun review(@PathVariable batchId: UUID, @Valid @RequestBody request: CsvReviewRequest, @RequestParam(required = false) view: String?): Any {
        val userId = currentUser.requireUserId()
        val decisions = request.decisions.map { CsvReviewDecision(it.rowNumber, it.keep) }
        if (!importViewIsCompact(view)) return imports.review(userId, batchId, decisions)
        imports.applyReview(userId, batchId, decisions)
        return views.compact(userId, batchId)
    }

    @PostMapping("/{batchId}/reset-review")
    fun resetReview(@PathVariable batchId: UUID, @RequestParam(required = false) view: String?): Any {
        val userId = currentUser.requireUserId()
        if (!importViewIsCompact(view)) return imports.resetReview(userId, batchId)
        imports.applyResetReview(userId, batchId)
        return views.compact(userId, batchId)
    }

    @PostMapping("/{batchId}/commit")
    fun commit(@PathVariable batchId: UUID, @RequestParam(required = false) view: String?): Any {
        val userId = currentUser.requireUserId()
        return when (io.tripventory.imports.application.parseImportCommitView(view)) {
            io.tripventory.imports.application.ImportCommitView.FULL -> imports.commit(userId, batchId)
            io.tripventory.imports.application.ImportCommitView.COMPACT -> {
                imports.applyCommit(userId, batchId)
                views.compact(userId, batchId)
            }
            io.tripventory.imports.application.ImportCommitView.RESULT -> imports.commitResult(userId, batchId)
        }
    }

    @PostMapping("/{batchId}/confirm-flown")
    fun confirmFlown(
        @PathVariable batchId: UUID,
        @Valid @RequestBody request: ImportedFlightConfirmFlownRequest,
    ) = confirmations.confirm(currentUser.requireUserId(), batchId, request)
}

data class CsvPreviewRequest(@field:NotEmpty @field:Size(max = 5_000_000) val csvText: String)
data class CsvReviewRequest(@field:Size(max = 5000) val decisions: List<CsvRowDecision>)
data class CsvRowDecision(val rowNumber: Int, val keep: Boolean)
