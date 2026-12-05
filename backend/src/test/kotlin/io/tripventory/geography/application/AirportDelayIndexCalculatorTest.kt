package io.tripventory.geography.application

import io.tripventory.geography.api.AirportBoardFlightResponse
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AirportDelayIndexCalculatorTest {
    @Test
    fun `calculates disruption ratio from flights with an operational signal only`() {
        val result = AirportDelayIndexCalculator.calculate(
            listOf(
                flight("FR100", "DELAYED", 24),
                flight("BA200", "CANCELLED"),
                flight("LH300", "ON TIME"),
                flight("KL400", "LANDED")
            )
        )

        assertEquals(50, result?.disruptedPercentage)
        assertEquals(2, result?.disruptedFlights)
        assertEquals(4, result?.totalFlights)
        assertEquals("HIGH", result?.level)
        assertEquals(24, result?.averageDelayMinutes)
    }

    @Test
    fun `recognizes all live operational statuses used by AeroDataBox`() {
        val result = AirportDelayIndexCalculator.calculate(
            listOf(
                flight("FR100", "ENROUTE"),
                flight("BA200", "GATECLOSED"),
                flight("LH300", "APPROACHING"),
                flight("KL400", "CHECKIN"),
                flight("WZ500", "EXPECTED")
            )
        )

        assertEquals(0, result?.disruptedPercentage)
        assertEquals(4, result?.totalFlights)
        assertEquals("LOW", result?.level)
    }

    @Test
    fun `scheduled flights without an operational update do not imply zero delays`() {
        val result = AirportDelayIndexCalculator.calculate(
            listOf(flight("FR100", "SCHEDULED"), flight("BA200", "EXPECTED"))
        )

        assertNull(result)
    }

    @Test
    fun `computes positive delay and ignores early arrival across ISO and space-separated timestamps`() {
        assertEquals(
            20,
            AirportDelayIndexCalculator.delayMinutes("2026-12-05T10:00", "2026-12-05T10:20")
        )
        assertEquals(
            25,
            AirportDelayIndexCalculator.delayMinutes("2026-12-05 10:00+01:00", "2026-12-05 10:25+01:00")
        )
        assertEquals(
            90,
            AirportDelayIndexCalculator.delayMinutes("2026-12-05 10:00+01:00", "2026-12-05 10:30Z")
        )
        assertEquals(
            0,
            AirportDelayIndexCalculator.delayMinutes("2026-12-05T10:20", "2026-12-05T10:10")
        )
        assertNull(AirportDelayIndexCalculator.delayMinutes("not-a-time", "2026-12-05T10:20"))
    }

    @Test
    fun `excludes codeshare marketing rows so one delayed flight does not inflate disruption metrics`() {
        val result = AirportDelayIndexCalculator.calculate(
            listOf(
                flight("LO100", "DELAYED", 30, isCodeshare = false),
                flight("LH5700", "DELAYED", 30, isCodeshare = true),
                flight("UA9901", "DELAYED", 30, isCodeshare = true),
                flight("BA200", "ON TIME", isCodeshare = false),
                flight("KL400", "LANDED", isCodeshare = false),
                flight("AF500", "ON TIME", isCodeshare = false)
            )
        )

        assertEquals(4, result?.totalFlights)
        assertEquals(1, result?.disruptedFlights)
        assertEquals(25, result?.disruptedPercentage)
        assertEquals("MODERATE", result?.level)
        assertEquals(30, result?.averageDelayMinutes)
    }

    private fun flight(
        number: String,
        status: String,
        delay: Int? = null,
        isCodeshare: Boolean = false
    ) = AirportBoardFlightResponse(
        flightNumber = number,
        airlineName = null,
        direction = "DEPARTURE",
        otherAirportCode = "XXX",
        otherAirportName = null,
        scheduledTimeLocal = "2026-12-05T10:00",
        estimatedTimeLocal = delay?.let { "2026-12-05T10:${(it).toString().padStart(2, '0')}" },
        terminal = null,
        gate = null,
        status = status,
        delayMinutes = delay,
        isCodeshare = isCodeshare
    )
}
