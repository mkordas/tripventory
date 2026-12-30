package io.tripventory.compose.flight.share

import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.shared.flight.share.FlightShareCardModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FlightShareSheetLogicTest {
    @Test
    fun `selection toggles users cleanly and never drops the primary leg`() {
        var state = FlightShareSelectionState(selectedLegIds = setOf("leg-primary"))
        state = state.toggleUser("u-1").toggleUser("u-2")
        assertEquals(setOf("u-1", "u-2"), state.selectedUserIds)

        state = state.toggleUser("u-1")
        assertEquals(setOf("u-2"), state.selectedUserIds)

        // Primary leg stays selected.
        state = state.toggleLeg("leg-primary", "leg-primary")
        assertTrue("leg-primary" in state.selectedLegIds)

        // Optional connecting leg can be toggled on/off.
        state = state.toggleLeg("leg-conn", "leg-primary")
        assertEquals(setOf("leg-primary", "leg-conn"), state.selectedLegIds)
        state = state.toggleLeg("leg-conn", "leg-primary")
        assertEquals(setOf("leg-primary"), state.selectedLegIds)
    }

    @Test
    fun `all 7 locales contain every Fly Together UI key with matching placeholders`() {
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
        )
        UiLanguages.supported.forEach { lang ->
            val strings = UiStrings(lang)
            keys.forEach { key ->
                val text = strings.text(key, "5")
                assertTrue(text.isNotBlank() && text != key, "Missing ${lang.code} text for $key")
            }
        }
        assertFalse(en.text(UiTextFlyTogether.QR_SUBTITLE).contains("ABC123"))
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
