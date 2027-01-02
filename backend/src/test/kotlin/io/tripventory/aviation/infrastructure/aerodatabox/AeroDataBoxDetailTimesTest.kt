package io.tripventory.aviation.infrastructure.aerodatabox

import io.tripventory.aviation.application.DetailLeg
import io.tripventory.aviation.application.DetailTimesCache
import io.tripventory.aviation.application.FlightDetailTimesProvider
import io.tripventory.common.ServiceUnavailableException
import io.tripventory.shared.api.FlightDetailTimesDto
import org.springframework.http.MediaType
import org.springframework.test.web.client.MockRestServiceServer
import org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo
import org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess
import org.springframework.web.client.RestClient
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class AeroDataBoxDetailTimesTest {
    private val leg = DetailLeg("ZZ123", LocalDate.parse("2024-01-03"), "BCN", "HEL", UUID.randomUUID() to UUID.randomUUID())
    private val row = """{
        "number":"ZZ 123",
        "departure":{"airport":{"iata":"BCN"},"scheduledTime":{"utc":"2024-01-02 23:05Z"},
            "revisedTime":{"utc":"2024-01-02T23:30Z"},"runwayTime":{"utc":"2024-01-02T23:42Z"}},
        "arrival":{"airport":{"iata":"HEL"},"scheduledTime":{"utc":"2024-01-03T03:00Z"},
            "predictedTime":{"utc":"2024-01-03T03:15Z"}}
    }"""

    private fun lookup(rows: String, plan: Boolean = false, target: DetailLeg = leg): FlightDetailTimesDto? {
        val builder = RestClient.builder().baseUrl("https://example.test")
        val server = MockRestServiceServer.bindTo(builder).build()
        server.expect(requestTo("https://example.test/flights/number/ZZ123/2024-01-03?dateLocalRole=Departure&withAircraftImage=true&withLocation=false" + if (plan) "&withFlightPlan=true" else ""))
            .andRespond(withSuccess("""{"items":[$rows]}""", MediaType.APPLICATION_JSON))
        val provider = AeroDataBoxDetailTimes(fakeAeroDataBoxClient(builder.build()), plan) {
            assertEquals(leg.airportIds, it)
            ZoneId.of("Europe/Madrid") to ZoneId.of("Europe/Helsinki")
        }
        return provider.lookup(target).also { server.verify() }
    }

    @Test fun repeatedLocalHourSpringGapAndDateLineMatchAbsoluteTimes() {
        fun checkLeg(out: String, end: String, from: String, to: String, zone: String, destination: String,
                     localOut: String, localIn: String, other: String? = null) {
            val target = leg.copy(origin = from, destination = to, date = LocalDate.parse(localOut.take(10)),
                expectedDeparture = Instant.parse(out), expectedArrival = Instant.parse(end))
            fun item(at: String) = """{"number":"ZZ123","departure":{"airport":{"iata":"$from"},"scheduledTime":{"utc":"$at"}},
                "arrival":{"airport":{"iata":"$to"},"scheduledTime":{"utc":"$end"}}}"""
            val builder = RestClient.builder().baseUrl("https://example.test")
            val mock = MockRestServiceServer.bindTo(builder).build()
            val items = listOfNotNull(other, out).joinToString(",") { item(it) }
            mock.expect(requestTo("https://example.test/flights/number/ZZ123/${target.date}?dateLocalRole=Departure&withAircraftImage=true&withLocation=false"))
                .andRespond(withSuccess("[$items]", MediaType.APPLICATION_JSON))
            val provider = AeroDataBoxDetailTimes(fakeAeroDataBoxClient(builder.build())) {
                ZoneId.of(zone) to ZoneId.of(destination)
            }
            val result = assertNotNull(provider.lookup(target))
            assertEquals("MATCH", result.radarMatch)
            assertEquals(localOut, result.scheduledDeparture)
            assertEquals(localIn, result.scheduledArrival)
            mock.verify()
        }
        checkLeg("2026-10-25T01:15:00Z", "2026-10-25T03:30:00Z", "BCN", "HEL", "Europe/Madrid",
            "Europe/Helsinki", "2026-10-25T02:15", "2026-10-25T05:30", "2026-10-25T00:15:00Z")
        checkLeg("2026-03-29T00:30:00Z", "2026-03-29T02:30:00Z", "BCN", "HEL", "Europe/Madrid",
            "Europe/Helsinki", "2026-03-29T01:30", "2026-03-29T05:30")
        checkLeg("2026-01-03T08:00:00Z", "2026-01-03T16:30:00Z", "AKL", "HNL", "Pacific/Auckland",
            "Pacific/Honolulu", "2026-01-03T21:00", "2026-01-03T06:30")
        checkLeg("2026-01-03T23:00:00Z", "2026-01-04T08:00:00Z", "HNL", "AKL", "Pacific/Honolulu",
            "Pacific/Auckland", "2026-01-03T13:00", "2026-01-04T21:00")
    }

    @Test fun fiveMinuteShiftIsNotProofOfOperator() {
        val target = leg.copy(expectedDeparture = Instant.parse("2024-01-02T23:10:00Z"),
            expectedArrival = Instant.parse("2024-01-03T03:05:00Z"))
        fun source(role: String) = row.replaceFirst("{", """{"codeshareStatus":"$role","airline":{"iata":"ZZ"},""")
        assertEquals("MATCH", lookup(source("Unknown"), target = target)?.radarMatch)
        assertNull(lookup(source("Unknown"), target = target)?.confirmedOperator)
        assertEquals("ZZ", lookup(source("IsOperator"), target = target)?.confirmedOperator)
        assertEquals("MARKETING", lookup(source("IsCodeshared"), target = target)?.radarMatch)
        assertNull(lookup("$row,$row", target = target))
        assertEquals("SCHEDULE", lookup(row, target = target.copy(expectedDeparture = target.expectedDeparture!!.plusSeconds(600)))?.radarMatch)
    }

    @Test
    fun separatesScheduleEstimateAndRunwayAcrossMidnight() {
        val result = assertNotNull(lookup(row))
        assertEquals("2024-01-03T00:05", result.scheduledDeparture)
        assertEquals("2024-01-03T00:30", result.revisedDeparture)
        assertNotNull(result.receivedAtUtc)
        assertEquals("2024-01-02T23:30:00Z", result.revisedDepartureUtc)
        assertEquals("2024-01-03T03:15:00Z", result.revisedArrivalUtc)
        assertEquals("2024-01-03T00:42", result.runwayDeparture)
        assertEquals("2024-01-03T05:15", result.revisedArrival)
        assertNull(result.runwayArrival)
    }

    @Test
    fun confirmsOnlyTerminalLiveRunwayArrivalWithPostArrivalUpdate() {
        val completed = row.replace(""""number":""", """"status":"Arrived","lastUpdatedUtc":"2024-01-03T03:20Z","number":""")
            .replace(""""predictedTime":""", """"quality":["Live"],"runwayTime":{"utc":"2024-01-03T03:10Z"},"predictedTime":""")
        val times = assertNotNull(lookup(completed))
        assertEquals("2024-01-03T03:10:00Z", times.confirmedRunwayArrivalUtc)
        assertEquals("2024-01-02T23:05:00Z", times.scheduledDepartureUtc)
        assertEquals("2024-01-03T03:15:00Z", times.revisedArrivalUtc)
        for (unconfirmed in listOf(
            completed.replace("Arrived", "Departed"),
            completed.replace("""["Live"]""", """["Live","Approximate"]"""),
            completed.replace("""["Live"]""", """["Basic"]"""),
            completed.replace("""["Live"]""", """["Live",{}]"""),
            completed.replace("""["Live"]""", """[["Live"]]"""),
            completed.replace("""["Live"]""", """"Live""""),
            completed.replace("03:20Z", "03:09Z"),
            completed.replace(""""runwayTime":{"utc":"2024-01-03T03:10Z"},""", ""),
        )) assertNull(assertNotNull(lookup(unconfirmed)).confirmedRunwayArrivalUtc)
    }

    @Test
    fun rejectsAmbiguityAndWrongIdentity() {
        assertNull(lookup("$row,$row"))
        assertNull(lookup(row.replace("HEL", "AMS")))
        assertNull(lookup(row.replace("ZZ 123", "ZZ 124")))
        assertNull(lookup(row.replace("2024-01-02", "2024-01-01")))
    }

    @Test
    fun briefFailureCooldownThenRefreshAfterFiveMinutes() {
        var clock = Instant.EPOCH
        val cache = DetailTimesCache { clock }
        var calls = 0
        val provider = FlightDetailTimesProvider {
            if (++calls == 1) throw ServiceUnavailableException("offline")
            FlightDetailTimesDto(scheduledDeparture = "2024-01-03T00:05")
        }
        repeat(2) { assertNull(cache.get(leg, provider).scheduledDeparture) }
        assertEquals(1, calls)
        clock = clock.plusSeconds(30)
        repeat(2) { assertNotNull(cache.get(leg, provider).scheduledDeparture) }
        assertEquals(2, calls)
        assertNotNull(cache.peek(leg))
        assertNull(cache.peek(leg.copy(destination = "AMS")))
        assertEquals(2, calls)
        clock = clock.plusSeconds(300)
        assertNull(cache.peek(leg))
        assertEquals(2, calls)
        cache.get(leg, provider)
        assertEquals(3, calls)
    }

    @Test
    fun keepsStationRolesAndRejectsUntrustedPhotoHosts() {
        val enriched = row.replace("\"departure\":{", """"departure":{"checkInDesk":"11–14","gate":"A2","baggageBelt":"wrong",""")
            .replace("\"arrival\":{", """"arrival":{"terminal":"2","baggageBelt":"7","checkInDesk":"wrong",""")
            .replace("\"number\":", """
                "aircraft":{"reg":"SYNTH","model":"Example","modeS":"A12F00",
                    "image":{"author":"Example","license":"AttributionCC","webUrl":"https://commons.wikimedia.org/wiki/File:Example.jpg"}},
                "flightPlan":{"route":"DCT EXAMP","status":"Active"},
                "number":
            """.trimIndent())
        val result = assertNotNull(lookup(enriched, plan = true))
        assertEquals("11–14", result.departure?.checkIn)
        assertEquals("A2", result.departure?.gate)
        assertNull(result.departure?.belt)
        assertEquals("7", result.arrival?.belt)
        assertEquals("2", result.arrival?.terminal)
        assertNull(result.arrival?.checkIn)
        assertEquals("Example", result.aircraftModel)
        assertEquals("A12F00", result.modeS)
        assertEquals("SYNTH", result.registration)
        assertEquals("Example", result.photo?.author)
        assertEquals("DCT EXAMP", result.filedRoute)
        for (status in listOf("Cancelled", "Dropped")) {
            assertNull(assertNotNull(lookup(enriched.replace("Active", status), plan = true)).filedRoute)
        }
        val plain = assertNotNull(lookup(enriched.replace("wikimedia.org", "wikimedia.org@evil.example")))
        assertNull(plain.photo)
        assertNull(plain.filedRoute)
    }

    @Test
    fun delaysRequireOptInAndExcludeOverlappingHourlySamples() {
        val builder = RestClient.builder().baseUrl("https://example.test")
        val server = MockRestServiceServer.bindTo(builder).build()
        val overall = """{"airportIcao":"EFHK","class":"Flight","medianDelay":"-00:03:30",
            "numConsideredFlights":27,"fromUtc":"2024-01-01T00:00Z","toUtc":"2024-02-01T00:00Z"}"""
        server.expect(requestTo("https://example.test/flights/ZZ123/delays")).andRespond(withSuccess(
            """{"number":"ZZ 123","destinations":[$overall,${overall.replace("Flight\"", "FlightAndHour\"")}]}""",
            MediaType.APPLICATION_JSON))
        val client = fakeAeroDataBoxClient(builder.build())
        fun provider(enabled: Boolean) = AeroDataBoxDetailTimes(client, delays = enabled) {
            ZoneId.of("Europe/Madrid") to ZoneId.of("Europe/Helsinki")
        }
        assertNull(provider(false).lookup(leg.copy(delays = true)))
        val median = assertNotNull(provider(true).lookup(leg.copy(delays = true))).delays.single()
        assertEquals(-4, median.minutes)
        assertEquals(27, median.sample)
        assertEquals("EFHK", median.airport)
        assertEquals(false, median.departure)
        server.verify()
    }
}
