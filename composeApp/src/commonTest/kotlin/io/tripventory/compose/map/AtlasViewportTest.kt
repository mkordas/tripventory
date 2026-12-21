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
    fun `a partially visible ring survives even when its center is offscreen`() {
        val viewport = atlasRenderViewport(200f, 100f, 2f, 20f, -20f, atlasTerritoryStrokeMargin(1.35f, 1f))
        // The unexpanded viewport ends at (140, 85). Only a corner of this ring's bounds is visible.
        val ringBounds = Rect(139f, 84f, 150f, 95f)
        assertFalse(viewport.contains(ringBounds.center))
        assertTrue(viewport.overlaps(ringBounds))
    }

    @Test
    fun `stroke margin keeps a ring at the viewport edge but rejects distant rings`() {
        val zoom = 2f
        val oldViewport = atlasRenderViewport(200f, 100f, zoom, 0f, 0f, 2f)
        val viewport = atlasRenderViewport(200f, 100f, zoom, 0f, 0f, atlasTerritoryStrokeMargin(1.35f, 1f))
        // The unexpanded left edge is x=50. At 2x, this apex is 2.3 px outside it:
        // a 30-degree miter extends 0.675 / sin(15 degrees) = 2.61 px.
        val nearRing = Rect(43f, 40f, 48.85f, 60f)
        assertFalse(oldViewport.overlaps(nearRing))
        assertTrue(viewport.overlaps(nearRing))
        assertFalse(viewport.overlaps(Rect(0f, 40f, 48f, 60f)))
    }
}
