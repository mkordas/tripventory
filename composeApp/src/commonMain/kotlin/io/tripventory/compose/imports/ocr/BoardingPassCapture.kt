package io.tripventory.compose.imports.ocr

import io.tripventory.shared.domain.bcbp.*
import kotlinx.coroutines.*
import kotlin.time.TimeSource

internal enum class ScanError { DENIED, FILE_UNAVAILABLE, INVALID, LIMIT, SELECT_CROP, TIMEOUT, CANCELLED }
internal sealed interface ScanResult {
    class Failed(val reason: ScanError) : ScanResult
    /** Separate candidates, including disagreements. Never assign OCR to one of several legs. */
    class Review internal constructor(val barcode: PassResult.Parsed?, val ocr: PassFields?) : ScanResult {
        val requiresPassengerConfirmation = true
    }
}

// Transient coordinates after orientation. Identity distinguishes symbols even with identical bounds.
internal class Region(val left: Double, val top: Double, val right: Double, val bottom: Double) {
    fun valid() = left in 0.0..right && right <= 1 && top in 0.0..bottom && bottom <= 1 &&
        left < right && top < bottom
    fun contains(r: Region) = valid() && r.valid() && left <= r.left && top <= r.top &&
        right >= r.right && bottom >= r.bottom
}

/** Release only after completion or confirmed stop. */
internal interface ScanOperation { fun closeReader(); fun cancel(); fun release() }

internal fun interface BoardingPassAdapter { fun pickOne(session: BoardingPassCapture.Session) }
internal val productionBoardingPassAdapter: BoardingPassAdapter? = null

/** One process slot. Serialize lifecycle, accounting and native callbacks on the main dispatcher.
 * Invalidate on logout, account change, replacement or disposal. The picker transition is intentional.
 */
internal object BoardingPassCapture {
    private var active: Session? = null
    private var live = 0 // reservations can outlive native stop
    // Bind to the original login generation, even if the same account signs back in.
    fun begin(scope: CoroutineScope, currentAccount: () -> Boolean, publish: (ScanResult) -> Unit): Session? {
        if (active != null || live != 0 || !scope.isActive || !currentAccount()) return null
        return Session(scope, currentAccount, publish).also { active = it }
    }

    class Session internal constructor(
        scope: CoroutineScope, private var current: (() -> Boolean)?, private var publish: ((ScanResult) -> Unit)?,
    ) {
        private var operation: ScanOperation? = null
        private var stopping = false
        private val selection = CompletableDeferred<Unit>()
        private val timer: Job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try { selection.await(); delay(20_000); cancelCapture(ScanError.TIMEOUT) }
            finally { cancelCapture() }
        }
        private var started = TimeSource.Monotonic.markNow()
        private enum class Reader { OPEN, CLOSING, CLOSED }
        private var reader = Reader.OPEN
        private var closeFailure: ScanError? = null
        private var deferredStop: ((ScanError?) -> Unit)? = null
        private var encoded = 0
        private var source: Region? = null
        private var symbol: Region? = null
        private var parsed: PassResult.Parsed? = null
        private var text: PassFields? = null

        // Transfer one provider handle before any reads. Caller releases an unaccepted handle.
        fun selected(work: ScanOperation): Boolean {
            if (operation != null || !valid()) return false
            operation = work
            started = TimeSource.Monotonic.markNow()
            return selection.complete(Unit)
        }

        private fun valid(): Boolean {
            if (this !== active || publish == null) return false
            if (current?.invoke() != true || timer.isCancelled) cancelCapture()
            else if (operation != null && started.elapsedNow().inWholeMilliseconds >= 20_000) cancelCapture(ScanError.TIMEOUT)
            return publish != null
        }
        fun background() { if (operation != null) cancelCapture() }

        fun cancelCapture(error: ScanError = ScanError.CANCELLED) {
            if (this !== active || publish == null) return
            val account = current
            val callback = invalidate()
            val work = operation
            if (work == null) active = null else {
                closeReader()
                if (!stopping && operation === work) runCatching { work.cancel() } // keep slot until acknowledged, even on failure
            }
            if (account?.invoke() == true) callback?.invoke(ScanResult.Failed(error))
        }

        private fun invalidate(): ((ScanResult) -> Unit)? {
            val callback = publish.takeIf { current?.invoke() == true }
            publish = null; current = null
            parsed = null; text = null; source = null; symbol = null
            timer.cancel()
            return callback
        }

        fun closeReader() {
            val work = operation ?: return
            if (reader != Reader.OPEN) return
            reader = Reader.CLOSING
            val failure = if (runCatching { work.closeReader() }.isFailure) ScanError.FILE_UNAVAILABLE else closeFailure
            reader = Reader.CLOSED
            val finish = deferredStop
            deferredStop = null
            if (stopping) closeFailure = failure else if (finish != null) finish(failure) else if (failure != null) cancelCapture(failure)
        }

        private fun accept(condition: Boolean, error: ScanError = ScanError.LIMIT): Boolean {
            if (reader == Reader.CLOSING && closeFailure == null)
                closeFailure = if (condition) ScanError.INVALID else error
            if (operation == null || stopping || reader == Reader.CLOSING || !valid()) return false
            if (!condition) cancelCapture(error)
            return condition
        }

        fun read(bytes: Int): Boolean {
            if (!accept(reader == Reader.OPEN && bytes in 0..(20 * MIB - encoded))) return false
            encoded += bytes
            return true
        }

        // Reserve before allocating buffers (including scratch and output), release when no longer live.
        fun reserve(bytes: Int): (() -> Unit)? {
            if (!accept(bytes in 1..(64 * MIB - live))) return null
            live += bytes
            var held = true
            return { if (held) { held = false; live -= bytes } }
        }

        fun raster(width: Int, height: Int, bytes: Int): (() -> Unit)? {
            if (!accept(source != null && width in 1..4096 && height in 1..4096 && width * height <= 8_000_000 &&
                    bytes in (width * height * 4)..(32 * MIB))) return null
            return reserve(bytes)
        }
        // Adapters must reject unsupported formats and attest one isolated pass (or an explicit crop).
        fun image(width: Int, height: Int, frames: Int, isolatedPass: Region?): Boolean {
            if (!accept(source == null && frames == 1 && width in 1..8192 && height in 1..8192 &&
                    width * height <= 40_000_000, ScanError.INVALID)) return false
            if (!accept(isolatedPass?.valid() == true, ScanError.SELECT_CROP)) return false
            source = isolatedPass
            return true
        }

        fun barcode(region: Region, result: PassResult): Boolean {
            if (!accept(symbol == null && text == null && source?.contains(region) == true, ScanError.SELECT_CROP)) return false
            if (!accept(result is PassResult.Parsed, ScanError.INVALID)) return false
            symbol = region
            parsed = result as PassResult.Parsed
            return true
        }

        /** One bounded OCR transcript. Attribute all contributing regions to this exact pass and symbol. */
        fun ocr(owner: Region, linkedSymbol: Region?, bounds: Region, utf8Bytes: Int, fields: PassFields): Boolean {
            if (!accept(utf8Bytes in 1..32768 && text == null)) return false
            if (!accept(owner === source && linkedSymbol === symbol && owner.contains(bounds) &&
                    (parsed?.legs?.size ?: 1) == 1, ScanError.SELECT_CROP)) return false
            text = fields
            return true
        }

        // Single terminal native callback, including confirmed stop. Release failures quarantine the slot.
        fun stopped(error: ScanError? = null) {
            val work = operation ?: return
            if (this !== active || stopping || deferredStop != null) return
            if (reader == Reader.CLOSING) {
                deferredStop = { closeError -> stopped(closeError ?: error) }
                return
            }
            stopping = true
            closeReader()
            val released = runCatching { work.release() }.isSuccess
            operation = null
            val result = when {
                timer.isCancelled -> ScanResult.Failed(ScanError.CANCELLED)
                started.elapsedNow().inWholeMilliseconds >= 20_000 -> ScanResult.Failed(ScanError.TIMEOUT)
                error != null || closeFailure != null -> ScanResult.Failed(error ?: requireNotNull(closeFailure))
                !released || live != 0 || encoded == 0 || (parsed == null && text == null) -> ScanResult.Failed(ScanError.INVALID)
                else -> ScanResult.Review(parsed, text)
            }
            val callback = invalidate()
            if (released) active = null
            callback?.invoke(result)
        }
    }
    private const val MIB = 1024 * 1024
}
