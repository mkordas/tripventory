package io.tripventory.shared.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FlightQualityInboxTest {
    private val krk = QualityAirportSnapshot("KRK", "Europe/Warsaw", GeoCoordinate(50.0777, 19.7848))
    private val fra = QualityAirportSnapshot("FRA", "Europe/Berlin", GeoCoordinate(50.0379, 8.5622))
    private val jfk = QualityAirportSnapshot("JFK", "America/New_York", GeoCoordinate(40.6413, -73.7781))

    private val baseEpoch = 1_750_000_000_000L // 2025-06-15T14:13:20Z

    private fun validFlight(
        status: String = "COMPLETED",
        origin: QualityAirportSnapshot = krk,
        destination: QualityAirportSnapshot = fra,
        depEpoch: Long = baseEpoch - 7_200_000L,
        arrEpoch: Long = baseEpoch - 1_200_000L, // 100 min
        depZone: String = "Europe/Warsaw",
        arrZone: String = "Europe/Berlin",
        depDstAmbiguous: Boolean = false,
        arrDstAmbiguous: Boolean = false,
        proposedDep: QualityMomentSnapshot? = null,
        proposedArr: QualityMomentSnapshot? = null
    ) = FlightQualityFlightInput(
        flightId = "11111111-1111-4111-8111-111111111111",
        flightNumber = "LO381",
        status = status,
        origin = origin,
        destination = destination,
        scheduledDeparture = QualityMomentSnapshot("2025-06-15T10:00", depZone, "+02:00", depEpoch),
        scheduledArrival = QualityMomentSnapshot("2025-06-15T11:40", arrZone, "+02:00", arrEpoch),
        departureDstAmbiguous = depDstAmbiguous,
        arrivalDstAmbiguous = arrDstAmbiguous,
        proposedAlignedDeparture = proposedDep,
        proposedAlignedArrival = proposedArr
    )

    @Test
    fun `clean completed flight produces no quality issues`() {
        val issues = FlightQualityRuleEvaluator.evaluateFlight(validFlight(), nowEpochMillis = baseEpoch)
        assertTrue(issues.isEmpty())
    }

    @Test
    fun `cancelled flights are ignored by quality rules`() {
        val flight = validFlight(
            status = "CANCELLED",
            origin = krk.copy(coordinates = null),
            depEpoch = baseEpoch - 300_000L,
            arrEpoch = baseEpoch - 120_000L // 3 minutes
        )
        assertTrue(FlightQualityRuleEvaluator.evaluateFlight(flight, nowEpochMillis = baseEpoch).isEmpty())
    }

    @Test
    fun `unconfirmed past import proposes confirmation as completed without mutating source`() {
        val issues = FlightQualityRuleEvaluator.evaluateFlight(
            validFlight(status = "UNCONFIRMED"),
            nowEpochMillis = baseEpoch
        )
        val issue = issues.single()
        assertEquals(FlightQualityRuleId.UNCONFIRMED_IMPORT, issue.ruleId)
        assertEquals(FlightQualityDetailCode.UNCONFIRMED_CSV_FLIGHT, issue.detailCode)
        assertEquals(listOf("LO381"), issue.detailArgs)
        val proposal = assertNotNull(issue.proposedCorrection)
        assertEquals(FlightQualityProposalCode.CONFIRM_AS_COMPLETED, proposal.summaryCode)
        assertEquals("COMPLETED", proposal.targetStatus)
        assertNotNull(proposal.actualDeparture)
        assertNotNull(proposal.actualArrival)
    }

    @Test
    fun `unconfirmed future import proposes confirmation as planned`() {
        val futureFlight = validFlight(
            status = "UNCONFIRMED",
            depEpoch = baseEpoch + 86_400_000L,
            arrEpoch = baseEpoch + 92_400_000L
        )
        val issue = FlightQualityRuleEvaluator.evaluateFlight(futureFlight, nowEpochMillis = baseEpoch).single()
        assertEquals(FlightQualityRuleId.UNCONFIRMED_IMPORT, issue.ruleId)
        val proposal = assertNotNull(issue.proposedCorrection)
        assertEquals(FlightQualityProposalCode.CONFIRM_AS_PLANNED, proposal.summaryCode)
        assertEquals("PLANNED", proposal.targetStatus)
        assertNull(proposal.actualDeparture)
        assertNull(proposal.actualArrival)
    }

    @Test
    fun `missing airport coordinates or IATA triggers MISSING_AIRPORT`() {
        val missingCoords = validFlight(destination = fra.copy(coordinates = null))
        val coordIssue = FlightQualityRuleEvaluator.evaluateFlight(missingCoords, baseEpoch).single()
        assertEquals(FlightQualityRuleId.MISSING_AIRPORT, coordIssue.ruleId)
        assertEquals(FlightQualityDetailCode.AIRPORT_MISSING_COORDINATES, coordIssue.detailCode)
        assertEquals(listOf("FRA"), coordIssue.detailArgs)
        assertNull(coordIssue.proposedCorrection)

        val missingIata = validFlight(origin = krk.copy(iataCode = null))
        val iataIssue = FlightQualityRuleEvaluator.evaluateFlight(missingIata, baseEpoch).single()
        assertEquals(FlightQualityRuleId.MISSING_AIRPORT, iataIssue.ruleId)
        assertEquals(FlightQualityDetailCode.AIRPORT_MISSING_IATA, iataIssue.detailCode)
    }

    @Test
    fun `impossible durations detect too short, too long and supersonic speeds without auto-shifting`() {
        val tooShort = validFlight(depEpoch = baseEpoch - 600_000L, arrEpoch = baseEpoch - 300_000L) // 5 min
        val shortIssue = FlightQualityRuleEvaluator.evaluateFlight(tooShort, baseEpoch).single()
        assertEquals(FlightQualityRuleId.IMPOSSIBLE_DURATION, shortIssue.ruleId)
        assertEquals(FlightQualityDetailCode.DURATION_TOO_SHORT, shortIssue.detailCode)
        assertEquals(listOf("5"), shortIssue.detailArgs)
        assertNull(shortIssue.proposedCorrection)

        val tooLong = validFlight(depEpoch = baseEpoch - 100_000_000L, arrEpoch = baseEpoch) // ~1666 min (> 24h)
        val longIssue = FlightQualityRuleEvaluator.evaluateFlight(tooLong, baseEpoch).single()
        assertEquals(FlightQualityRuleId.IMPOSSIBLE_DURATION, longIssue.ruleId)
        assertEquals(FlightQualityDetailCode.DURATION_TOO_LONG, longIssue.detailCode)
        assertNull(longIssue.proposedCorrection)

        // KRK -> JFK (~6,900 km) in 60 minutes -> ~6,900 km/h
        val supersonic = validFlight(
            origin = krk,
            destination = jfk,
            depEpoch = baseEpoch - 3_600_000L,
            arrEpoch = baseEpoch,
            depZone = "Europe/Warsaw",
            arrZone = "America/New_York"
        )
        val speedIssue = FlightQualityRuleEvaluator.evaluateFlight(supersonic, baseEpoch).single()
        assertEquals(FlightQualityRuleId.IMPOSSIBLE_DURATION, speedIssue.ruleId)
        assertEquals(FlightQualityDetailCode.SPEED_IMPLAUSIBLE, speedIssue.detailCode)
        assertEquals(3, speedIssue.detailArgs.size)
        assertNull(speedIssue.proposedCorrection)
    }

    @Test
    fun `ambiguous zones detect generic UTC, airport mismatch with proposal, and DST overlap`() {
        val alignedDep = QualityMomentSnapshot("2025-06-15T10:00", "Europe/Warsaw", "+02:00", baseEpoch - 7_200_000L)
        val genericUtc = validFlight(depZone = "UTC", proposedDep = alignedDep)
        val utcIssue = FlightQualityRuleEvaluator.evaluateFlight(genericUtc, baseEpoch).single()
        assertEquals(FlightQualityRuleId.AMBIGUOUS_ZONE, utcIssue.ruleId)
        assertEquals(FlightQualityDetailCode.GENERIC_UTC_ZONE, utcIssue.detailCode)
        assertEquals(listOf("UTC", "Europe/Warsaw"), utcIssue.detailArgs)
        val proposal = assertNotNull(utcIssue.proposedCorrection)
        assertEquals(FlightQualityProposalCode.ALIGN_AIRPORT_TIME_ZONE, proposal.summaryCode)
        assertEquals("Europe/Warsaw", proposal.scheduledDeparture?.timeZoneId)

        val mismatch = validFlight(arrZone = "Europe/London")
        val mismatchIssue = FlightQualityRuleEvaluator.evaluateFlight(mismatch, baseEpoch).single()
        assertEquals(FlightQualityRuleId.AMBIGUOUS_ZONE, mismatchIssue.ruleId)
        assertEquals(FlightQualityDetailCode.ZONE_MISMATCH, mismatchIssue.detailCode)
        assertEquals(listOf("Europe/London", "Europe/Berlin"), mismatchIssue.detailArgs)

        val dstOverlap = validFlight(status = "UNCONFIRMED", depDstAmbiguous = true)
        val dstIssues = FlightQualityRuleEvaluator.evaluateFlight(dstOverlap, baseEpoch)
        val dstZoneIssue = dstIssues.first { it.ruleId == FlightQualityRuleId.AMBIGUOUS_ZONE }
        assertEquals(FlightQualityDetailCode.DST_OVERLAP, dstZoneIssue.detailCode)
        assertNull(dstZoneIssue.proposedCorrection)
    }

    @Test
    fun `csv import row evaluation surfaces missing airports, invalid route times and bad zones`() {
        val row = FlightQualityCsvRowInput(
            batchId = "batch-1",
            rowNumber = 4,
            rowState = "INVALID",
            flightNumber = "LO999",
            originIata = "ZZZ",
            destinationIata = "FRA",
            issueCodes = setOf("UNKNOWN_ORIGIN", "INVALID_ROUTE_TIME", "INVALID_DEPARTURE_TIME")
        )
        val issues = FlightQualityRuleEvaluator.evaluateCsvImportRow(row)
        assertEquals(
            setOf(
                FlightQualityRuleId.MISSING_AIRPORT,
                FlightQualityRuleId.IMPOSSIBLE_DURATION,
                FlightQualityRuleId.AMBIGUOUS_ZONE
            ),
            issues.map { it.ruleId }.toSet()
        )
        val airportIssue = issues.first { it.ruleId == FlightQualityRuleId.MISSING_AIRPORT }
        assertEquals(FlightQualityTargetKind.CSV_IMPORT_ROW, airportIssue.targetKind)
        assertEquals("batch-1", airportIssue.csvBatchId)
        assertEquals(4, airportIssue.csvRowNumber)
        assertEquals(listOf("4", "ZZZ"), airportIssue.detailArgs)
    }

    @Test
    fun `generic zone detector handles UTC, GMT and fixed offsets deterministically`() {
        assertTrue(FlightQualityRuleEvaluator.isGenericOrOffsetZone("UTC"))
        assertTrue(FlightQualityRuleEvaluator.isGenericOrOffsetZone("Z"))
        assertTrue(FlightQualityRuleEvaluator.isGenericOrOffsetZone("Etc/UTC"))
        assertTrue(FlightQualityRuleEvaluator.isGenericOrOffsetZone("+02:00"))
        assertTrue(FlightQualityRuleEvaluator.isGenericOrOffsetZone("GMT-5"))
        assertFalse(FlightQualityRuleEvaluator.isGenericOrOffsetZone("Europe/Warsaw"))
        assertFalse(FlightQualityRuleEvaluator.isGenericOrOffsetZone("America/New_York"))
    }

    @Test
    fun `unconfirmed flight with blocking issue offers no one-click confirmation`() {
        val flight = validFlight(status = "UNCONFIRMED", origin = krk.copy(coordinates = null))
        val issues = FlightQualityRuleEvaluator.evaluateFlight(flight, nowEpochMillis = baseEpoch)
        assertTrue(issues.any { it.ruleId == FlightQualityRuleId.MISSING_AIRPORT })
        assertNull(issues.first { it.ruleId == FlightQualityRuleId.UNCONFIRMED_IMPORT }.proposedCorrection)
    }

    @Test
    fun `unconfirmed fingerprint is stable when proposal flips from planned to completed`() {
        val flight = validFlight(status = "UNCONFIRMED")
        val before = FlightQualityRuleEvaluator.evaluateFlight(flight, baseEpoch - 10_000_000L).single()
        val after = FlightQualityRuleEvaluator.evaluateFlight(flight, baseEpoch).single()
        assertEquals(FlightQualityProposalCode.CONFIRM_AS_PLANNED, before.proposedCorrection?.summaryCode)
        assertEquals(FlightQualityProposalCode.CONFIRM_AS_COMPLETED, after.proposedCorrection?.summaryCode)
        assertEquals(before.fingerprint, after.fingerprint)
    }

    @Test
    fun `zone alignment with only actual departure targets the actual field not the scheduled one`() {
        val aligned = QualityMomentSnapshot("2025-06-15T10:00", "Europe/Warsaw", "+02:00", baseEpoch - 7_200_000L)
        val flight = validFlight(depZone = "UTC", proposedDep = aligned).copy(
            actualDeparture = QualityMomentSnapshot("2025-06-15T10:00", "UTC", "Z", baseEpoch - 7_200_000L)
        )
        val proposal = assertNotNull(FlightQualityRuleEvaluator.evaluateFlight(flight, baseEpoch).single().proposedCorrection)
        assertNotNull(proposal.actualDeparture)
        assertNull(proposal.scheduledDeparture)
    }

    @Test
    fun `alias of the airport zone is not reported as a mismatch`() {
        val flight = validFlight(arrZone = "Europe/Kyiv").copy(arrivalZoneIsAirportAlias = true)
        assertTrue(FlightQualityRuleEvaluator.evaluateFlight(flight, baseEpoch).isEmpty())
    }
}
