package io.tripventory.compose.imports.ocr

import io.tripventory.shared.domain.bcbp.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class BoardingPassCaptureTest {
    private val results = mutableListOf<ScanResult>()
    private var signedIn = true
    private val pass = Region(0.0, 0.0, 1.0, 0.5)
    private val symbol = Region(0.2, 0.1, 0.4, 0.3)
    private val fields = PassFields(origin = "AAA", destination = "BBB")
    private val code = object : BoardingPassParser() {
        override fun header(input: Cursor) = Header(input.read())
        override fun leg(input: Cursor) = PassFields(ordinal = input.read(), origin = "CCC")
    }

    private class Work(val onClose: () -> Unit = {}) : ScanOperation {
        val events = mutableListOf<String>()
        override fun closeReader() { events += "close"; onClose() }
        override fun cancel() { events += "cancel" }
        override fun release() { events += "release" }
    }
    private fun TestScope.begin() = BoardingPassCapture.begin(this, { signedIn }) { results += it }
    private fun TestScope.start(work: Work = Work()) = assertNotNull(begin()).apply {
        BoardingPassAdapter { assertTrue(it.selected(work)) }.pickOne(this)
    }
    private fun BoardingPassCapture.Session.loaded() = apply { assertTrue(read(50) && image(8000, 5000, 1, pass)) }
    private fun failed() = assertIs<ScanResult.Failed>(results.last()).reason

    @Test fun timeoutAndDrain() = runTest {
        repeat(30) {
            val work = Work()
            val old = start(work).loaded()
            assertTrue(old.ocr(pass, null, symbol, 20, fields))
            advanceTimeBy(19_999)
            assertNull(begin())
            advanceTimeBy(1); runCurrent()
            assertEquals(ScanError.TIMEOUT, failed())
            old.cancelCapture()
            assertFalse(old.read(1))
            assertNull(begin())
            assertEquals(listOf("close", "cancel"), work.events)
            old.stopped(); old.stopped()
            assertEquals(listOf("close", "cancel", "release"), work.events)
        }
        assertEquals(30, results.size)
    }

    @Test fun lifecycleAndAccountIsolation() = runTest {
        assertNull(productionBoardingPassAdapter)
        val owner = Job()
        val abandoned = BoardingPassCapture.begin(CoroutineScope(coroutineContext + owner), { true }) {}
        owner.cancel(); runCurrent()
        val picker = assertNotNull(begin())
        assertFalse(assertNotNull(abandoned).selected(Work()))
        picker.background()
        picker.cancelCapture(ScanError.DENIED)
        assertFalse(picker.selected(Work()))
        assertEquals(ScanError.DENIED, failed())
        val old = start().loaded()
        assertTrue(old.barcode(symbol, code.parse(byteArrayOf(1, 1))))
        signedIn = false
        old.stopped(); assertNull(begin())
        signedIn = true
        assertEquals(1, results.size)
        val next = start()
        old.stopped()
        next.background(); assertNull(begin())
        next.stopped()
        assertEquals(ScanError.CANCELLED, failed())
        start().stopped(ScanError.FILE_UNAVAILABLE)
        assertEquals(ScanError.FILE_UNAVAILABLE, failed())
    }

    private enum class Close { EXPLICIT, INLINE_STOP, FROM_STOP }
    @Test fun reentrantStopCannotPublishPartialReview() = runTest {
        lateinit var scan: BoardingPassCapture.Session
        val one = code.parse(byteArrayOf(1, 1))
        for (duplicate in listOf(false, true)) for (mode in Close.entries) {
            var late = true
            val work = Work {
                if (duplicate) {
                    late = scan.barcode(Region(0.6, 0.1, 0.8, 0.3), one)
                    if (mode == Close.INLINE_STOP) scan.stopped()
                } else {
                    if (mode != Close.EXPLICIT) scan.stopped(); late = scan.ocr(pass, symbol, pass, 5, fields)
                    if (mode != Close.FROM_STOP) error("SYNTH")
                }
            }
            scan = start(work).loaded().apply { assertTrue(barcode(symbol, one)) }
            if (mode == Close.FROM_STOP) scan.stopped(if (duplicate) null else ScanError.FILE_UNAVAILABLE) else scan.closeReader()
            scan.stopped(); assertFalse(late)
            assertEquals(if (duplicate) ScanError.SELECT_CROP else ScanError.FILE_UNAVAILABLE, failed())
            assertEquals(if (mode == Close.EXPLICIT) listOf("close", "cancel", "release") else listOf("close", "release"), work.events)
        }
        assertEquals(6, results.size)
    }

    @Test fun budgets() = runTest {
        val mib = 1024 * 1024
        with(start()) { assertTrue(read(20 * mib - 1) && read(1) && !read(1)); stopped() }
        with(start().loaded()) {
            val release = assertNotNull(reserve(32 * mib))
            val rasterDone = assertNotNull(raster(4000, 2000, 32 * mib))
            release(); release()
            val scratchDone = assertNotNull(reserve(32 * mib - 1))
            val last = assertNotNull(reserve(1))
            assertNull(reserve(1))
            stopped(); assertNull(begin())
            rasterDone(); scratchDone(); assertNull(begin())
            last()
        }
        for (edge in listOf(-1, 8193, Int.MAX_VALUE)) with(start()) { assertFalse(image(edge, 1, 1, pass)); stopped() }
        with(start().loaded()) { assertNull(raster(4096, 2000, 32 * mib)); stopped() }
        with(start()) { assertFalse(image(1, 1, 2, pass)); stopped() }
        with(start()) { assertFalse(image(1, 1, 1, null)); stopped() }
        with(start().loaded()) { assertFalse(ocr(pass, null, pass, 32769, fields)); stopped() }
        with(start()) { assertFalse(image(8000, 5001, 1, pass)); stopped() }
        with(start().loaded()) { assertNull(reserve(Int.MAX_VALUE)); stopped() }
        with(start().loaded()) { assertFalse(barcode(symbol, code.parse(byteArrayOf(2, 1)))); stopped() }
        with(start().loaded()) { assertTrue(ocr(pass, null, pass, 1, fields)); stopped(ScanError.INVALID) }
        assertTrue(results.all { it is ScanResult.Failed })
    }

    @Test fun preserveConflictAndRejectUnattributedOrPartialResults() = runTest {
        val one = code.parse(byteArrayOf(1, 12))
        val adjacent = Region(0.0, 0.4, 1.0, 0.8)
        with(start().loaded()) {
            assertTrue(barcode(symbol, one))
            assertTrue(ocr(pass, symbol, pass, 32768, fields))
            stopped()
        }
        val review = assertIs<ScanResult.Review>(results.single())
        assertEquals("CCC", review.barcode?.legs?.single()?.origin)
        assertEquals("AAA", review.ocr?.origin)
        assertTrue(review.requiresPassengerConfirmation)
        with(start().loaded()) { assertTrue(ocr(pass, null, symbol, 32767, fields)); stopped() }
        assertNull(assertIs<ScanResult.Review>(results.last()).barcode)
        for (attempt in 0..5) with(start().loaded()) {
            assertTrue(barcode(symbol, if (attempt == 5) code.parse(byteArrayOf(2, 1, 2)) else one))
            assertFalse(when (attempt) {
                0 -> barcode(symbol, one)
                1 -> barcode(adjacent, code.parse(byteArrayOf(0)))
                2 -> ocr(pass, symbol, adjacent, 1, fields)
                3 -> ocr(adjacent, symbol, symbol, 1, fields)
                4 -> ocr(pass, null, pass, 1, fields)
                else -> ocr(pass, symbol, pass, 1, fields)
            })
            stopped()
            assertEquals(ScanError.SELECT_CROP, failed())
        }
    }
}
