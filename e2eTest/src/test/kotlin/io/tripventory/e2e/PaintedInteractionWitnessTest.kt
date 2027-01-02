package io.tripventory.e2e

import java.awt.Color
import java.awt.image.BufferedImage
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class PaintedInteractionWitnessTest {
    private fun image(w: Int, h: Int, fill: Int) = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB).apply {
        createGraphics().useGraphics { g -> g.color = Color(fill); g.fillRect(0, 0, w, h) }
    }
    private inline fun java.awt.Graphics2D.useGraphics(block: (java.awt.Graphics2D) -> Unit) {
        try { block(this) } finally { dispose() }
    }

    @Test @Tag("smoke")
    fun `flight card requires both edges and actual fill`() {
        val card = image(350, 150, 0x171E2D)
        card.createGraphics().useGraphics { g ->
            g.color = Color(0x343D52); g.fillRect(12, 0, 326, 2); g.fillRect(12, 148, 326, 2)
        }
        assertTrue(hasPaintedFlightListCard(card))
        val hovered = image(1050, 454, 0x272E3C)
        hovered.createGraphics().useGraphics { g ->
            g.color = Color(0x424A5F); g.fillRect(36, 0, 978, 3); g.fillRect(36, 451, 978, 3)
        }
        assertTrue(hasPaintedFlightListCard(hovered))
        val hoverStale = image(1050, 454, 0x101522)
        hoverStale.createGraphics().useGraphics { g -> g.drawImage(hovered, 0, -240, null) }
        assertFalse(hasPaintedFlightListCard(hoverStale))
        val stale = image(350, 150, 0x101522)
        stale.createGraphics().useGraphics { g -> g.drawImage(card, 0, -80, null) }
        assertFalse(hasPaintedFlightListCard(stale))
        assertFalse(hasPaintedFlightListCard(image(350, 150, 0x171E2D)))
    }

    @Test @Tag("smoke")
    fun `flight filter and lookup require their own painted text and outline`() {
        val filter = image(81, 40, 0x101522)
        filter.createGraphics().useGraphics { g ->
            g.color = Color(0x77839A); g.drawRoundRect(0, 0, 80, 39, 20, 20)
            g.color = Color(0x879CF3); g.font = java.awt.Font("SansSerif", java.awt.Font.PLAIN, 14)
            g.drawString("Filter", (81 - g.fontMetrics.stringWidth("Filter")) / 2, 25)
        }
        assertTrue(hasPaintedFlightFilterToggle(filter))
        val neutralFilter = image(81, 40, 0x101522)
        neutralFilter.createGraphics().useGraphics { g ->
            g.color = Color(0x343D52); g.drawRoundRect(0, 0, 80, 39, 20, 20)
            g.color = Color(0xC2C9DA); g.font = java.awt.Font("SansSerif", java.awt.Font.BOLD, 14)
            g.drawString("Filter", (81 - g.fontMetrics.stringWidth("Filter")) / 2, 25)
        }
        assertTrue(hasPaintedFlightFilterToggle(neutralFilter))
        val filterBlank = image(81, 40, 0x101522)
        filterBlank.createGraphics().useGraphics { g ->
            g.drawImage(filter, 0, 0, null)
            g.color = Color(0x101522); g.fillRect(15, 8, 51, 24)
        }
        assertFalse(hasPaintedFlightFilterToggle(filterBlank))
        val field = image(478, 64, 0x202A3C)
        field.createGraphics().useGraphics { g ->
            g.color = Color(0x77839A); g.drawRoundRect(0, 8, 477, 55, 9, 9)
            g.color = Color(0xC2C9DA); g.font = java.awt.Font("SansSerif", java.awt.Font.PLAIN, 16)
            g.drawString("Destination airport", 16, 40)
        }
        assertTrue(hasPaintedFlightLookupInput(field))
        val clipped = image(478, 64, 0x101522)
        clipped.createGraphics().useGraphics { g -> g.drawImage(field, 0, -18, null) }
        assertFalse(hasPaintedFlightLookupInput(clipped))
        val wrongRow = image(478, 64, 0x202A3C)
        wrongRow.createGraphics().useGraphics { g ->
            g.color = Color(0x343D52); g.drawRoundRect(0, 0, 477, 63, 9, 9)
            g.color = Color(0xE8EBF5); g.drawString("LO3004", 16, 40)
        }
        assertFalse(hasPaintedFlightLookupInput(wrongRow))
    }

    @Test @Tag("smoke")
    fun `language tile requires five ascending columns on common baseline`() {
        val tile = image(158, 108, 0x202A3C)
        tile.createGraphics().useGraphics { g ->
            repeat(5) { i ->
                g.color = Color(if (i < 3) 0x879CF3 else 0x2B364D)
                val height = 11 + i * 3
                g.fillRect(58 + i * 9, 52 - height, 6, height)
            }
        }
        assertTrue(hasPaintedLanguageBars(tile))
        val flat = image(158, 108, 0x202A3C)
        flat.createGraphics().useGraphics { g ->
            g.color = Color(0x879CF3); repeat(5) { i -> g.fillRect(58 + i * 9, 36, 6, 16) }
        }
        assertFalse(hasPaintedLanguageBars(flat))
        assertFalse(hasPaintedLanguageBars(image(158, 108, 0x202A3C)))
    }
}
