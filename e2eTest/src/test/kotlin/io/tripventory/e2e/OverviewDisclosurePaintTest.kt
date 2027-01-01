package io.tripventory.e2e

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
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
        // Screenshot render 52898131192, head 176d56c: both actual
        // controls proved identical inclusive-rim geometry (40 luma).
        assertTrue(hasOverviewDisclosureOutline(crop("desktop-1174")))
        assertTrue(hasOverviewDisclosureOutline(crop("phone-1174")))
    }

    @Test
    @Tag("smoke")
    fun `last paint and click use actual Compose frame even if native mirror is stale`() {
        val target = OverviewDisclosureRect(20.0, 684.0, 350.0, 48.0)
        val list = OverviewDisclosureRect(0.0, 32.0, 390.0, 732.0)
        val clip = OverviewDisclosureRect(0.0, 40.0, 390.0, 716.0)
        val before = OverviewDisclosureWitness("#/overview", target, target, list, clip, true)
        // The logged actual rectangle is from the exact screenshot crop; the
        // stale mirror offset is synthetic, because that artifact lacks a trace.
        val current = before.copy(mirror = target.copy(y = 1869.0))
        assertEquals(target, revalidateOverviewDisclosure(before, current))
        assertEquals(target, revalidateOverviewDisclosure(before, current.copy(mirror = null)))
        assertNull(revalidateOverviewDisclosure(before, current.copy(actual = null)))
        assertNull(revalidateOverviewDisclosure(before, current.copy(actual = target.copy(y = 674.0))))
        assertNull(revalidateOverviewDisclosure(before, current.copy(clip = clip.copy(height = 690.0))))
        assertNull(revalidateOverviewDisclosure(before, current.copy(list = list.copy(y = 60.0))))
        assertNull(revalidateOverviewDisclosure(before, current.copy(enabled = false)))
        assertNull(revalidateOverviewDisclosure(before, current.copy(route = "#/explore")))
        val clipped = before.copy(actual = target.copy(y = 740.0))
        assertNull(revalidateOverviewDisclosure(clipped, clipped))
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
