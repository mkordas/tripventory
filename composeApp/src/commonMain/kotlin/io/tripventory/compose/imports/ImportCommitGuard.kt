package io.tripventory.compose.imports

import io.tripventory.compose.summarizeCsvPreview
import io.tripventory.shared.api.CsvImportPreviewDto
import io.tripventory.shared.api.IcsCommitRequestDto

internal fun isCurrentImportBatch(current: CsvImportPreviewDto?, batchId: String): Boolean =
    current != null && current.batchId == batchId && current.status != "COMMITTED"

internal fun canCommitCurrentImport(
    current: CsvImportPreviewDto?,
    busy: Boolean,
    batchId: String,
    passengerConfirmed: Boolean = false,
): Boolean = current != null && isCurrentImportBatch(current, batchId) &&
    canCommitImport(busy, summarizeCsvPreview(current).ready, current.status,
        current.requiresPassengerConfirmation, passengerConfirmed)

/** Immutable API intent shared by the initial commit and retry; never replay against changed confirmation. */
internal data class IcsCommitAttempt(val batchId: String, val request: IcsCommitRequestDto) {
    fun canSubmit(
        current: CsvImportPreviewDto?,
        busy: Boolean,
        passengerConfirmed: Boolean,
        passengerName: String,
    ): Boolean = canCommitCurrentImport(current, busy, batchId, passengerConfirmed) &&
        request.passengerConfirmed == passengerConfirmed &&
        request.passengerName == passengerName.trim().takeIf(String::isNotEmpty)

    suspend fun <T> send(commit: suspend (String, IcsCommitRequestDto) -> T): T =
        commit(batchId, request)
}
