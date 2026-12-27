package io.tripventory.compose.imports.boardingpass

import io.tripventory.compose.imports.ocr.BoardingPassAdapter
import io.tripventory.compose.imports.ocr.BoardingPassCapture
import io.tripventory.compose.imports.ocr.Region
import io.tripventory.compose.imports.ocr.ScanOperation
import io.tripventory.compose.imports.ocr.ScanResult
import io.tripventory.shared.domain.bcbp.BoardingPassParser
import io.tripventory.shared.domain.bcbp.PassFields
import io.tripventory.shared.domain.bcbp.PassResult
import io.tripventory.shared.domain.bcbp.PassengerHint
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Synthetic values only. Never derived from a real pass, and never shipped: this lives in test sources. */
internal fun barcode(vararg legs: PassFields, passenger: PassengerHint = PassengerHint.UNKNOWN): PassResult.Parsed =
    assertIs<PassResult.Parsed>(object : BoardingPassParser() {
        override fun header(input: Cursor) = Header(legs.size, passenger)
        override fun leg(input: Cursor) = legs[input.read()]
    }.parse(ByteArray(legs.size) { it.toByte() }))

internal fun reviewOf(vararg legs: PassFields, printed: PassFields? = null, passenger: PassengerHint = PassengerHint.UNKNOWN) =
    PassReview.from(ScanResult.Review(if (legs.isEmpty()) null else barcode(*legs, passenger = passenger), printed))

/** Fake native capture that drives the real capture contract. */
internal class FakeCapture : BoardingPassAdapter, ScanOperation {
    lateinit var scan: BoardingPassCapture.Session
    val events = mutableListOf<String>()
    override fun pickOne(session: BoardingPassCapture.Session) { events += "pick"; scan = session }
    override fun closeReader() { events += "close" }
    override fun cancel() { events += "cancel" }
    override fun release() { events += "release" }

    fun choosePhoto() = scan.selected(this) && scan.read(10) && scan.image(1000, 500, 1, page)

    fun decodeBarcode(coded: PassResult.Parsed): Boolean = scan.barcode(symbol, coded)

    fun finish(coded: PassResult.Parsed?, printed: PassFields? = null) {
        assertTrue(choosePhoto())
        if (coded != null) assertTrue(scan.barcode(symbol, coded))
        if (printed != null) scan.ocr(page, symbol.takeIf { coded != null }, page, 5, printed)
        scan.stopped()
    }

    private companion object {
        val page = Region(0.0, 0.0, 1.0, 1.0)
        val symbol = Region(0.1, 0.1, 0.4, 0.4)
    }
}
