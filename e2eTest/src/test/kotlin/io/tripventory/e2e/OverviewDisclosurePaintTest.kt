package io.tripventory.e2e

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.awt.Color
import java.awt.image.BufferedImage
import javax.imageio.ImageIO

/** Exact synthetic CI paint crops, before the physical disclosure click. */
class OverviewDisclosurePaintTest {
    private fun crop(name: String): BufferedImage =
        requireNotNull(javaClass.getResourceAsStream("/overview-disclosure/$name.png")).use { ImageIO.read(it) }

    private fun BufferedImage.cover(x: Int, y: Int, width: Int, height: Int) {
        val graphics = createGraphics()
        try {
            graphics.color = Color(16, 21, 34)
            graphics.fillRect(x, y, width, height)
        } finally {
            graphics.dispose()
        }
    }

    @Test
    @Tag("smoke")
    fun `real desktop and phone disclosure rims sit at the inclusive inset boundary`() {
        // Chromium Explore run 52850480274, synthetic merge 0dce06e:
        // the 48px action region wraps a 40px painted outline, at row 4 and 43.
        assertTrue(hasOverviewDisclosureOutline(crop("desktop")))
        assertTrue(hasOverviewDisclosureOutline(crop("phone")))
    }

    @Test
    @Tag("smoke")
    fun `flat clipped or obscured controls cannot satisfy both outline witnesses`() {
        val flat = crop("desktop").apply { cover(0, 0, width, height) }
        assertFalse(hasOverviewDisclosureOutline(flat))
        val missingTop = crop("phone").apply { cover(0, 0, width, 8) }
        assertFalse(hasOverviewDisclosureOutline(missingTop))
        val missingBottom = crop("phone").apply { cover(0, height - 8, width, 8) }
        assertFalse(hasOverviewDisclosureOutline(missingBottom))
        // Obscuring over 15% of the central measured span fails the unchanged
        // 85% continuous-rim coverage requirement, even though a rim remains.
        val partial = crop("desktop").apply { cover(width / 3, 0, width / 3, height) }
        assertFalse(hasOverviewDisclosureOutline(partial))
    }
}
