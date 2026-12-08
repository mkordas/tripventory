package io.tripventory.imports.api

import io.tripventory.identity.CurrentUserProvider
import io.tripventory.imports.application.CsvReviewDecision
import io.tripventory.imports.application.FlightCsvImportService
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

@RestController
@RequestMapping("/api/v1/imports/flights/csv")
class FlightCsvImportController(private val imports: FlightCsvImportService, private val currentUser: CurrentUserProvider) {
    @PostMapping("/preview")
    @ResponseStatus(HttpStatus.CREATED)
    fun preview(@Valid @RequestBody request: CsvPreviewRequest) = imports.preview(currentUser.requireUserId(), request.csvText)

    @GetMapping("/{batchId}")
    fun get(@PathVariable batchId: UUID) = imports.readPreview(currentUser.requireUserId(), batchId)

    @PostMapping("/{batchId}/review")
    fun review(@PathVariable batchId: UUID, @Valid @RequestBody request: CsvReviewRequest) =
        imports.review(currentUser.requireUserId(), batchId, request.decisions.map { CsvReviewDecision(it.rowNumber, it.keep) })

    @PostMapping("/{batchId}/reset-review")
    fun resetReview(@PathVariable batchId: UUID) = imports.resetReview(currentUser.requireUserId(), batchId)

    @PostMapping("/{batchId}/commit")
    fun commit(@PathVariable batchId: UUID) = imports.commit(currentUser.requireUserId(), batchId)
}

data class CsvPreviewRequest(@field:NotEmpty @field:Size(max = 5_000_000) val csvText: String)
data class CsvReviewRequest(@field:Size(max = 1000) val decisions: List<CsvRowDecision>)
data class CsvRowDecision(val rowNumber: Int, val keep: Boolean)
