package io.tripventory.imports.api

import io.tripventory.identity.CurrentUserProvider
import io.tripventory.imports.application.CsvReviewDecision
import io.tripventory.imports.application.FlightCsvImportService
import io.tripventory.imports.application.FlightIcsImportService
import jakarta.validation.Valid
import jakarta.validation.constraints.NotEmpty
import jakarta.validation.constraints.Size
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/**
 * Staged RFC-5545 `.ics` calendar flight import endpoints (`TV-253`).
 * Committing an `.ics` batch requires explicit passenger-identity confirmation.
 */
@RestController
@RequestMapping("/api/v1/imports/flights/ics")
class FlightIcsImportController(
    private val icsImports: FlightIcsImportService,
    private val csvImports: FlightCsvImportService,
    private val currentUser: CurrentUserProvider
) {
    @PostMapping("/preview")
    @ResponseStatus(HttpStatus.CREATED)
    fun preview(@Valid @RequestBody request: IcsPreviewRequest) =
        icsImports.preview(currentUser.requireUserId(), request.icsText)

    @GetMapping("/{batchId}")
    fun get(@PathVariable batchId: UUID) =
        csvImports.readPreview(currentUser.requireUserId(), batchId)

    @PostMapping("/{batchId}/review")
    fun review(@PathVariable batchId: UUID, @Valid @RequestBody request: CsvReviewRequest) =
        csvImports.review(currentUser.requireUserId(), batchId, request.decisions.map { CsvReviewDecision(it.rowNumber, it.keep) })

    @PostMapping("/{batchId}/reset-review")
    fun resetReview(@PathVariable batchId: UUID) =
        csvImports.resetReview(currentUser.requireUserId(), batchId)

    @PostMapping("/{batchId}/confirm-passenger")
    fun confirmPassenger(@PathVariable batchId: UUID, @Valid @RequestBody request: IcsPassengerConfirmRequest) =
        icsImports.confirmPassenger(currentUser.requireUserId(), batchId, request.confirmed, request.passengerName)

    @PostMapping("/{batchId}/commit")
    fun commit(@PathVariable batchId: UUID, @Valid @RequestBody(required = false) request: IcsCommitRequest?) =
        icsImports.commit(currentUser.requireUserId(), batchId, request?.passengerConfirmed == true, request?.passengerName)
}

data class IcsPreviewRequest(@field:NotEmpty @field:Size(max = 5_000_000) val icsText: String)
data class IcsPassengerConfirmRequest(val confirmed: Boolean, @field:Size(max = 120) val passengerName: String? = null)
data class IcsCommitRequest(val passengerConfirmed: Boolean = false, @field:Size(max = 120) val passengerName: String? = null)
