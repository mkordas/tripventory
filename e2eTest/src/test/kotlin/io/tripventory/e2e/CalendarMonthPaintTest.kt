package io.tripventory.e2e

import java.awt.Color
import java.awt.image.BufferedImage
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class CalendarMonthPaintTest {
    @Test @Tag("smoke")
    fun `real month tile admits the click and rejects chart clipping displaced by forty pixels`() {
        for (color in listOf(0x1C2535, 0x333F5D, 0x262D3A)) {
            val tile = BufferedImage(77, 72, BufferedImage.TYPE_INT_RGB)
            tile.createGraphics().let { g ->
                try {
                    g.color = Color(color); g.fillRect(0, 0, 77, 72)
                    g.color = Color(0x48B591); g.fillRect(34, 7, 7, 9); g.fillRect(26, 34, 26, 15)
                    g.color = Color(0xCDD3E2); g.fillRect(27, 56, 23, 5)
                } finally { g.dispose() }
            }
            assertTrue(hasPaintedCalendarMonthTile(tile))
            val stale = BufferedImage(77, 72, BufferedImage.TYPE_INT_RGB)
            stale.createGraphics().let { g ->
                try {
                    g.color = Color(0x171E2D); g.fillRect(0, 0, 77, 72)
                    g.drawImage(tile, 0, -40, null)
                    g.color = Color(0xCDD3E2); g.fillRect(20, 50, 37, 5)
                } finally { g.dispose() }
            }
            assertFalse(hasPaintedCalendarMonthTile(stale))
        }
    }
}
