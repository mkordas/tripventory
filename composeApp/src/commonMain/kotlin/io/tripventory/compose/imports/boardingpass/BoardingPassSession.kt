package io.tripventory.compose.imports.boardingpass

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.tripventory.compose.imports.ocr.BoardingPassAdapter
import io.tripventory.compose.imports.ocr.BoardingPassCapture
import io.tripventory.compose.imports.ocr.ScanError
import io.tripventory.compose.imports.ocr.ScanResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.datetime.LocalDate

internal sealed interface PassStage {
    data object Idle : PassStage
    data object Reading : PassStage
    /** [error] is null while an earlier native scan is still releasing the single process slot. */
    data class Failed(val error: ScanError?) : PassStage
    data class Review(val review: PassReview) : PassStage
}

/**
 * One login's scan and review. The raw capture and the sanitized review have separate lifetimes: backgrounding stops
 * a capture but keeps a review with its edits. Discard, disposal, logout or an account switch clears both. Memory only.
 */
@Stable
internal class BoardingPassSession(
    private val scope: CoroutineScope,
    private val adapter: BoardingPassAdapter,
    private val signedIn: () -> Boolean,
) {
    var stage: PassStage by mutableStateOf(PassStage.Idle)
        private set
    private var capture: BoardingPassCapture.Session? = null
    private var generation = 0
    private var interrupted = false
    private var closed = false

    private fun current(): Boolean {
        if (!closed && signedIn()) return true
        clear()
        return false
    }

    /** Opens the single-photo picker. A review must be discarded first, so a scan never replaces edits silently. */
    fun scan() {
        if (!current() || stage is PassStage.Reading || stage is PassStage.Review) return
        val id = ++generation
        val started = BoardingPassCapture.begin(scope, { !closed && signedIn() && id == generation }) { accept(id, it) }
        if (started == null) {
            stage = PassStage.Failed(null)
            return
        }
        capture = started
        stage = PassStage.Reading
        // The exception may describe the file. Only the generic reason goes further.
        if (runCatching { adapter.pickOne(started) }.isFailure) started.cancelCapture(ScanError.INVALID)
    }

    private fun accept(id: Int, result: ScanResult) {
        if (id != generation || !current()) return
        capture = null
        stage = when (result) {
            // Closing the picker or tapping Cancel needs no explanation. Being stopped by leaving the app does.
            is ScanResult.Failed -> if (result.reason == ScanError.CANCELLED && !interrupted) PassStage.Idle
                else PassStage.Failed(result.reason)
            is ScanResult.Review -> PassReview.from(result)?.let { PassStage.Review(it) } ?: PassStage.Failed(ScanError.SELECT_CROP)
        }
    }

    fun cancel() { capture?.cancelCapture() }

    /** The picker itself may cover the app; the capture ignores that until a photo was handed over. */
    fun background() {
        interrupted = true
        capture?.background()
        interrupted = false
    }

    fun foreground() { current() }

    fun update(change: (PassReview) -> PassReview) {
        val review = (stage as? PassStage.Review)?.review ?: return
        if (current()) stage = PassStage.Review(change(review))
    }

    /** Hands the confirmed rows over once and forgets the review. [shown] is what the user confirmed, never something newer. */
    fun takeCsv(shown: PassReview, today: LocalDate): String? {
        if (!current()) return null
        val review = (stage as? PassStage.Review)?.review ?: return null
        if (review !== shown) return null
        return review.toCsv(today)?.also { clear() }
    }

    fun discard() = clear()

    fun close() {
        clear()
        closed = true
    }

    private fun clear() {
        generation++
        val running = capture
        capture = null
        stage = PassStage.Idle
        running?.cancelCapture()
    }
}
