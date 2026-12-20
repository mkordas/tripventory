package io.tripventory.compose.map

import androidx.compose.ui.geometry.Rect
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AtlasViewportTest {
    @Test
    fun `missing territory metadata does not match an empty selection`() {
        assertFalse(isAtlasTerritorySelected(null, null))
        assertFalse(isAtlasTerritorySelected(null, "poland"))
        assertFalse(isAtlasTerritorySelected("poland", null))
        assertTrue(isAtlasTerritorySelected("poland", "poland"))
    }

    @Test
    fun `zoom and pan invert the canvas transform`() {
        assertEquals(Rect(40f, 35f, 140f, 85f), atlasRenderViewport(200f, 100f, 2f, 20f, -20f, 0f))
    }

    @Test
    fun `stroke margin keeps a ring at the viewport edge but rejects distant rings`() {
        val viewport = atlasRenderViewport(200f, 100f, 2f, 0f, 0f, 2f)
        assertTrue(viewport.overlaps(Rect(48f, 40f, 49.5f, 60f)))
        assertFalse(viewport.overlaps(Rect(0f, 40f, 48f, 60f)))
    }
}
