package io.tripventory.deals

import io.tripventory.deals.infrastructure.readHints
import io.tripventory.shared.deals.*
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.*

class DiscoveryScenarioTest {
    private val clock = Instant.parse("2026-12-31T12:00:00Z")
    private val time = kotlin.time.Instant.parse(clock.toString())

    @Test fun archivedConnectionFromSimulatedDiscovery() {
        val scan = discovery(clock).single { it.path == "google-flights/v1/deals" }
        assertEquals("KRK", scan.params["from"])
        assertEquals(setOf("from", "gl", "hl", "currency"), scan.params.keys)
        val simulated = Json.parseToJsonElement("""{"deals":[{"destination":"CMB",
            "start_date":"2027-08-19","end_date":"2027-09-05","price":{"amount":1200,"currency":"PLN"}}]}""")
        val hint = scan.readHints(simulated.jsonObject).single()
        val candidate = Lead("792aeea6-734a-4cf8-96ab-c3c63900b774", clock.toString(),
            scan.params.getValue("from"), hint.destination, hint.departure.toString(), hint.returnDate.toString(),
            "SOUTH_ASIA", hint.minor, "REGULAR", "https://www.kayak.pl/loty/", "LK", "J9", false, 1)
        assertTrue(candidate.valid(clock) && Research.qualifies(candidate))
        assertEquals(120000L, candidate.amountMinor)
        // A separate itinerary fixture supplies details absent from the discovery hint.
        val trip = Deal("fixture", listOf(
            DealLeg("KRK","KWI","J9","2027-08-19T05:00:00Z","2027-08-19T10:00:00Z","Europe/Warsaw","Asia/Kuwait"),
            DealLeg("KWI","CMB","J9","2027-08-19T12:00:00Z","2027-08-19T18:00:00Z","Asia/Kuwait","Asia/Colombo")
        ), listOf(
            DealLeg("CMB","KWI","J9","2027-09-05T05:00:00Z","2027-09-05T11:00:00Z","Asia/Colombo","Asia/Kuwait"),
            DealLeg("KWI","KRK","J9","2027-09-05T13:00:00Z","2027-09-05T18:00:00Z","Asia/Kuwait","Europe/Warsaw")
        ), candidate.amountMinor, region=candidate.region, country="LK", checked=clock.toString(),
            expires=clock.plusSeconds(600).toString(), source="TEST")
        assertEquals(2, trip.stops)
        assertEquals(listOf(trip), DealFilter(connectionsOnly=true).select(listOf(trip), time))
        assertTrue(DealFilter(direct=true).select(listOf(trip), time).isEmpty())
        assertTrue(DealFilter(segment=Segment.OW).select(listOf(trip), time).isEmpty())
        assertFalse(trip.eligible(time + kotlin.time.Duration.parse("10m")))
    }

    @Test fun dayReturnRequiresLocalArrivalAndSixHours() {
        val out = DealLeg("KRK","GDN","FR","2027-02-01T06:00:00Z","2027-02-01T07:00:00Z",
            "Europe/Warsaw","Europe/Warsaw")
        val back = out.copy(from="GDN",to="KRK", departure="2027-02-01T13:00:00Z", arrival="2027-02-01T14:00:00Z")
        val trip = Deal("day",listOf(out),listOf(back),12000,region="EUROPE",country="PL",
            checked=clock.toString(),expires=clock.plusSeconds(300).toString(),source="TEST")
        assertEquals(Break.DAY,trip.breakType())
        assertNull(trip.copy(inbound=listOf(back.copy(departure="2027-02-01T12:59:00Z"))).breakType())
        assertNull(trip.copy(inbound=listOf(back.copy(arrival="2027-02-01T23:00:00Z"))).breakType())
    }
}
