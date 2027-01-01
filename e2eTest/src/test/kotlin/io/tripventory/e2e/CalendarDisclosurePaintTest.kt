package io.tripventory.e2e

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.awt.image.BufferedImage
import javax.imageio.ImageIO

/** Desktop disclosure row: primary calendar icon, label ink and far-right chevron.
 * The exact synthetic CI failure frame shows this row fully painted while its old per-node
 * geometry checks timed out. An adjacent text-only disclosure or the map is not this target. */
internal fun hasPaintedCalendarDisclosure(image: BufferedImage): Boolean {
    if (image.width < 300 || image.height !in 40..56) return false
    fun count(xFrom: Int, xUntil: Int, predicate: (Int, Int, Int) -> Boolean): Int {
        var n = 0
        for (x in xFrom until xUntil) for (y in 8 until image.height - 8) {
            val rgb = image.getRGB(x, y)
            if (predicate(rgb shr 16 and 255, rgb shr 8 and 255, rgb and 255)) n++
        }
        return n
    }
    val calendar = count(8, 32) { r, g, b -> r >= 60 && b > r + 40 && g > r + 10 }
    val label = count(36, 160) { r, g, b -> minOf(r, g, b) > 150 }
    val chevron = count(image.width - 40, image.width) { r, g, b -> minOf(r, g, b) > 100 }
    return calendar >= 40 && label >= 60 && chevron >= 5
}

class CalendarDisclosurePaintTest {
    private fun crop(name: String): BufferedImage =
        requireNotNull(javaClass.getResourceAsStream("/calendar-disclosure/$name.png")).use { ImageIO.read(it) }

    @Test
    @Tag("smoke")
    fun `exact painted calendar row is distinguished from adjacent disclosure and map`() {
        // Explore run 53203450403, tested merge 760685d, synthetic fixture browser.
        assertTrue(hasPaintedCalendarDisclosure(crop("calendar")))
        assertFalse(hasPaintedCalendarDisclosure(crop("other-disclosure")))
        assertFalse(hasPaintedCalendarDisclosure(crop("map")))
        val obscured = crop("calendar")
        obscured.createGraphics().let { g ->
            try {
                g.color = java.awt.Color(16, 21, 34)
                g.fillRect(0, 0, 35, obscured.height)
            } finally { g.dispose() }
        }
        assertFalse(hasPaintedCalendarDisclosure(obscured))
    }
}
