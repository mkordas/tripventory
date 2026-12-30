package io.tripventory.compose.explore

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.tripventory.compose.explore.map.atlasPaletteFor
import io.tripventory.compose.explore.map.localGridStep
import io.tripventory.compose.explore.map.visitedLandAt
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ExplorePhoneLayoutTest {
    private val viewport = IntSize(366, 504)

    @Test
    fun `sunrise card takes its height from the map and leaves the sheet in place`() {
        val plain = phoneMapHeight(filtersOpen = false, unescoBar = false, solarCard = false)
        val solar = phoneMapHeight(filtersOpen = false, unescoBar = false, solarCard = true)
        assertEquals(plain, solar + SOLAR_CARD_HEIGHT + 8.dp)
    }

    @Test
    fun `camera moves only when the card would hide the chosen marker`() {
        assertEquals(0f, previewCameraShift(Offset(180f, 200f), viewport, 54f, 320f, 28f))
        val shift = previewCameraShift(Offset(180f, 460f), viewport, 54f, 320f, 28f)
        assertEquals(187f, 460f + shift, "A covered marker lands midway between the controls and the card")
        assertEquals(0f, previewCameraShift(Offset(180f, 900f), viewport, 54f, 320f, 28f), "Off-screen places are not chased")
    }

    @Test
    fun `solar times use the local zone and real progress`() {
        val sunset = kotlin.time.Instant.parse("2026-12-30T15:42:00Z").toEpochMilliseconds()
        assertEquals("16:42", solarClock(sunset, TimeZone.of("UTC+01:00")))
        assertEquals("15:42", solarClock(sunset, TimeZone.UTC))
        assertEquals(0.25f, solarProgress(0L, 25L, 100L))
        assertNull(solarProgress(null, 25L, 100L))
    }

    @Test
    fun `visited land is not green and settles down close up`() {
        val palette = atlasPaletteFor(darkTheme = true)
        assertTrue(palette.visitedLand.blue > palette.visitedLand.green)
        assertEquals(palette.visitedLand, visitedLandAt(palette, 3.0))
        val near = visitedLandAt(palette, 11.0)
        assertNotEquals(palette.visitedLand, near)
        assertNotEquals(palette.unvisitedLand, near)
        assertTrue(localGridStep(262_144.0, 72.0)!! / 360.0 * 262_144.0 >= 72.0)
        assertNull(localGridStep(256.0, 72.0))
    }
}
