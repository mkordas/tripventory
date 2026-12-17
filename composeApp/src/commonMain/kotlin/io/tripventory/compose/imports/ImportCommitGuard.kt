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

/**
 * Acknowledgment of one explicit confirmation in this import session.
 * A row review or reloaded preview can return old server metadata; it cannot grant consent.
 */
internal data class IcsPassengerApproval private constructor(val batchId: String, val name: String?) {
    fun matches(current: CsvImportPreviewDto?, passengerName: String): Boolean =
        current != null && isCurrentImportBatch(current, batchId) && current.passengerConfirmed &&
            current.passengerConfirmedName == name && passengerName.trim().takeIf(String::isNotEmpty) == name

    companion object {
        fun acknowledge(
            updated: CsvImportPreviewDto,
            batchId: String,
            checked: Boolean,
            requestedName: String?,
        ): IcsPassengerApproval? = if (checked && isCurrentImportBatch(updated, batchId) &&
            updated.passengerConfirmed && updated.passengerConfirmedName == requestedName
        ) IcsPassengerApproval(batchId, requestedName) else null
    }
}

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
