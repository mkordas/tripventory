package io.tripventory.compose.telemetry

import io.tripventory.shared.api.CsvImportPreviewDto
import io.tripventory.shared.telemetry.FunnelTelemetryController

/** In-memory binding only. The batch/row IDs and result counts never become telemetry payload. */
internal class FlightImportFunnelSession(private val controller: FunnelTelemetryController?) {
    private var attempt: Long? = null
    private var batch: String? = null
    private var ambiguousCommit = false

    fun start(retry: Boolean) {
        if (retry) return // no new start from a retry, even after opt-in
        forget()
        if (controller?.isSendingActive == true) attempt = controller.beginImportAttempt()
    }

    fun bindPreview(preview: CsvImportPreviewDto) {
        if (attempt != null) batch = preview.batchId
    }

    fun previewRendered(preview: CsvImportPreviewDto) {
        if (preview.batchId != batch) return
        val id = attempt ?: return
        val reviewable = preview.status != "COMMITTED" && preview.rows.any {
            !it.removed && it.state in setOf("READY", "REQUIRES_REVIEW")
        }
        controller?.onImportPreviewShown(id, reviewable)
    }

    fun commitResult(preview: CsvImportPreviewDto) {
        if (preview.batchId != batch) return
        val id = attempt ?: return
        val count = preview.newlyCommittedCount
        if (count == null) {
            // A response without transaction-local counts cannot certify either success or abandonment.
            ambiguousCommit = true
            return
        }
        if (count > 0) {
            controller?.onImportCommitSucceeded(id, count, preview.newlyConfirmedActualCount ?: 0)
            forget()
        } else if (preview.status == "COMMITTED") {
            // Another device or replay completed this batch, but this request added nothing.
            // Neither success nor a later abandoned event is attributable to this attempt.
            forget()
        }
    }

    /** The server may have committed even if the client lost the response. Never infer abandonment. */
    fun commitAmbiguous() {
        ambiguousCommit = true
    }

    fun dismiss() {
        if (!ambiguousCommit) attempt?.let { controller?.onImportPreviewAbandoned(it, explicitUserDismissal = true) }
        forget()
    }

    fun forget() {
        attempt?.let { controller?.forgetImportAttempt(it) }
        attempt = null
        batch = null
        ambiguousCommit = false
    }
}
