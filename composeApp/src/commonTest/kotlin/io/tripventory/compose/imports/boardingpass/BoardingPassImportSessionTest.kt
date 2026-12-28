package io.tripventory.compose.imports.boardingpass

import io.tripventory.compose.imports.ocr.ScanError
import io.tripventory.compose.imports.ocr.productionBoardingPassAdapter
import io.tripventory.shared.domain.bcbp.PassFields
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull

@OptIn(ExperimentalCoroutinesApi::class)
class BoardingPassImportSessionTest {
    private val today = LocalDate(2027, 6, 15)
    private val coded = barcode(PassFields("AAA", "BBB", "ZZ123", 73))
    private val fake = FakeCapture()
    private var signedIn = true
    private fun TestScope.session(scope: CoroutineScope = this, adapter: FakeCapture = fake) =
        BoardingPassSession(scope, adapter) { signedIn && scope.isActive }
    private fun BoardingPassSession.review() = assertIs<PassStage.Review>(stage).review
    private fun BoardingPassSession.confirm() {
        update { it.edit(0) { leg -> leg.copy(year = 2027) }.setFlown(0, true, today).copy(passengerConfirmed = true) }
    }

    @Test fun productionHasNoAdapter() = assertNull(productionBoardingPassAdapter)

    @Test fun reviewSurvivesBackgroundingAndIsHandedOverOnce() = runTest {
        val session = session()
        session.scan()
        assertEquals(PassStage.Reading, session.stage)
        session.background() // the picker covers the app
        session.foreground()
        fake.finish(coded)
        session.confirm()
        val edited = session.review()
        session.background(); session.foreground()
        session.scan()
        assertEquals(edited, session.review(), "Neither backgrounding nor another scan may replace edits")
        assertEquals(1, fake.events.count { it == "pick" })
        session.update { it.edit(0) { leg -> leg.copy(year = 2026) }.setFlown(0, true, today) }
        assertNull(session.takeCsv(edited, today), "A newer edit was never on screen")
        val shown = session.review()
        assertEquals("Date,From,To,Flight_Number\n2026-03-14,AAA,BBB,ZZ123\n", session.takeCsv(shown, today))
        assertEquals(PassStage.Idle, session.stage)
        assertNull(session.takeCsv(shown, today))
    }

    @Test fun unconfirmedReviewIsKeptNotHandedOver() = runTest {
        val session = session()
        session.scan(); fake.finish(coded)
        assertNull(session.takeCsv(session.review(), today))
        assertFalse(session.review().passengerConfirmed)
        session.discard()
        session.confirm()
        assertEquals(PassStage.Idle, session.stage)
    }

    @Test fun backgroundingStopsReadingAndCancelIsQuiet() = runTest {
        val session = session()
        session.scan()
        fake.choosePhoto()
        session.background()
        assertEquals(PassStage.Failed(ScanError.CANCELLED), session.stage)
        assertEquals(listOf("pick", "close", "cancel"), fake.events)
        session.scan()
        assertEquals(PassStage.Failed(null), session.stage, "The native reader has not stopped yet")
        fake.scan.stopped()
        session.scan()
        session.cancel()
        assertEquals(PassStage.Idle, session.stage)
        session.scan()
        fake.scan.cancelCapture(ScanError.DENIED)
        assertEquals(PassStage.Failed(ScanError.DENIED), session.stage)
        session.scan()
        fake.choosePhoto(); advanceTimeBy(20_001); runCurrent()
        assertEquals(PassStage.Failed(ScanError.TIMEOUT), session.stage)
        fake.scan.stopped()
        assertEquals(PassStage.Failed(ScanError.TIMEOUT), session.stage)
    }

    @Test fun logoutClearsTheReviewAndRefusesLateResults() = runTest {
        val session = session()
        session.scan(); fake.finish(coded); session.confirm()
        val confirmed = session.review()
        signedIn = false
        assertNull(session.takeCsv(confirmed, today))
        signedIn = true
        assertEquals(PassStage.Idle, session.stage, "Signing back in must not bring it back")

        session.scan(); fake.finish(coded)
        signedIn = false
        session.foreground()
        assertEquals(PassStage.Idle, session.stage)
        session.scan()
        assertEquals(PassStage.Idle, session.stage)
        signedIn = true

        session.scan(); fake.choosePhoto()
        signedIn = false
        fake.scan.barcode(io.tripventory.compose.imports.ocr.Region(0.1, 0.1, 0.4, 0.4), coded)
        fake.scan.stopped()
        session.foreground()
        assertEquals(PassStage.Idle, session.stage)
        signedIn = true
    }

    @Test fun disposalStopsTheCaptureAndTheNextAccountStartsEmpty() = runTest {
        val login = CoroutineScope(coroutineContext + Job())
        val old = session(login)
        old.scan(); fake.choosePhoto()
        old.close(); login.cancel(); runCurrent()
        assertEquals(listOf("pick", "close", "cancel"), fake.events)
        fake.scan.stopped()
        assertEquals(PassStage.Idle, old.stage)
        old.scan()
        assertEquals(PassStage.Idle, old.stage)

        val other = FakeCapture()
        val next = session(adapter = other)
        assertEquals(PassStage.Idle, next.stage)
        next.scan()
        fake.scan.stopped()
        assertEquals(PassStage.Reading, next.stage)
        other.finish(coded)
        assertNotNull(next.review())
        next.close()
        assertEquals(PassStage.Idle, next.stage)
    }

    @Test fun adapterFailureAndUnattributedTextFailClosed() = runTest {
        val broken = BoardingPassSession(this, { error("SYNTH /private/photo.jpg") }) { true }
        broken.scan()
        assertEquals(PassStage.Failed(ScanError.INVALID), broken.stage)
        val session = session()
        session.scan()
        fake.finish(barcode(PassFields("AAA", "BBB"), PassFields("BBB", "CCC")), PassFields(flight = "ZZ123"))
        assertEquals(PassStage.Failed(ScanError.SELECT_CROP), session.stage)
    }
}
