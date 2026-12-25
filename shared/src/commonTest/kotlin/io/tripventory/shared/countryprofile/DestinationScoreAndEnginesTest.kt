package io.tripventory.shared.countryprofile

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DestinationScoreAndEnginesTest {
    @Test
    fun `destination score matches exact calibration assertions`() {
        // 9.8 / 9.5 / 9 / 8 -> raw 9.41
        val s1 = DestinationScoreEngine.compute(DestinationScoreEngine.ScoreInput(9.8, 9.5, 9.0, 8.0))
        assertTrue(abs((s1.rawTotal ?: 0.0) - 9.41) < 0.0001)
        assertTrue(abs((s1.total ?: 0.0) - 9.41) < 0.0001)
        assertFalse(s1.singleIconFloorApplied)

        // 9.9 / 9.6 / 2 / 1 -> raw 7.735, floor 8.9
        val s2 = DestinationScoreEngine.compute(DestinationScoreEngine.ScoreInput(9.9, 9.6, 2.0, 1.0))
        assertTrue(abs((s2.rawTotal ?: 0.0) - 7.735) < 0.0001)
        assertTrue(abs((s2.total ?: 0.0) - 8.9) < 0.0001)
        assertTrue(s2.singleIconFloorApplied)

        // 4 / 2 / 1 / 1 -> raw 2.65
        val s3 = DestinationScoreEngine.compute(DestinationScoreEngine.ScoreInput(4.0, 2.0, 1.0, 1.0))
        assertTrue(abs((s3.rawTotal ?: 0.0) - 2.65) < 0.0001)
        assertFalse(s3.singleIconFloorApplied)

        // Unknown component -> UNKNOWN state
        val s4 = DestinationScoreEngine.compute(DestinationScoreEngine.ScoreInput(9.0, null, 5.0, 4.0))
        assertNull(s4.total)
        assertEquals(FactState.UNKNOWN, s4.state)
    }

    @Test
    fun `threshold counts are monotonic and ignore nulls`() {
        val (c95, c90, c85) = DestinationScoreEngine.thresholdCounts(listOf(9.8, 9.5, 9.49, 9.0, 8.5, 8.49, null))
        assertEquals(2, c95)
        assertEquals(4, c90)
        assertEquals(5, c85)
    }

    @Test
    fun `emergency contacts fail closed for legacy cache and invalid or expired provenance`() {
        val valid = EmergencyNumbersDto(
            general = "112", provenance = FactProvenance("Official", sourceUrl = "https://example.org/emergency",
                reviewedAt = "2026-12-24"), reviewDue = "2027-12-24",
        )
        assertEquals("112", CountryEssentialsEvaluators.emergencyNumbers(valid, "2026-12-24").general)
        for (invalid in listOf(valid.copy(reviewDue = null), valid.copy(reviewDue = "2026-01-01"),
            valid.copy(provenance = FactProvenance("Legacy")), valid.copy(provenance = null))) {
            assertNull(CountryEssentialsEvaluators.emergencyNumbers(invalid, "2026-12-24").general)
        }
        assertNull(CountryEssentialsEvaluators.emergencyNumbers(valid, "invalid").general)
        assertNull(CountryEssentialsEvaluators.emergencyNumbers(valid, "2026-12-23").general)
    }

    @Test
    fun `essentials evaluators enforce safety rules`() {
        // Water expiry & warning override
        val expiredWater = TapWaterInfoDto(TapWaterVerdict.SAFE_TO_DRINK, validUntil = "2026-01-01")
        assertEquals(TapWaterVerdict.CHECK_LOCAL_NOTICE, CountryEssentialsEvaluators.evaluateTapWater(expiredWater, "2026-12-24"))

        val warnedWater = TapWaterInfoDto(TapWaterVerdict.SAFE_TO_DRINK, advisoryActive = true)
        assertEquals(TapWaterVerdict.CHECK_LOCAL_NOTICE, CountryEssentialsEvaluators.evaluateTapWater(warnedWater, "2026-12-24"))

        val unverifiedWater = TapWaterInfoDto(TapWaterVerdict.SAFE_TO_DRINK)
        assertEquals(TapWaterVerdict.CHECK_LOCAL_NOTICE, CountryEssentialsEvaluators.evaluateTapWater(unverifiedWater, "2026-12-24"))
        val verifiedWater = TapWaterInfoDto(TapWaterVerdict.SAFE_TO_DRINK, validUntil = "2027-01-23",
            provenance = FactProvenance("Official", sourceUrl = "https://example.org/source"))
        assertEquals(TapWaterVerdict.SAFE_TO_DRINK, CountryEssentialsEvaluators.evaluateTapWater(verifiedWater, "2026-12-24"))

        // Power compatibility: dual voltage vs fixed voltage vs unknown label
        val jpPower = PowerInfoDto(socketTypes = listOf("A", "B"), voltageMin = 100, voltageMax = 100, frequencyHz = 50,
            provenance = FactProvenance("Official", sourceUrl = "https://example.org/power"))
        assertEquals(PowerCompatibilityStatus.CHECK_DEVICE_LABEL,
            CountryEssentialsEvaluators.evaluatePower(jpPower, PlugProfileDto()).status)
        assertEquals(EntryOutcome.UNKNOWN, CountryEssentialsEvaluators.evaluateEntryRule(emptyList(), null, "2026-12-24").outcome)
        val dualRes = CountryEssentialsEvaluators.evaluatePower(jpPower, PlugProfileDto(listOf("C", "E"), DeviceVoltageCapability.DUAL_VOLTAGE_100_240, supports50Hz = true, supports60Hz = true))
        assertEquals(PowerCompatibilityStatus.ADAPTER_SUFFICIENT, dualRes.status)
        assertTrue(dualRes.needsAdapter)
        assertFalse(dualRes.needsVoltageConverter)

        val mixedSockets = jpPower.copy(socketTypes = listOf("G", "C", "D", "K"), voltageMin = 220, voltageMax = 220)
        val mixedSocketResult = CountryEssentialsEvaluators.evaluatePower(mixedSockets,
            PlugProfileDto(listOf("C", "E"), DeviceVoltageCapability.DUAL_VOLTAGE_100_240, supports50Hz = true, supports60Hz = true))
        assertEquals(PowerCompatibilityStatus.ADAPTER_MAY_BE_NEEDED, mixedSocketResult.status)
        assertTrue(mixedSocketResult.mixedWarning)
        assertEquals(listOf("C", "K"), mixedSocketResult.compatibleSocketTypes)

        val fixedRes = CountryEssentialsEvaluators.evaluatePower(jpPower, PlugProfileDto(listOf("C", "E"), DeviceVoltageCapability.FIXED_220_240, supports50Hz = true, supports60Hz = true))
        assertEquals(PowerCompatibilityStatus.VOLTAGE_CONVERTER_REQUIRED, fixedRes.status)

        val unknownRes = CountryEssentialsEvaluators.evaluatePower(jpPower, PlugProfileDto(listOf("C"), DeviceVoltageCapability.UNKNOWN, supports50Hz = true, supports60Hz = true))
        assertEquals(PowerCompatibilityStatus.CHECK_DEVICE_LABEL, unknownRes.status)

        val dual = PlugProfileDto(listOf("A"), DeviceVoltageCapability.DUAL_VOLTAGE_100_240, supports50Hz = true, supports60Hz = true)
        assertEquals(PowerCompatibilityStatus.CHECK_DEVICE_LABEL, CountryEssentialsEvaluators.evaluatePower(jpPower.copy(provenance = null), dual).status)
        val mixed = jpPower.copy(voltageMin = 110, voltageMax = 220)
        assertEquals(PowerCompatibilityStatus.CHECK_DEVICE_LABEL, CountryEssentialsEvaluators.evaluatePower(mixed,
            PlugProfileDto(listOf("A"), DeviceVoltageCapability.FIXED_220_240, supports50Hz = true, supports60Hz = true)).status)
        assertEquals(PowerCompatibilityStatus.CHECK_DEVICE_LABEL, CountryEssentialsEvaluators.evaluatePower(jpPower.copy(frequencyHz = null), dual).status)
        // Entry docs: non-Polish passport clears PL verdict
        val rule = EntryRuleDto(citizenshipIso2 = "PL", outcome = EntryOutcome.PASSPORT_VISA_FREE, stayLimitDays = 90,
            reviewDue = "2027-01-23", provenance = FactProvenance("Official", sourceUrl = "https://example.org/entry",
            reviewedAt = "2026-12-24"))
        val rules = listOf(rule)
        assertEquals(EntryOutcome.PASSPORT_VISA_FREE, CountryEssentialsEvaluators.evaluateEntryRule(rules, "PL", "2026-12-24").outcome)
        assertEquals(EntryOutcome.UNSUPPORTED_CITIZENSHIP, CountryEssentialsEvaluators.evaluateEntryRule(rules, "US", "2026-12-24").outcome)

        for (invalid in listOf(
            rule.copy(provenance = null), rule.copy(reviewDue = null), rule.copy(reviewDue = "2026-12-23"),
            rule.copy(provenance = rule.provenance!!.copy(state = FactState.ESTIMATED)),
            rule.copy(provenance = rule.provenance!!.copy(sourceUrl = "https://odyseusz.gov.pl/BR")),
            rule.copy(provenance = rule.provenance!!.copy(reviewedAt = "2027-01-01")),
        )) {
            val result = CountryEssentialsEvaluators.evaluateEntryRule(listOf(invalid), "PL", "2026-12-24")
            assertEquals(EntryOutcome.UNKNOWN, result.outcome)
            assertNull(result.stayLimitDays)
            assertNull(result.passportAccepted)
        }
        // Affine temperature & gallon distinctions
        assertTrue(abs(CountryEssentialsEvaluators.fahrenheitToCelsius(68.0) - 20.0) < 0.01)
        assertTrue(CountryEssentialsEvaluators.imperialGallonToLiters(1.0) > CountryEssentialsEvaluators.usGallonToLiters(1.0))
    }

    @Test
    fun `atlas records engine uses competition ties 1 2 2 4 and excludes nulls`() {
        val ranks = CountryAtlasRecordsEngine.rankMetric(
            mapOf("A" to 100.0, "B" to 50.0, "C" to 50.0, "D" to 10.0, "E" to null)
        )
        assertEquals(4, ranks.size)
        assertEquals(1, ranks["A"]?.rank)
        assertEquals(2, ranks["B"]?.rank)
        assertEquals(2, ranks["C"]?.rank)
        assertEquals(4, ranks["D"]?.rank)
        assertEquals(1, ranks["D"]?.reverseRank)
        assertNull(ranks["E"])
    }

    @Test
    fun `context resolver ignores transits and cancelled trips`() {
        val ctx = CountryContextResolver.resolve(
            todayIso = "2026-12-24",
            visitedPreviously = true,
            trips = listOf(
                TripEvidenceSummary("t1", startDateIso = "2026-12-24", endDateIso = "2026-12-26", confirmed = true, isTransitOnly = true),
                TripEvidenceSummary("t2", startDateIso = "2026-12-24", endDateIso = "2026-12-26", confirmed = true, cancelled = true),
            ),
        )
        assertEquals(CountryProfileMode.PAST, ctx.mode)

        val upcoming = CountryContextResolver.resolve(
            todayIso = "2026-12-24",
            visitedPreviously = true,
            trips = listOf(
                TripEvidenceSummary("t3", startDateIso = "2027-01-10", endDateIso = "2027-01-15", confirmed = true),
            ),
        )
        assertEquals(CountryProfileMode.RETURNING_UPCOMING, upcoming.mode)
        assertEquals(6, upcoming.usableDays)
    }

    @Test
    fun `traveller settings never overwrite explicit currency`() {
        val base = TravellerSettingsDto().migrateLegacyCurrency("EUR")
        assertEquals("EUR", base.referenceCurrency)
        assertTrue(base.explicitCurrencyChosen)

        val afterHome = base.applyHomeCountrySuggestion("POL", "PLN", "Europe/Warsaw", listOf("C", "E"))
        assertEquals("EUR", afterHome.referenceCurrency)
        assertEquals("POL", afterHome.homeCountryKey)
    }
}
