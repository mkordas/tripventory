package io.tripventory.compose.flight.share

import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.shared.api.ShareParticipantRole
import io.tripventory.shared.flight.share.FlightShareCardModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FlightShareSheetLogicTest {
    @Test
    fun `selection toggles users cleanly and never drops the primary leg`() {
        var state = FlightShareSelectionState(selectedLegIds = setOf("leg-primary"))
        state = state.toggleUser("u-1").toggleUser("u-2")
        assertEquals(setOf("u-1", "u-2"), state.selectedUserIds)

        state = state.toggleUser("u-1")
        assertEquals(setOf("u-2"), state.selectedUserIds)

        state = state.toggleLeg("leg-primary", "leg-primary")
        assertTrue("leg-primary" in state.selectedLegIds)

        state = state.toggleLeg("leg-conn", "leg-primary")
        assertEquals(setOf("leg-primary", "leg-conn"), state.selectedLegIds)
        state = state.toggleLeg("leg-conn", "leg-primary")
        assertEquals(setOf("leg-primary"), state.selectedLegIds)
    }

    @Test
    fun `undo window strictly respects server deadline and preserves retry scope`() {
        val state = FlightShareSelectionState(
            failedUserIds = listOf("u-fail"),
            lastSentInvitationIds = listOf("inv-1"),
            undoUntilEpochSeconds = 1000L,
            lastBatchIdempotencyKey = "batch-key-123",
            lastBatchLegIds = listOf("leg-1", "leg-2"),
            lastBatchRole = ShareParticipantRole.FOLLOWER,
        )
        assertTrue(state.isUndoWindowOpen(999L))
        assertFalse(state.isUndoWindowOpen(1000L))
        assertFalse(state.isUndoWindowOpen(1005L))
        assertFalse(state.copy(lastSentInvitationIds = emptyList()).isUndoWindowOpen(500L))
        assertEquals("batch-key-123", state.lastBatchIdempotencyKey)
        assertEquals(listOf("leg-1", "leg-2"), state.lastBatchLegIds)
        assertEquals(ShareParticipantRole.FOLLOWER, state.lastBatchRole)
    }

    @Test
    fun `runShareCall preserves success and failure and always rethrows CancellationException`() = runTest {
        val ok = runShareCall { "ok" }
        assertTrue(ok.isSuccess)
        assertEquals("ok", ok.getOrNull())

        val err = runShareCall<String> { throw IllegalStateException("boom") }
        assertTrue(err.isFailure)

        assertFailsWith<CancellationException> {
            runShareCall<String> { throw CancellationException("cancelled") }
        }
    }

    @Test
    fun `computeDayOffsetLabel handles overnight and same-day arrivals`() {
        assertNull(computeDayOffsetLabel("2027-06-14T08:15", "2027-06-14T10:45"))
        assertEquals("+1d", computeDayOffsetLabel("2027-06-14T22:15", "2027-06-15T06:45"))
        assertEquals("+2d", computeDayOffsetLabel("2027-06-14T23:00", "2027-06-16T02:00"))
        assertEquals("-1d", computeDayOffsetLabel("2027-06-15T01:00", "2027-06-14T23:30"))
        assertNull(computeDayOffsetLabel(null, "2027-06-14T10:45"))
    }

    @Test
    fun `all 7 locales contain every Fly Together UI key including P0 and P1 additions`() {
        val en = UiStrings(UiLanguages.fromTag("en"))
        val keys = listOf(
            UiTextFlyTogether.SHEET_TITLE,
            UiTextFlyTogether.REPEAT_ACTION,
            UiTextFlyTogether.REPEAT_CONTEXT,
            UiTextFlyTogether.SEND_COUNT,
            UiTextFlyTogether.SHOW_QR,
            UiTextFlyTogether.NEARBY,
            UiTextFlyTogether.MY_CODE,
            UiTextFlyTogether.INBOX_JOIN,
            UiTextFlyTogether.INBOX_MATCH_LINK,
            UiTextFlyTogether.INBOX_FOLLOW,
            UiTextFlyTogether.ARRIVAL_BUTTON,
            UiTextFlyTogether.QR_END_NOTE,
            UiTextFlyTogether.FOLLOWING_TITLE,
            UiTextFlyTogether.ACTION_FAILED,
            UiTextFlyTogether.UNDO_ALREADY_ACCEPTED,
            UiTextFlyTogether.UNDO_PARTIAL,
            UiTextFlyTogether.QR_EXPIRED,
            UiTextFlyTogether.NEARBY_STOP,
            UiTextFlyTogether.PENDING_WITHDRAW,
            UiTextFlyTogether.ALERTS_SAVED_NOTE,
            UiTextFlyTogether.LEGS_SELECT_HINT,
            UiTextFlyTogether.GUEST_STORAGE_DISABLED,
            UiTextFlyTogether.GUEST_LEFT,
            UiTextFlyTogether.INVITE_BY_CODE,
            UiTextFlyTogether.CODE_ENTRY_TITLE,
            UiTextFlyTogether.CODE_ENTRY_SUBTITLE,
            UiTextFlyTogether.PERSONAL_CODE_NOTE,
            UiTextFlyTogether.WEB_LINK_UNCONFIGURED,
        )
        UiLanguages.supported.forEach { lang ->
            val strings = UiStrings(lang)
            keys.forEach { key ->
                val text = strings.text(key, "5", "2")
                assertTrue(text.isNotBlank() && text != key, "Missing ${lang.code} text for $key")
            }
        }
        assertFalse(en.text(UiTextFlyTogether.QR_SUBTITLE).contains("ABC123"))
    }

    @Test
    fun `FlightCalendarFile buildMulti emits unique UIDs per leg with zero booking codes`() {
        val leg1 = io.tripventory.shared.domain.FlightShareFacts(
            flightId = "leg-1", flightNumber = "TK1272", originIata = "KRK", destinationIata = "IST",
            originName = "Krakow", destinationName = "Istanbul",
            departureLocal = "2027-08-01T10:00", arrivalLocal = "2027-08-01T13:30",
            departureInstantUtc = "2027-08-01T08:00:00Z", arrivalInstantUtc = "2027-08-01T10:30:00Z",
            bookingCode = null,
        )
        val leg2 = io.tripventory.shared.domain.FlightShareFacts(
            flightId = "leg-2", flightNumber = "TK606", originIata = "IST", destinationIata = "EBB",
            originName = "Istanbul", destinationName = "Entebbe",
            departureLocal = "2027-08-01T16:00", arrivalLocal = "2027-08-01T22:30",
            departureInstantUtc = "2027-08-01T13:00:00Z", arrivalInstantUtc = "2027-08-01T19:30:00Z",
            bookingCode = null,
        )
        val ics = io.tripventory.shared.domain.FlightCalendarFile.buildMulti(
            listOf(leg1 to false, leg2 to false),
            kotlin.time.Instant.parse("2027-07-01T00:00:00Z"),
        )!!
        assertEquals(2, Regex("BEGIN:VEVENT").findAll(ics).count())
        assertTrue(ics.contains("UID:flight-leg-1@tripventory"))
        assertTrue(ics.contains("UID:flight-leg-2@tripventory"))
        assertFalse(ics.contains("Booking"))
    }

    @Test
    fun `formatLocalizedShortDate renders EN and PL dates cleanly`() {
        assertEquals("14 cze 2027", formatLocalizedShortDate("2027-06-14", "pl"))
        assertEquals("Jun 14, 2027", formatLocalizedShortDate("2027-06-14", "en"))
        assertNull(formatLocalizedShortDate("invalid", "en"))
    }

    @Test
    fun `safe export specifications strictly forbid booking codes and private links`() {
        val land = landscapeExportSpec()
        val story = storyExportSpec()
        assertEquals(1200, land.widthPx)
        assertEquals(630, land.heightPx)
        assertEquals(1080, story.widthPx)
        assertEquals(1920, story.heightPx)
        assertFalse(land.includesBookingCode || land.includesPrivateQr || land.includesInvitationLink)
        assertFalse(story.includesBookingCode || story.includesPrivateQr || story.includesInvitationLink)
        assertEquals(
            "Flying from Krakow to Alicante. Flying with me or want to follow the flight?",
            FlightShareCardModel.messengerFallbackText("en", "Krakow", "Alicante", null),
        )
    }
}
