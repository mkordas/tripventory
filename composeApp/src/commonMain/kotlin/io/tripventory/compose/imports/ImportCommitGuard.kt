package io.tripventory.compose.imports

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.store.LocalWriteResult
import kotlinx.serialization.builtins.serializer
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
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

/** A small account-partitioned recovery marker. Never persist passenger names or consent. */
internal class ImportCommitRecovery(private val cache: OfflineReadCache) {
    data class Pending(val kind: ImportSourceKind, val batchId: String) {
        val encoded: String get() = "${kind.name}:$batchId"
    }

    var pending by mutableStateOf(
        cache.load(OfflineReadCache.KEY_FLIGHT_IMPORT_COMMIT_RECOVERY, String.serializer())
            ?.let { value ->
                val kind = ImportSourceKind.entries.firstOrNull { it.name == value.substringBefore(':') }
                val id = value.substringAfter(':', "")
                if (kind != null && id.isNotBlank()) Pending(kind, id) else null
            }
    )
        private set

    suspend fun begin(kind: ImportSourceKind, batchId: String): Boolean {
        currentCoroutineContext().ensureActive()
        if (pending != null) return false
        val attempt = Pending(kind, batchId)
        pending = attempt
        val key = OfflineReadCache.KEY_FLIGHT_IMPORT_COMMIT_RECOVERY
        val persisted = cache.save(key, String.serializer(), attempt.encoded) == LocalWriteResult.Stored &&
            cache.confirmsPersisted(key, String.serializer(), attempt.encoded)
        currentCoroutineContext().ensureActive()
        if (persisted) return true
        // No network mutation was made. Do not retain a marker for an unstarted request.
        cache.remove(key)
        pending = null
        return false
    }

    suspend fun execute(
        kind: ImportSourceKind,
        batchId: String,
        write: suspend () -> CsvImportPreviewDto,
    ): CsvImportPreviewDto {
        require(begin(kind, batchId))
        currentCoroutineContext().ensureActive()
        val committed = write()
        currentCoroutineContext().ensureActive()
        require(finish(kind, batchId, committed))
        return committed
    }

    fun finish(kind: ImportSourceKind, batchId: String, current: CsvImportPreviewDto): Boolean {
        if (pending != Pending(kind, batchId) || current.batchId != batchId ||
            current.status !in setOf("PREVIEWED", "PARTIALLY_COMMITTED", "COMMITTED")) return false
        cache.remove(OfflineReadCache.KEY_FLIGHT_IMPORT_COMMIT_RECOVERY)
        pending = null
        return true
    }
}
