package io.tripventory.compose

import io.tripventory.compose.map.WorldMapData
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class WorldMapDataTest {
    @Test
    fun `binary world map resource decodes all bundled country rings`() {
        assertEquals(288, WorldMapData.rings.size)
        assertEquals(177, WorldMapData.selectableKeys.size)
        assertTrue("POL" in WorldMapData.selectableKeys)
        assertTrue("NORTHERN_CYPRUS" in WorldMapData.selectableKeys)
        assertTrue("KOSOVO" in WorldMapData.selectableKeys)
        assertTrue("SOMALILAND" in WorldMapData.selectableKeys)
    }

    @Test
    fun `small disputed polygons win over their parent country on map taps`() {
        assertEquals("NORTHERN_CYPRUS", WorldMapData.countryAt(33.35, 35.25))
        assertEquals("KOSOVO", WorldMapData.countryAt(20.90, 42.60))
        assertEquals("SOMALILAND", WorldMapData.countryAt(46.20, 9.55))
    }

    @Test
    fun `binary decoder rejects invalid header or truncated payloads`() {
        assertFailsWith<IllegalArgumentException> {
            WorldMapData.decodeBinary(byteArrayOf(0, 1, 2, 3, 0, 0))
        }
        assertFailsWith<IllegalArgumentException> {
            WorldMapData.decodeBinary("TVM1".encodeToByteArray())
        }
    }
}
