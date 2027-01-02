package io.tripventory.shared.domain.briefing

import io.tripventory.shared.api.AirportBriefingDto
import io.tripventory.shared.api.BriefingOfferDto
import io.tripventory.shared.api.BriefingPlaceDto
import io.tripventory.shared.api.BriefingServiceDto
import io.tripventory.shared.api.LoungeProfileDto
import io.tripventory.shared.api.LoungeProgramRefDto
import io.tripventory.shared.api.SecurityRuleDto
import io.tripventory.shared.api.TerminalTransferDto
import io.tripventory.shared.api.UserLoungeAccessDto
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AirportBriefingResolverTest {
    private val d2025 = LocalDate.parse("2025-08-05")
    private val d2027 = LocalDate.parse("2027-01-01")

    @Test
    fun enac43HistoricalLiquidsMxpRules() {
        val rules = listOf(
            SecurityRuleDto(id = "t1-std", terminal = "t1", queue = "STANDARD", direction = "DEPARTURES", containerLimitMl = 2000, removeLiquids = false, validFrom = "2025-08-05"),
            SecurityRuleDto(id = "t2-std", terminal = "t2", queue = "STANDARD", direction = "DEPARTURES", containerLimitMl = 100, totalLimitMl = 1000, requiresTransparentBag = true, removeLiquids = true, validFrom = "2025-08-05"),
            SecurityRuleDto(id = "t2-ft", terminal = "t2", queue = "FAST_TRACK", direction = "DEPARTURES", containerLimitMl = 2000, removeLiquids = false, validFrom = "2025-08-05"),
        )
        assertEquals(2000, LiquidsSecurityResolver.resolve(rules, "t1", "STANDARD", "DEPARTURES", d2025).containerLimitMl)
        assertEquals(100, LiquidsSecurityResolver.resolve(rules, "t2", "STANDARD", "DEPARTURES", d2025).containerLimitMl)
        assertEquals(2000, LiquidsSecurityResolver.resolve(rules, "t2", "FAST_TRACK", "DEPARTURES", d2025).containerLimitMl)
        // Unknown queue at T2 must ask user to pick variant rather than guessing 100ml or 2000ml.
        val unk = LiquidsSecurityResolver.resolve(rules, "t2", null, "DEPARTURES", d2025)
        assertEquals("VARIANT_SELECTION_NEEDED", unk.status)
        assertNull(unk.containerLimitMl)
        // Unknown terminal must ask user to pick terminal.
        assertEquals("VARIANT_SELECTION_NEEDED", LiquidsSecurityResolver.resolve(rules, null, "STANDARD", "DEPARTURES", d2025).status)
    }

    @Test
    fun unknownSecurityQueueAndConflictingBagRequirementsCannotConfirmLiquidsPolicy() {
        val standard = SecurityRuleDto(id = "standard", terminal = "t1", queue = "STANDARD", containerLimitMl = 2000, removeLiquids = false)
        val restricted = standard.copy(id = "ct", queue = "CT_LANES", removeLiquids = true)
        val unknownQueue = LiquidsSecurityResolver.resolve(listOf(standard, restricted), "t1", "FAST_TRACK", "DEPARTURES", d2027)
        assertEquals("VARIANT_SELECTION_NEEDED", unknownQueue.status)
        assertNull(unknownQueue.containerLimitMl)
        val ambiguousQueue = LiquidsSecurityResolver.resolve(listOf(standard, restricted), "t1", null, "DEPARTURES", d2027)
        assertEquals("VARIANT_SELECTION_NEEDED", ambiguousQueue.status)
        val conflicting = LiquidsSecurityResolver.resolve(listOf(standard, standard.copy(id = "conflict", totalLimitMl = 1000)), "t1", "STANDARD", "DEPARTURES", d2027)
        assertEquals("CONFLICT", conflicting.status)
        assertNull(conflicting.containerLimitMl)
    }

    @Test
    fun pragueCompoundAllowanceNeverBecomesAnUnconditionalScalarDecision() {
        val t1 = SecurityRuleDto("t1", "t1", queue = "ALL", direction = "DEPARTURES", containerLimitMl = 100,
            totalLimitMl = 1000, bagCapacityMl = 1000, requiresTransparentBag = true, removeLiquids = true)
        val t2 = SecurityRuleDto("t2", "t2", queue = "ALL", direction = "DEPARTURES", containerLimitMl = 100,
            bagCapacityMl = 1000, requiresTransparentBag = true, additionalContainerLimitMl = 2000,
            additionalContainerCount = 1, notesEn = "One additional container; follow CT lane and staff instructions.")
        val rules = listOf(t1, t2)
        val first = LiquidsSecurityResolver.resolve(rules, "t1", "STANDARD", "DEPARTURES", d2027)
        assertEquals(100, first.containerLimitMl)
        assertEquals(true, first.removeLiquids)
        assertNull(first.additionalContainerLimitMl)
        for (queue in listOf(null, "STANDARD", "CT_LANES", "UNKNOWN")) {
            val second = LiquidsSecurityResolver.resolve(rules, "t2", queue, "DEPARTURES", d2027)
            assertEquals("RESOLVED", second.status)
            assertEquals(100, second.containerLimitMl)
            assertEquals(1000, second.bagCapacityMl)
            assertEquals(true, second.requiresTransparentBag)
            assertEquals(2000, second.additionalContainerLimitMl)
            assertEquals(1, second.additionalContainerCount)
            assertNull(second.removeLiquids)
            assertNull(second.removeElectronics)
            assertTrue(second.hasConditions)
        }
        assertEquals("VARIANT_SELECTION_NEEDED", LiquidsSecurityResolver.resolve(rules, null, null, "DEPARTURES", d2027).status)
        assertEquals("UNKNOWN", LiquidsSecurityResolver.resolve(rules, "unknown", null, "DEPARTURES", d2027).status)
        val conflict = LiquidsSecurityResolver.resolve(listOf(t2, t2.copy(id = "different", additionalContainerCount = 2)), "t2", null, "DEPARTURES", d2027)
        assertEquals("VARIANT_SELECTION_NEEDED", conflict.status)
        val flight = FlightContext("p", "PRG", "ALC", "CZ", "ES", "FR", Instant.parse("2027-01-04T12:00:00Z"), departureTerminal = "t2")
        val guide = AirportBriefingDto(airportId = "prg", iata = "PRG", securityRules = rules)
        val decision = AirportBriefingResolver.decide(flight, guide, Instant.parse("2027-01-01T12:00:00Z"))
        assertEquals("OPEN_GUIDE", decision.reasonCode)
        assertEquals(DecisionCertainty.CONDITIONAL, decision.certainty)
        assertEquals("security", decision.actionTarget)
        assertNull(decision.args["limitMl"])
    }

    @Test
    fun pergolesiNonSchengenLoungeRegression() {
        val lounges = listOf(
            LoungeProfileDto(
                branchId = "mxp-t1-pergolesi",
                terminal = "t1",
                zone = "AIRSIDE",
                borderZone = "NON_SCHENGEN",
                name = "Pergolesi Classic Lounge",
                hoursLocal = "06:00-22:00",
                programs = listOf(LoungeProgramRefDto("PRIORITY_PASS", sourceUrl = "https://example.org", evidenceId = "ev-1")),
            ),
            LoungeProfileDto(
                branchId = "mxp-t1-monteverdi",
                terminal = "t1",
                zone = "AIRSIDE",
                borderZone = "SCHENGEN",
                name = "Monteverdi Classic Lounge",
                hoursLocal = "06:00-21:30",
                programs = listOf(LoungeProgramRefDto("PRIORITY_PASS", sourceUrl = "https://example.org", evidenceId = "ev-1")),
            ),
        )
        val cards = listOf(UserLoungeAccessDto(id = "c1", program = "PRIORITY_PASS", alias = "PP", visitsLimit = -1))

        // MXP -> ALC (Schengen): Pergolesi EXCLUDED, Monteverdi ELIGIBLE.
        val alcZone = FlightZoneResolver.resolve("IT", "ES").borderZone
        assertEquals(FlightBorderZone.SCHENGEN, alcZone)
        val alcMatch = LoungeMatcher.match(lounges, cards, "t1", alcZone, d2027, "12:00").associateBy { it.branchId }
        assertEquals(LoungeMatchStatus.EXCLUDED, alcMatch["mxp-t1-pergolesi"]?.status)
        assertEquals(LoungeMatchStatus.ELIGIBLE, alcMatch["mxp-t1-monteverdi"]?.status)

        // MXP -> LHR (Non-Schengen): Pergolesi ELIGIBLE, Monteverdi EXCLUDED.
        val lhrZone = FlightZoneResolver.resolve("IT", "GB").borderZone
        assertEquals(FlightBorderZone.NON_SCHENGEN, lhrZone)
        val lhrMatch = LoungeMatcher.match(lounges, cards, "t1", lhrZone, d2027, "12:00").associateBy { it.branchId }
        assertEquals(LoungeMatchStatus.ELIGIBLE, lhrMatch["mxp-t1-pergolesi"]?.status)
        assertEquals(LoungeMatchStatus.EXCLUDED, lhrMatch["mxp-t1-monteverdi"]?.status)

        // MXP -> WAW -> LHR: first segment is IT -> PL (Schengen).
        assertEquals(FlightBorderZone.SCHENGEN, FlightZoneResolver.resolve("IT", "PL").borderZone)
    }

    @Test
    fun loungeNeverConfirmsUnverifiedTerminalZoneProgramTermsOrCardAllowance() {
        val generic = LoungeProgramRefDto("PRIORITY_PASS", sourceUrl = "https://example.org", evidenceId = "ev-1")
        val lounge = LoungeProfileDto(
            branchId = "branch", terminal = "t1", zone = "AIRSIDE", borderZone = "NON_SCHENGEN",
            name = "Synthetic lounge", hoursLocal = "06:00-22:00", programs = listOf(generic),
        )
        val card = UserLoungeAccessDto(id = "card", program = "PRIORITY_PASS", alias = "Card", visitsLimit = -1)
        fun status(place: LoungeProfileDto = lounge, access: UserLoungeAccessDto = card, terminal: String? = "t1",
                   zone: FlightBorderZone = FlightBorderZone.NON_SCHENGEN, time: String? = "10:00") =
            LoungeMatcher.match(listOf(place), listOf(access), terminal, zone, d2027, time).single().status

        assertEquals(LoungeMatchStatus.UNKNOWN_ZONE, status(terminal = null))
        assertEquals(LoungeMatchStatus.UNKNOWN_ZONE, status(place = lounge.copy(zone = "UNKNOWN")))
        assertEquals(LoungeMatchStatus.UNKNOWN_ZONE, status(place = lounge.copy(borderZone = "UNKNOWN")))
        assertEquals(LoungeMatchStatus.UNKNOWN_ZONE, status(zone = FlightBorderZone.NOT_APPLICABLE))
        assertEquals(LoungeMatchStatus.UNKNOWN_ZONE, status(place = lounge.copy(borderZone = "INTERNATIONAL"), zone = FlightBorderZone.NOT_APPLICABLE))
        assertEquals(LoungeMatchStatus.EXCLUDED, status(zone = FlightBorderZone.SCHENGEN))
        assertEquals(LoungeMatchStatus.NO_ACCESS_CONFIGURED, status(access = card.copy(validFrom = "2028-01-01")))
        assertEquals(LoungeMatchStatus.NO_ACCESS_CONFIGURED, status(access = card.copy(validFrom = "nonsense")))
        assertEquals(LoungeMatchStatus.CONDITIONAL, status(access = card.copy(visitsLimit = null)))
        assertEquals(LoungeMatchStatus.CONDITIONAL, status(place = lounge.copy(programs = listOf(generic.copy(linkOnly = true)))))
        val restricted = lounge.copy(programs = listOf(generic.copy(variant = "SELECT")))
        assertEquals(LoungeMatchStatus.CONDITIONAL, status(place = restricted))
        assertEquals(LoungeMatchStatus.EXCLUDED, status(place = restricted, access = card.copy(variant = "OTHER")))
        assertEquals(LoungeMatchStatus.ELIGIBLE, status(place = restricted, access = card.copy(variant = "select")))
        assertEquals(LoungeMatchStatus.CONDITIONAL, status(place = lounge.copy(hoursLocal = "Hours vary")))
        assertEquals(LoungeMatchStatus.CONDITIONAL, status(time = null))
        assertEquals(LoungeMatchStatus.CLOSED, status(time = "22:00"))
        assertEquals(LoungeMatchStatus.ELIGIBLE, status())
        assertNull(LoungeMatcher.match(listOf(lounge), listOf(card), "t1", FlightBorderZone.NON_SCHENGEN, d2027, "10:00").single().estimatedCostAmount)
    }

    @Test
    fun loungeOvernightHoursAndExpiredCardAndExhaustedVisits() {
        val lounges = listOf(
            LoungeProfileDto(
                branchId = "overnight-1",
                terminal = "t1",
                zone = "AIRSIDE",
                borderZone = "MIXED",
                name = "Night Lounge",
                hoursLocal = "20:00-02:00",
                programs = listOf(LoungeProgramRefDto("LOUNGE_KEY", sourceUrl = "https://example.org", evidenceId = "ev-1")),
            )
        )
        val expiredCard = listOf(UserLoungeAccessDto(id = "c1", program = "LOUNGE_KEY", alias = "Expired", validTo = "2026-12-31"))
        val exhaustedCard = listOf(UserLoungeAccessDto(id = "c2", program = "LOUNGE_KEY", alias = "Zero", visitsLimit = 2, visitsUsed = 2))
        val validCard = listOf(UserLoungeAccessDto(id = "c3", program = "LOUNGE_KEY", alias = "Valid", visitsLimit = 4, visitsUsed = 1))

        assertEquals(LoungeMatchStatus.CLOSED, LoungeMatcher.match(lounges, validCard, "t1", FlightBorderZone.SCHENGEN, d2027, "15:00").single().status)
        assertEquals(LoungeMatchStatus.ELIGIBLE, LoungeMatcher.match(lounges, validCard, "t1", FlightBorderZone.SCHENGEN, d2027, "01:30").single().status)
        assertEquals(LoungeMatchStatus.NO_ACCESS_CONFIGURED, LoungeMatcher.match(lounges, expiredCard, "t1", FlightBorderZone.SCHENGEN, d2027, "22:00").single().status)
        assertEquals("NO_VISITS_LEFT", LoungeMatcher.match(lounges, exhaustedCard, "t1", FlightBorderZone.SCHENGEN, d2027, "22:00").single().reasonCode)
    }

    @Test
    fun terminalTransferAsymmetryAndClosedRoute() {
        val active = listOf(
            TerminalTransferDto(fromTerminal = "t2", toTerminal = "t1", scenario = "PRE_CHECKIN", minMinutes = 8, maxMinutes = 12, status = "ACTIVE"),
            TerminalTransferDto(fromTerminal = "t3", toTerminal = "t1", scenario = "PRE_CHECKIN", minMinutes = 15, maxMinutes = 25, status = "ACTIVE"),
        )
        val summary = TerminalTransferResolver.computeToTarget(active, listOf("t1", "t2", "t3"), "t1")
        assertEquals(25, summary.maxOtherTerminalMinutes)
        assertTrue(summary.unavailableOrigins.isEmpty())

        // Closing T3 -> T1 must NOT report 12 min as valid from all terminals.
        val withClosure = listOf(
            active[0],
            active[1].copy(status = "CLOSED"),
        )
        val closedSummary = TerminalTransferResolver.computeToTarget(withClosure, listOf("t1", "t2", "t3"), "t1")
        assertNull(closedSummary.maxOtherTerminalMinutes)
        assertEquals(listOf("t3"), closedSummary.unavailableOrigins)
        assertEquals("transfer.warning.unavailable", closedSummary.alertTextKey)
    }

    @Test
    fun typicalRideAndWaitCannotInventWorstCaseTerminalTransfer() {
        // Actual BCN source gives a 14-minute ride and up-to-10-minute shuttle frequency.
        // Baggage, walking and security may make the total much longer.
        val route = TerminalTransferDto(fromTerminal = "t2", toTerminal = "t1", scenario = "PRE_CHECKIN",
            typicalMinutes = 14, maxWaitMinutes = 10, frequencyDayMin = 7, frequencyNightMin = 10, status = "ACTIVE")
        val unavailable = TerminalTransferResolver.computeToTarget(listOf(route), listOf("t1", "t2"), "t1")
        assertNull(unavailable.maxOtherTerminalMinutes)
        assertEquals(listOf("t2"), unavailable.unavailableOrigins)
        assertEquals("transfer.warning.unavailable", unavailable.alertTextKey)
        val verified = TerminalTransferResolver.computeToTarget(listOf(route.copy(maxMinutes = 50)), listOf("t1", "t2"), "t1")
        assertEquals(50, verified.maxOtherTerminalMinutes)
    }

    @Test
    fun baggage100ReportFixtureAndPrivacyGate() {
        val reports = buildList {
            repeat(15) { add(RawBaggageReport("u$it", "d${it % 12}", "2027-01-0${(it % 6) + 1}", TriStateCheck.YES, TriStateCheck.YES)) }
            repeat(45) { i -> val idx = i + 15; add(RawBaggageReport("u$idx", "d${idx % 12}", "2027-01-0${(idx % 6) + 1}", TriStateCheck.YES, TriStateCheck.NO)) }
            repeat(5) { i -> val idx = i + 60; add(RawBaggageReport("u$idx", "d${idx % 12}", "2027-01-0${(idx % 6) + 1}", TriStateCheck.NO, TriStateCheck.YES)) }
            repeat(25) { i -> val idx = i + 65; add(RawBaggageReport("u$idx", "d${idx % 12}", "2027-01-0${(idx % 6) + 1}", TriStateCheck.NO, TriStateCheck.NO)) }
            repeat(10) { i -> val idx = i + 90; add(RawBaggageReport("u$idx", "d${idx % 12}", "2027-01-0${(idx % 6) + 1}", TriStateCheck.UNKNOWN, TriStateCheck.NO)) }
        }
        val agg = BaggageStatsCalculator.aggregate("KRK", "FR", 90, reports)
        assertTrue(agg.publishable)
        assertEquals(60, agg.dimensionYes)
        assertEquals(30, agg.dimensionNo)
        assertEquals(10, agg.dimensionUnknown)
        assertTrue(abs((agg.dimensionRate ?: 0.0) - (60.0 / 90.0)) < 1e-6)
        assertEquals("FREQUENT", agg.dimensionLabel)

        assertEquals(20, agg.weightYes)
        assertEquals(80, agg.weightNo)
        assertEquals(0, agg.weightUnknown)
        assertTrue(abs((agg.weightRate ?: 0.0) - 0.20) < 1e-6)
        assertEquals("REPORTED", agg.weightLabel)
        assertEquals(15, agg.matrixBoth)
        assertEquals(45, agg.matrixDimensionOnly)
        assertEquals(5, agg.matrixWeightOnly)
        assertEquals(25, agg.matrixNeither)

        // Fewer than 5 unique persons suppresses exact counts.
        val tiny = BaggageStatsCalculator.aggregate("KRK", "FR", 90, reports.take(4))
        assertFalse(tiny.publishable)
        assertNull(tiny.uniquePersons)
        assertNull(tiny.uniqueDepartures)
        assertNull(tiny.uniqueDays)
        assertNull(tiny.dimensionYes)
        assertNull(tiny.dimensionRate)

        // Single-departure avalanche (>25% of reports) prevents FREQUENT label.
        val avalanche = (1..35).map { RawBaggageReport("a$it", "same-flight", "2027-01-0${(it % 6) + 1}", TriStateCheck.YES, TriStateCheck.NO) }
        val avAgg = BaggageStatsCalculator.aggregate("KRK", "FR", 90, avalanche)
        assertEquals("REPORTED", avAgg.dimensionLabel)
    }

    @Test
    fun baggageMetricAndJointMatrixSuppressSmallSeparateCohorts() {
        val reports = (1..5).map { i ->
            RawBaggageReport("u$i", "dep$i", "2027-01-01",
                if (i == 1) TriStateCheck.YES else TriStateCheck.UNKNOWN, TriStateCheck.NO)
        } + (1..8).map { i -> RawBaggageReport("u1", "extra$i", "2027-01-02", TriStateCheck.YES, TriStateCheck.NO) }
        val aggregate = BaggageStatsCalculator.aggregate("TST", "XX", 90, reports)
        assertTrue(aggregate.publishable)
        assertEquals(5, aggregate.uniquePersons)
        // Nine measurements by one traveller cannot satisfy the distinct-person gate.
        assertNull(aggregate.dimensionYes)
        assertNull(aggregate.dimensionNo)
        assertNull(aggregate.dimensionUnknown)
        assertNull(aggregate.dimensionRate)
        assertNull(aggregate.dimensionWilsonLow)
        assertEquals("INSUFFICIENT_DATA", aggregate.dimensionLabel)
        assertEquals(0.0, aggregate.weightRate)
        assertNotNull(aggregate.weightNo)
        assertNull(aggregate.matrixBoth)
        assertNull(aggregate.matrixDimensionOnly)
        assertNull(aggregate.matrixWeightOnly)
        assertNull(aggregate.matrixNeither)
    }

    @Test
    fun mxpWifiUsabilityAndSpeedtestUrlParser() {
        val eval = WifiUsabilityEvaluator.evaluate(
            downloadMbps = 16.5,
            uploadMbps = 17.3,
            pingIdleMs = 18.0,
            latencyDownMs = 329.0,
            latencyUpMs = 1002.0,
            jitterMs = 15.0,
            packetLossPct = null,
        )
        assertEquals(WifiUsabilityRating.GOOD, eval.web)
        assertEquals(WifiUsabilityRating.GOOD, eval.streamingHd)
        assertEquals(WifiUsabilityRating.LIMITED, eval.streaming4k)
        assertEquals(WifiUsabilityRating.GOOD, eval.gamingIdle)
        assertEquals(WifiUsabilityRating.POOR, eval.gamingUnderLoad)
        assertTrue(eval.loadLatencyWarning)
        assertTrue(eval.packetLossMissing)
        assertNotNull(eval.estimatedUpload1GbMinutes)

        // Real Speedtest result IDs exceed 32-bit Int; parser must preserve exact String.
        val parsed = SpeedtestUrlParser.parseFromSharedText(
            "Check out my Speedtest result: https://www.speedtest.net/my-result/a/11987654321098765432 thanks!"
        )
        assertEquals(1, parsed.size)
        assertEquals("11987654321098765432", parsed[0].resultId)
        assertEquals("https://www.speedtest.net/result/a/11987654321098765432", parsed[0].canonicalUrl)
    }

    @Test
    fun nextFlightSelectorAndPendingCorrectionAndExpiredOffer() {
        val now = Instant.parse("2027-01-01T10:00:00Z")
        val cancelled = FlightContext("f1", "MXP", "ALC", "IT", "ES", "U2", Instant.parse("2027-01-01T11:00:00Z"), isCancelled = true)
        val delayed = FlightContext("f2", "MXP", "ALC", "IT", "ES", "U2", Instant.parse("2027-01-01T09:30:00Z"), estimatedDepartureUtc = Instant.parse("2027-01-01T12:00:00Z"), departureTerminal = "t1")
        val later = FlightContext("f3", "MXP", "LHR", "IT", "GB", "BA", Instant.parse("2027-01-01T14:00:00Z"), departureTerminal = "t1")
        val next = NextFlightSelector.selectNext(listOf(cancelled, later, delayed, delayed), now)
        assertEquals("f2", next?.segmentId)

        val pending = delayed.copy(pendingCorrection = true)
        assertEquals("PENDING_CORRECTION", AirportBriefingResolver.decide(pending, null, now).reasonCode)

        // DST boundary check: Europe/Warsaw 2027-03-28 spring-forward instant stays deterministic in UTC.
        val dstFlight = delayed.copy(scheduledDepartureUtc = Instant.parse("2027-03-28T01:30:00Z"), estimatedDepartureUtc = null, departureTimeZone = TimeZone.of("Europe/Warsaw"))
        assertEquals(BriefingPhase.UNDER_4H, AirportBriefingResolver.decide(dstFlight, null, Instant.parse("2027-03-27T22:30:00Z")).phase)
        assertEquals(BriefingPhase.AT_AIRPORT, AirportBriefingResolver.decide(dstFlight, null, Instant.parse("2027-03-27T23:30:00Z")).phase)

        // Expired offer & two levels at same gate
        val briefing = AirportBriefingDto(
            airportId = "14337afc-cfad-38b9-a3c0-7682d3ec111a",
            iata = "MXP",
            places = listOf(
                BriefingPlaceDto("p-arr", terminal = "t1", gateOrLandmark = "Gate 209 L5", flow = "ARRIVALS", securitySide = "AIRSIDE"),
                BriefingPlaceDto("p-dep", terminal = "t1", gateOrLandmark = "Gate 209 L6", flow = "DEPARTURES", securitySide = "AIRSIDE"),
            ),
            services = listOf(
                BriefingServiceDto("svc-arr", "p-arr", "WATER_REFILL"),
                BriefingServiceDto("svc-dep", "p-dep", "WATER_REFILL"),
            ),
            offers = listOf(
                BriefingOfferDto("off-expired", serviceId = "svc-arr", amount = "10.00", currency = "EUR", validTo = "2026-12-31"),
            ),
        )
        val sel = AirportBriefingResolver.selectForContext(briefing, BriefingContextKind.CITY_ARRIVAL, "t1", d2027)
        assertTrue("svc-arr" in sel.includedIds)
        assertFalse("svc-dep" in sel.includedIds)
        assertTrue("off-expired" in sel.excludedIds)
    }
}
