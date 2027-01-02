package io.tripventory.shared.flight.share

import io.tripventory.shared.api.ConfirmedCompanionAvatarDto
import io.tripventory.shared.api.FlightInvitationCardDto
import io.tripventory.shared.api.ShareParticipantRole
import io.tripventory.shared.api.ShareableFlightLegDto
import io.tripventory.shared.api.SharedFlightStatusKind
import io.tripventory.shared.api.StatusEvidenceSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FlightShareCardModelTest {
    private val sampleLeg = ShareableFlightLegDto(
        flightId = "11111111-1111-1111-1111-111111111111",
        flightNumber = "LO3901",
        originIata = "KRK",
        destinationIata = "ALC",
        originCity = "Krakow",
        destinationCity = "Alicante",
        scheduledDepartureLocal = "2027-03-14T08:15",
        scheduledArrivalLocal = "2027-03-14T11:45",
    )

    @Test
    fun `avatarStack caps visible confirmed companions and reports overflow`() {
        val people = (1..6).map { ConfirmedCompanionAvatarDto("Person $it", "P$it", "blue") }
        val stack = FlightShareCardModel.avatarStack(people, maxVisible = 4)
        assertEquals(4, stack.visible.size)
        assertEquals(2, stack.overflowCount)

        val small = FlightShareCardModel.avatarStack(people.take(3), maxVisible = 4)
        assertEquals(3, small.visible.size)
        assertEquals(0, small.overflowCount)
    }

    @Test
    fun `collapseDuplicates merges identical canonical leg cards while preserving secondary ids`() {
        val inv1 = FlightInvitationCardDto(
            invitationId = "inv-1", sessionId = "s-1", senderUserId = "u-1", senderDisplayName = "Anna",
            senderInitials = "A", senderAvatarColorKey = "blue", suggestedRole = ShareParticipantRole.CO_TRAVELLER,
            legs = listOf(sampleLeg), createdAt = "2026-12-30T10:00:00Z",
        )
        val inv2 = inv1.copy(invitationId = "inv-2", sessionId = "s-2", senderUserId = "u-2", senderDisplayName = "Marek")
        val inv3 = inv1.copy(
            invitationId = "inv-3",
            legs = listOf(sampleLeg.copy(originIata = "KRK", destinationIata = "BGY", flightNumber = "FR2102")),
        )
        val collapsed = FlightShareCardModel.collapseDuplicates(listOf(inv1, inv2, inv3))
        assertEquals(2, collapsed.size)
        assertEquals(listOf("inv-2"), collapsed[0].duplicateInvitationIds)
        assertTrue(collapsed[1].duplicateInvitationIds.isEmpty())
    }

    @Test
    fun `messengerFallbackText is localized in PL and EN without booking info`() {
        val pl = FlightShareCardModel.messengerFallbackText("pl", "Krakowa", "Alicante", "https://tripventory.example/f/tvf_TEST")
        assertTrue(pl.startsWith("Lecę z Krakowa do Alicante."))
        assertTrue(pl.contains("https://tripventory.example/f/tvf_TEST"))
        assertFalse(pl.contains("Booking", ignoreCase = true))

        val en = FlightShareCardModel.messengerFallbackText("en", "Krakow", "Alicante", null)
        assertEquals("Flying from Krakow to Alicante. Flying with me or want to follow the flight?", en)
    }

    @Test
    fun `greatCircle handles antimeridian crossings cleanly`() {
        val arc = FlightShareCardModel.illustrativeGreatCircle(35.5494, 139.7798, 37.6213, -122.3790, steps = 40)
        assertEquals(41, arc.points.size)
        assertTrue(arc.crossesDateLine)
    }

    @Test
    fun `export specs exclude private QR, invitation links, and booking codes by default`() {
        listOf(FlightShareCardModel.LANDSCAPE_EXPORT, FlightShareCardModel.STORY_EXPORT).forEach { spec ->
            assertFalse(spec.includesBookingCode)
            assertFalse(spec.includesPrivateQr)
            assertFalse(spec.includesInvitationLink)
        }
    }

    @Test
    fun `status labels stay honest between estimate and provider confirmation`() {
        assertEquals("in_flight_live", FlightShareCardModel.primaryFactLabel(SharedFlightStatusKind.IN_FLIGHT, StatusEvidenceSource.PROVIDER_CONFIRMED))
        assertEquals("in_flight_est", FlightShareCardModel.primaryFactLabel(SharedFlightStatusKind.IN_FLIGHT, StatusEvidenceSource.ESTIMATED))
        assertEquals("personal_confirmed", FlightShareCardModel.primaryFactLabel(SharedFlightStatusKind.PERSONALLY_CONFIRMED, StatusEvidenceSource.USER_CONFIRMED))
        assertEquals("aircraft_landed", FlightShareCardModel.primaryFactLabel(SharedFlightStatusKind.LANDED, StatusEvidenceSource.PROVIDER_CONFIRMED))
    }
}
