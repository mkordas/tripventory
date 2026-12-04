package io.tripventory.compose

import io.tripventory.compose.map.WorldMapData
import kotlin.test.Test
import kotlin.test.assertEquals

class WorldMapDataTest {
    @Test
    fun `small disputed polygons win over their parent country on map taps`() {
        assertEquals("NORTHERN_CYPRUS", WorldMapData.countryAt(33.35, 35.25))
        assertEquals("KOSOVO", WorldMapData.countryAt(20.90, 42.60))
        assertEquals("SOMALILAND", WorldMapData.countryAt(46.20, 9.55))
    }
}
