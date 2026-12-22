package io.tripventory.imports.api

import io.tripventory.identity.CurrentUserProvider
import io.tripventory.imports.application.ImportedFlightConfirmFlownRequest
import io.tripventory.imports.application.ImportedFlightConfirmationService
import io.tripventory.imports.application.CsvReviewDecision
import io.tripventory.imports.application.FlightCsvImportService
import io.tripventory.imports.application.FlightIcsImportService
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

/**
 * Staged RFC-5545 `.ics` calendar flight import endpoints (`TV-253`).
 * Committing an `.ics` batch requires explicit passenger-identity confirmation.
 * `?view=compact` on preview, review, reset-review and commit returns the compact batch view (`TV-326`).
 */
@RestController
@RequestMapping("/api/v1/imports/flights/ics")
class FlightIcsImportController(
    private val icsImports: FlightIcsImportService,
    private val csvImports: FlightCsvImportService,
    private val confirmations: ImportedFlightConfirmationService,
    private val views: FlightImportViews,
    private val currentUser: CurrentUserProvider
) {
    @PostMapping("/preview")
    @ResponseStatus(HttpStatus.CREATED)
    fun preview(@Valid @RequestBody request: IcsPreviewRequest, @RequestParam(required = false) view: String?): Any {
        val userId = currentUser.requireUserId()
        if (!importViewIsCompact(view)) return icsImports.preview(userId, request.icsText)
        val staged = icsImports.stagePreview(userId, request.icsText)
        return views.compact(userId, staged.batchId, staged.reused)
    }

    @GetMapping("/{batchId}")
    fun get(@PathVariable batchId: UUID) =
        csvImports.readPreview(currentUser.requireUserId(), batchId)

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
        if (!importViewIsCompact(view)) return csvImports.review(userId, batchId, decisions)
        csvImports.applyReview(userId, batchId, decisions)
        return views.compact(userId, batchId)
    }

    @PostMapping("/{batchId}/reset-review")
    fun resetReview(@PathVariable batchId: UUID, @RequestParam(required = false) view: String?): Any {
        val userId = currentUser.requireUserId()
        if (!importViewIsCompact(view)) return csvImports.resetReview(userId, batchId)
        csvImports.applyResetReview(userId, batchId)
        return views.compact(userId, batchId)
    }

    @PostMapping("/{batchId}/confirm-passenger")
    fun confirmPassenger(@PathVariable batchId: UUID, @Valid @RequestBody request: IcsPassengerConfirmRequest) =
        icsImports.confirmPassenger(currentUser.requireUserId(), batchId, request.confirmed, request.passengerName)

    @PostMapping("/{batchId}/commit")
    fun commit(
        @PathVariable batchId: UUID,
        @Valid @RequestBody(required = false) request: IcsCommitRequest?,
        @RequestParam(required = false) view: String?
    ): Any {
        val userId = currentUser.requireUserId()
        val passengerConfirmed = request?.passengerConfirmed == true
        return when (io.tripventory.imports.application.parseImportCommitView(view)) {
            io.tripventory.imports.application.ImportCommitView.FULL ->
                icsImports.commit(userId, batchId, passengerConfirmed, request?.passengerName)
            io.tripventory.imports.application.ImportCommitView.COMPACT -> {
                icsImports.applyCommit(userId, batchId, passengerConfirmed, request?.passengerName)
                views.compact(userId, batchId)
            }
            io.tripventory.imports.application.ImportCommitView.RESULT ->
                icsImports.commitResult(userId, batchId, passengerConfirmed, request?.passengerName)
        }
    }

    @PostMapping("/{batchId}/confirm-flown")
    fun confirmFlown(
        @PathVariable batchId: UUID,
        @Valid @RequestBody request: ImportedFlightConfirmFlownRequest,
    ) = confirmations.confirm(currentUser.requireUserId(), batchId, request)
}

data class IcsPreviewRequest(@field:NotEmpty @field:Size(max = 5_000_000) val icsText: String)
data class IcsPassengerConfirmRequest(val confirmed: Boolean, @field:Size(max = 120) val passengerName: String? = null)
data class IcsCommitRequest(val passengerConfirmed: Boolean = false, @field:Size(max = 120) val passengerName: String? = null)
