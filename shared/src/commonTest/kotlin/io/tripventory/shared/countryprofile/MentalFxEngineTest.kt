package io.tripventory.shared.countryprofile

import kotlin.math.abs
import kotlin.math.pow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MentalFxEngineTest {
    @Test
    fun `synthetic acceptance fixtures from spec`() {
        // 0.25 -> divide by 4, 80 -> 20
        val r025 = MentalFxEngine.evaluate("THB", "PLN", 0.25, "2026-12-20", ageHours = 10)
        assertEquals(FxShortcutOp.DIVIDE, r025.op)
        assertEquals(4.0, r025.factor)
        assertEquals(80.0, r025.exampleLocal)
        assertEquals(20.0, r025.exampleHomeApprox)

        // 0.333333 -> divide by 3, 90 -> 30
        val r033 = MentalFxEngine.evaluate("JPY", "PLN", 0.333333, "2026-12-20", ageHours = 10)
        assertEquals(FxShortcutOp.DIVIDE, r033.op)
        assertEquals(3.0, r033.factor)
        assertEquals(90.0, r033.exampleLocal)
        assertEquals(30.0, r033.exampleHomeApprox)

        // 3.02 -> multiply by 3, 20 -> approx 60, exact 60.40
        val r302 = MentalFxEngine.evaluate("USD", "PLN", 3.02, "2026-12-20", ageHours = 10)
        assertEquals(FxShortcutOp.MULTIPLY, r302.op)
        assertEquals(3.0, r302.factor)
        assertEquals(20.0, r302.exampleLocal)
        assertEquals(60.0, r302.exampleHomeApprox)
        assertTrue(abs((r302.exampleHomeExact ?: 0.0) - 60.40) < 0.001)

        // 0.98 -> almost 1:1, 100 -> 98
        val r098 = MentalFxEngine.evaluate("RON", "PLN", 0.98, "2026-12-20", ageHours = 10)
        assertEquals(FxShortcutOp.ONE_TO_ONE, r098.op)
        assertTrue(r098.nearParityCue)
        assertTrue(r098.relativeError <= 0.05)

        // 0.70 and 1.30 -> NEVER 1:1 shortcut!
        val r070 = MentalFxEngine.evaluate("AAA", "PLN", 0.70, "2026-12-20", ageHours = 10)
        assertNotEquals(FxShortcutOp.ONE_TO_ONE, r070.op)
        assertTrue(r070.nearParityCue)
        assertTrue(r070.relativeError <= 0.05)

        val r130 = MentalFxEngine.evaluate("BBB", "PLN", 1.30, "2026-12-20", ageHours = 10)
        assertNotEquals(FxShortcutOp.ONE_TO_ONE, r130.op)
        assertTrue(r130.nearParityCue)
        assertTrue(r130.relativeError <= 0.05)

        // 0.00025 -> divide by 4000, 100000 -> 25
        val rTiny = MentalFxEngine.evaluate("VND", "PLN", 0.00025, "2026-12-20", ageHours = 10)
        assertEquals(FxShortcutOp.DIVIDE, rTiny.op)
        assertEquals(4000.0, rTiny.factor)
        assertEquals(100_000.0, rTiny.exampleLocal)
        assertEquals(25.0, rTiny.exampleHomeApprox)

        // 4.37 -> error within 5% or anchor <= 3%
        val r437 = MentalFxEngine.evaluate("EUR", "PLN", 4.37, "2026-12-20", ageHours = 10)
        assertTrue(r437.op != FxShortcutOp.NONE && r437.op != FxShortcutOp.ONE_TO_ONE)
        assertTrue(r437.relativeError <= 0.05)
    }

    @Test
    fun `same currency, invalid, dated, and suppressed states`() {
        val same = MentalFxEngine.evaluate("PLN", "pln", null)
        assertEquals(FxFreshness.SAME_CURRENCY, same.freshness)
        assertEquals(FxShortcutOp.SAME_CURRENCY, same.op)

        val bad = MentalFxEngine.evaluate("EUR", "PLN", Double.NaN)
        assertEquals(FxFreshness.UNAVAILABLE, bad.freshness)
        assertNull(bad.rate)

        val nonPos = MentalFxEngine.evaluate("EUR", "PLN", 0.0)
        assertEquals(FxFreshness.UNAVAILABLE, nonPos.freshness)

        val dated = MentalFxEngine.evaluate("EUR", "PLN", 4.30, "2026-12-19", ageHours = 80)
        assertEquals(FxFreshness.DATED, dated.freshness)
        assertNotEquals(FxShortcutOp.NONE, dated.op)

        val expired = MentalFxEngine.evaluate("EUR", "PLN", 4.30, "2026-12-10", ageHours = 200)
        assertEquals(FxFreshness.EXPIRED_SUPPRESSED, expired.freshness)
        assertEquals(FxShortcutOp.NONE, expired.op)
        assertNotNull(expired.rate)
    }

    @Test
    fun `cross rate rejects mismatched dates and localized amount parsing handles separators`() {
        assertNull(MentalFxEngine.crossRate(1.1, 4.3, "2026-12-20", "2026-12-19"))
        val r = MentalFxEngine.crossRate(2.0, 8.0, "2026-12-20", "2026-12-20")
        assertEquals(4.0, r)

        assertEquals(1234.5, MentalFxEngine.parseLocalizedAmount("1 234,50"))
        assertEquals(1234.5, MentalFxEngine.parseLocalizedAmount("1,234.50"))
        assertEquals(100000.0, MentalFxEngine.parseLocalizedAmount("100\u00A0000"))
        assertNull(MentalFxEngine.parseLocalizedAmount("abc"))
        assertEquals(1234.0, MentalFxEngine.parseLocalizedAmount("1.234", ','))
        assertEquals(1.234, MentalFxEngine.parseLocalizedAmount("1.234", '.'))
        assertEquals(1234.0, MentalFxEngine.parseLocalizedAmount("1,234", '.'))
        assertEquals(1.234, MentalFxEngine.parseLocalizedAmount("1,234", ','))
        assertNull(MentalFxEngine.parseLocalizedAmount("0,123", '.'))
        assertEquals(0.123, MentalFxEngine.parseLocalizedAmount("0,123", ','))
        assertEquals(0.123, MentalFxEngine.parseLocalizedAmount("0.123", '.'))
        assertNull(MentalFxEngine.parseLocalizedAmount("0.123", ','))
        assertNull(MentalFxEngine.parseLocalizedAmount("0 123", ','))
        assertEquals(1234567.0, MentalFxEngine.parseLocalizedAmount("1.234.567", ','))
        assertEquals(1234567.89, MentalFxEngine.parseLocalizedAmount("1.234.567,89", ','))
        assertEquals(1234567.89, MentalFxEngine.parseLocalizedAmount("1,234,567.89", '.'))
        assertEquals(1234.5, MentalFxEngine.parseLocalizedAmount("1 234,50", ','))
        assertNull(MentalFxEngine.parseLocalizedAmount("1.234"))
        for (malformed in listOf("1,23,4", "1.23.4", "1 23", "1,,234", "1 234 56", "1e10", "-5")) {
            assertNull(MentalFxEngine.parseLocalizedAmount(malformed, '.'))
            assertNull(MentalFxEngine.parseLocalizedAmount(malformed, ','))
        }
    }

    @Test
    fun `pocket instructions are in the direction of local spending and preserve the original rate`() {
        for ((currency, rate, divisor) in listOf(
            Triple("ISK", 0.032686, 30.0), Triple("BDT", 0.033165, 30.0),
            Triple("JPY", 0.025678, 40.0), Triple("THB", 1.0 / 3, 3.0),
        )) {
            val hint = MentalFxEngine.evaluate(currency, "PLN", rate)
            assertEquals(FxShortcutOp.DIVIDE, hint.op)
            assertEquals(divisor, hint.factor)
            assertEquals(rate, hint.rate)
        }
        assertEquals(9.81, MentalFxEngine.convert(300.0, 0.032686, "PLN"))
        assertNull(MentalFxEngine.convert(1e20, 1.0, "PLN"))
        assertNull(MentalFxEngine.convert(Double.MAX_VALUE, 1.0, "PLN"))
        assertEquals(300.0, MentalFxEngine.evaluate("PLN", "XYZ", 301.0).factor)
        assertEquals(4.5, MentalFxEngine.evaluate("EUR", "PLN", 4.4388).factor)
        assertEquals(FxShortcutOp.ANCHOR, MentalFxEngine.evaluate("AAA", "BBB", 1.30).op)
        assertEquals("USD", TravellerSettingsDto().migrateLegacyCurrency("USD").referenceCurrency)
        assertEquals("EUR", TravellerSettingsDto(referenceCurrency = "EUR", updatedAt = "saved")
            .migrateLegacyCurrency("USD").referenceCurrency)
    }

    @Test
    fun `rounded examples stay in bounds across currency scales`() {
        for (exponent in -8..8) for (step in 10..99) {
            val rate = step / 10.0 * 10.0.pow(exponent)
            val hint = MentalFxEngine.evaluate("AAA", "BBB", rate)
            val effective = checkNotNull(hint.exampleHomeApprox) / checkNotNull(hint.exampleLocal)
            assertTrue(abs(effective / rate - 1.0) <= 0.05000001)
            if (hint.op == FxShortcutOp.DIVIDE || hint.op == FxShortcutOp.MULTIPLY) {
                assertTrue(checkNotNull(hint.factor) > 1.0)
                assertEquals(rate < 1, hint.op == FxShortcutOp.DIVIDE)
            }
        }
    }
}
