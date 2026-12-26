package io.tripventory.imports.application

import io.tripventory.imports.domain.CsvSchema
import java.util.UUID

data class CsvImportIssue(
    val code: String,
    val message: String,
    val sourceRowNumber: Int? = null,
    val relatedRowNumbers: List<Int> = emptyList(),
    val relatedActivityId: String? = null
)

data class CsvImportRowPreview(
    val rowNumber: Int,
    val originalRow: String,
    val state: String,
    val issues: List<CsvImportIssue>,
    val flightNumber: String?,
    val reviewed: Boolean = false,
    val originIata: String? = null,
    val destinationIata: String? = null,
    val departureLocal: String? = null,
    val arrivalLocal: String? = null,
    /** True when the user removed this (broken) row from the import; it can no longer be kept. */
    val removed: Boolean = false,
    /** `DATE_ONLY` rows carry only [departureLocal]/[arrivalLocal] as plain dates; no clock time was ever recorded. */
    val timePrecision: String = "EXACT_INSTANT",
    /** Optional passenger name/email found in a calendar `.ics` event for identity confirmation. */
    val passengerHint: String? = null,
    /** Current status of a linked flight when resuming an import after correction. */
    val flightStatus: String? = null
)

/** [reused] is true when the identical file was already previewed and that unfinished batch is being continued. */
data class CsvImportPreview(
    val batchId: UUID,
    val status: String,
    val rows: List<CsvImportRowPreview>,
    val reused: Boolean = false,
    val sourceSchema: String = CsvSchema.NATIVE.name,
    val requiresPassengerConfirmation: Boolean = false,
    val passengerConfirmed: Boolean = false,
    val passengerConfirmedName: String? = null,
    /** Response-local counts, present only for the actual commit transaction. */
    val newlyCommittedCount: Int? = null,
    val newlyConfirmedActualCount: Int? = null,
)

data class CsvReviewDecision(val rowNumber: Int, val keep: Boolean)
