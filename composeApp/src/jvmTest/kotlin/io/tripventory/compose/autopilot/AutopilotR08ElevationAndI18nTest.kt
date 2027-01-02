package io.tripventory.compose.autopilot

import io.tripventory.shared.autopilot.AutopilotSample
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * R08 unit tests verifying honest altitude-driven 3D elevation projection vs flat control vs missing-altitude 2D fallback.
 */
class AutopilotR08ElevationAndI18nTest {
    private fun sp(seq: Long, alt: Double?) =
        AutopilotSample("s$seq", "t", "a", seq, seq * 1000L, "UTC", "2026-07-10", 45.76, 10.81, 5.0, altitudeMeters = alt)

    @Test
    fun mountainAscentRendersRealReliefWhileFlatAndMissingFallBackTo2D() {
        val mountain = listOf(sp(0, 65.0), sp(1, 800.0), sp(2, 1760.0))
        val stMtn = AutopilotMapElevationProjection.analyze(mountain, requested3D = true)
        assertTrue(stMtn.hasRealElevation)
        assertTrue(stMtn.effective3D)
        assertEquals(1695.0, stMtn.reliefMeters)
        val pLow = AutopilotMapElevationProjection.projectPoint(0f, 0f, 65.0, 1000f, 500f, 500f, stMtn)
        val pHigh = AutopilotMapElevationProjection.projectPoint(0f, 0f, 1760.0, 1000f, 500f, 500f, stMtn)
        assertTrue(pHigh.y < pLow.y, "Higher elevation sample must project higher on screen than valley sample")

        // Flat control area -> honest 2D fallback (zero fake relief).
        val flat = listOf(sp(0, 12.0), sp(1, 12.3), sp(2, 12.2))
        val stFlat = AutopilotMapElevationProjection.analyze(flat, requested3D = true)
        assertFalse(stFlat.hasRealElevation)
        assertFalse(stFlat.effective3D)

        // Missing altitude data -> honest 2D fallback.
        val noAlt = listOf(sp(0, null), sp(1, null))
        val stNoAlt = AutopilotMapElevationProjection.analyze(noAlt, requested3D = true)
        assertFalse(stNoAlt.hasRealElevation)
        assertFalse(stNoAlt.effective3D)

        // Small 15m ferry drift must lift far less than a 1695m Alpine climb.
        val gentle = listOf(sp(0, 65.0), sp(1, 80.0))
        val stGentle = AutopilotMapElevationProjection.analyze(gentle, requested3D = true)
        assertTrue(stGentle.effective3D)
        val gLow = AutopilotMapElevationProjection.projectPoint(0f, 0f, 65.0, 1000f, 500f, 500f, stGentle)
        val gHigh = AutopilotMapElevationProjection.projectPoint(0f, 0f, 80.0, 1000f, 500f, 500f, stGentle)
        val gentleLift = gLow.y - gHigh.y
        val mtnLift = pLow.y - pHigh.y
        assertTrue(gentleLift < mtnLift * 0.25f, "15m relief lift ($gentleLift px) must stay modest vs Alpine lift ($mtnLift px)")
    }

    @Test
    fun humanizeLabelsAvoidRawUppercaseEnums() {
        assertEquals("Ferry", humanizeAutopilotMode(io.tripventory.shared.autopilot.AutopilotMode.FERRY))
        assertEquals("Cable Car", humanizeAutopilotMode(io.tripventory.shared.autopilot.AutopilotMode.CABLE_CAR))
        assertEquals("Observed", humanizeEnumToken("OBSERVED"))
        assertEquals("Unknown", humanizeEnumToken("  "))
    }
}
