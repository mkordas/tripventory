package io.tripventory.compose.explore

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.tripventory.compose.explore.map.atlasPaletteFor
import io.tripventory.compose.explore.map.localGridStep
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ExplorePhoneLayoutTest {
    private val viewport = IntSize(366, 504)

    private fun height(window: Float, list: Boolean = true, dense: Boolean = true, tools: Boolean = false, solar: Boolean = false) =
        phoneMapHeight(window, listOpen = list, denseRows = dense, largeText = false, toolsOpen = tools, solarCard = solar)

    @Test
    fun `phone map leaves room for ten rows and takes the screen while the list peeks`() {
        assertEquals(156.dp, height(844f))
        assertEquals(172.dp, height(860f), "Keep ten rows above bottom navigation")
        assertEquals(150.dp, height(640f), "A small phone keeps a usable map")
        assertEquals(340.dp, height(1200f))
        assertEquals(608.dp, height(844f, list = false))
        assertEquals(404.dp, height(640f, list = false))
        assertEquals(152.dp, height(844f, tools = true))
    }

    @Test
    fun `sunrise card takes its height from the map and leaves the sheet in place`() {
        val plain = height(844f, list = false)
        assertEquals(plain, height(844f, list = false, solar = true) + SOLAR_CARD_HEIGHT + 2.dp)
        assertEquals(150.dp, height(640f, solar = true))
    }

    @Test
    fun `wide panel turns extra width into more list columns and a larger map`() {
        assertEquals(listOf(1, 2, 2, 3, 4), listOf(840, 1040, 1340, 1820, 2460).map { exploreListColumns(it.dp) })
        assertEquals(520.dp, exploreListWidth(1040.dp, 2))
        assertEquals(1240.dp, exploreListWidth(2560.dp, 4))
        assertEquals(320.dp, exploreListWidth(840.dp, 1))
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
    fun `land stays neutral and the close up grid keeps its distance`() {
        val palette = atlasPaletteFor(darkTheme = true)
        assertTrue(palette.land.blue > palette.land.green, "Land must not turn green")
        assertTrue(localGridStep(262_144.0, 72.0)!! / 360.0 * 262_144.0 >= 72.0)
        assertNull(localGridStep(256.0, 72.0))
    }
}
