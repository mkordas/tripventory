package io.tripventory.shared.flight

import io.tripventory.shared.api.AirportSnapshotEntryDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Instant

class ManualFlightPlannerTest {
    private fun airport(iata: String, zone: String?) = AirportSnapshotEntryDto("id-$iata", iata, null, "$iata Airport", timeZoneId = zone, lifecycleStatus = "ACTIVE")
    private val krk = airport("KRK", "Europe/Warsaw")
    private val fra = airport("FRA", "Europe/Berlin")
    private val jfk = airport("JFK", "America/New_York")
    private val now = Instant.parse("2027-01-10T12:00:00Z")

    private fun draft(
        number: String = "LO 3912", origin: AirportSnapshotEntryDto? = krk, destination: AirportSnapshotEntryDto? = fra,
        dep: String = "2026-06-10T06:30", arr: String = "2026-06-10T08:05", depOffset: String? = null, arrOffset: String? = null
    ) = ManualFlightDraft(number, origin, destination, dep, arr, depOffset, arrOffset)

    private fun problems(draft: ManualFlightDraft, at: Instant = now) = assertIs<ManualFlightPlan.Invalid>(ManualFlightPlanner.plan(draft, at)).problems
    private fun ready(draft: ManualFlightDraft, at: Instant = now) = assertIs<ManualFlightPlan.Ready>(ManualFlightPlanner.plan(draft, at))

    @Test
    fun `a flight that already landed is completed, with instants from the airport zones`() {
        val plan = ready(draft())

        assertEquals("COMPLETED", plan.flight.status)
        assertEquals("LO3912", plan.flight.flightNumber)
        assertEquals(Instant.parse("2026-06-10T04:30:00Z"), plan.departure)
        assertEquals(Instant.parse("2026-06-10T06:05:00Z"), plan.arrival)
        assertEquals("2026-06-10T06:30", plan.flight.departure.localDateTime)
        assertEquals(null, plan.flight.departure.utcOffset, "no offset is sent when the time is unambiguous")
    }

    @Test
    fun `status follows the device clock around the landing instant`() {
        val landing = Instant.parse("2026-06-10T06:05:00Z")
        assertEquals("PLANNED", ready(draft(), landing - kotlin.time.Duration.parse("1s")).flight.status)
        assertEquals("COMPLETED", ready(draft(), landing).flight.status)
        assertEquals("PLANNED", ready(draft(dep = "2027-03-01T06:30", arr = "2027-03-01T08:05")).flight.status)
    }

    @Test
    fun `different zones are respected on a long haul`() {
        val plan = ready(draft(destination = jfk, dep = "2026-06-10T10:00", arr = "2026-06-10T13:00"))

        assertEquals(Instant.parse("2026-06-10T08:00:00Z"), plan.departure)
        assertEquals(Instant.parse("2026-06-10T17:00:00Z"), plan.arrival)
    }

    @Test
    fun `a skipped local time is reported and not shifted`() {
        val p = problems(draft(dep = "2026-03-29T02:30", arr = "2026-03-29T04:30"))
        assertEquals(listOf(ManualFlightProblem.TimeDoesNotExist(FlightEnd.DEPARTURE)), p)
    }

    @Test
    fun `a repeated local time asks for an offset and then accepts only a valid one`() {
        val ambiguous = draft(dep = "2026-10-25T02:30", arr = "2026-10-25T04:30")
        val p = problems(ambiguous).single() as ManualFlightProblem.TimeAmbiguous
        assertEquals(FlightEnd.DEPARTURE, p.end)
        assertEquals(listOf("+02:00", "+01:00"), p.offsets)

        val early = ready(ambiguous.copy(departureOffset = "+02:00"))
        val late = ready(ambiguous.copy(departureOffset = "+01:00"))
        assertEquals(Instant.parse("2026-10-25T00:30:00Z"), early.departure)
        assertEquals(Instant.parse("2026-10-25T01:30:00Z"), late.departure)
        assertEquals("+02:00", early.flight.departure.utcOffset)

        assertEquals(listOf(ManualFlightProblem.OffsetInvalid(FlightEnd.DEPARTURE)), problems(ambiguous.copy(departureOffset = "+05:00")))
        assertEquals(listOf(ManualFlightProblem.OffsetInvalid(FlightEnd.DEPARTURE)), problems(ambiguous.copy(departureOffset = "banana")))
    }

    @Test
    fun `time order and absurd durations are rejected`() {
        assertEquals(listOf(ManualFlightProblem.ArrivalNotAfterDeparture), problems(draft(arr = "2026-06-10T05:00")))
        assertEquals(listOf(ManualFlightProblem.ArrivalNotAfterDeparture), problems(draft(arr = "2026-06-10T06:30")))
        assertEquals(listOf(ManualFlightProblem.TooLong), problems(draft(arr = "2026-06-12T08:05")))
    }

    @Test
    fun `missing airports, same airport, bad number and bad time format are all reported together`() {
        assertTrue(ManualFlightProblem.OriginMissing in problems(draft(origin = null)))
        assertTrue(ManualFlightProblem.DestinationMissing in problems(draft(destination = null)))
        assertEquals(listOf(ManualFlightProblem.SameAirport), problems(draft(destination = krk)))
        assertEquals(listOf(ManualFlightProblem.FlightNumberInvalid), problems(draft(number = "!!")))
        assertEquals(listOf(ManualFlightProblem.TimeFormat(FlightEnd.ARRIVAL)), problems(draft(arr = "tomorrow")))
        val many = problems(draft(number = "", origin = null, dep = "x"))
        assertTrue(ManualFlightProblem.FlightNumberInvalid in many && ManualFlightProblem.OriginMissing in many)
    }

    @Test
    fun `an airport without a time zone cannot be used offline`() {
        val noZone = airport("XXX", null)
        assertEquals(listOf(ManualFlightProblem.ZoneUnknown(FlightEnd.ARRIVAL)), problems(draft(destination = noZone)))
        assertEquals(listOf(ManualFlightProblem.ZoneUnknown(FlightEnd.DEPARTURE)), problems(draft(origin = noZone)))
        assertEquals(listOf(ManualFlightProblem.ZoneUnknown(FlightEnd.DEPARTURE)), problems(draft(origin = airport("BAD", "Not/AZone"))))
    }

    @Test
    fun `seconds in the typed time are accepted and kept`() {
        assertEquals("2026-06-10T06:30:15", ready(draft(dep = "2026-06-10T06:30:15")).flight.departure.localDateTime)
    }

    @Test
    fun `offline manual flight planning surfaces shared quality warnings for impossible duration, supersonic speed and missing coordinates`() {
        val krkWithCoords = krk.copy(latitude = 50.0777, longitude = 19.7848)
        val fraWithCoords = fra.copy(latitude = 50.0379, longitude = 8.5622)
        val jfkWithCoords = jfk.copy(latitude = 40.6413, longitude = -73.7781)

        val clean = ready(draft(origin = krkWithCoords, destination = fraWithCoords))
        assertTrue(clean.qualityWarnings.isEmpty())

        // 5-minute flight -> IMPOSSIBLE_DURATION (DURATION_TOO_SHORT)
        val tooShort = ready(draft(origin = krkWithCoords, destination = fraWithCoords, dep = "2026-06-10T06:30", arr = "2026-06-10T06:35"))
        assertEquals(listOf(io.tripventory.shared.domain.FlightQualityRuleId.IMPOSSIBLE_DURATION), tooShort.qualityWarnings.map { it.ruleId })
        assertEquals(io.tripventory.shared.domain.FlightQualityDetailCode.DURATION_TOO_SHORT, tooShort.qualityWarnings.single().detailCode)

        // KRK -> JFK (~6,900 km) in 1 hour -> IMPOSSIBLE_DURATION (SPEED_IMPLAUSIBLE)
        val supersonic = ready(draft(origin = krkWithCoords, destination = jfkWithCoords, dep = "2026-06-10T10:00", arr = "2026-06-10T05:00"))
        assertEquals(listOf(io.tripventory.shared.domain.FlightQualityRuleId.IMPOSSIBLE_DURATION), supersonic.qualityWarnings.map { it.ruleId })
        assertEquals(io.tripventory.shared.domain.FlightQualityDetailCode.SPEED_IMPLAUSIBLE, supersonic.qualityWarnings.single().detailCode)

        // Airport missing coordinates -> MISSING_AIRPORT
        val missingCoords = ready(draft(origin = krk, destination = fraWithCoords))
        assertEquals(listOf(io.tripventory.shared.domain.FlightQualityRuleId.MISSING_AIRPORT), missingCoords.qualityWarnings.map { it.ruleId })
    }
}
