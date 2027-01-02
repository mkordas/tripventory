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
        // The actual captured 3x ordinary flight row has a translucent rim
        // over its hover fill. A clipped row still fails the opposite edge.
        val composited = image(1050, 430, 0x272E3C)
        composited.createGraphics().useGraphics { g ->
            g.color = Color(0x363D4F); g.fillRect(36, 0, 978, 3); g.fillRect(36, 427, 978, 3)
        }
        assertTrue(hasPaintedFlightListCard(composited))
        val compositedStale = image(1050, 430, 0x101522)
        compositedStale.createGraphics().useGraphics { g -> g.drawImage(composited, 0, -70, null) }
        assertFalse(hasPaintedFlightListCard(compositedStale))
        assertFalse(hasPaintedFlightListCard(image(1050, 430, 0x272E3C)))
        val ordinary = image(350, 144, 0x171E2D)
        ordinary.createGraphics().useGraphics { g ->
            g.color = Color(0x272F41); g.fillRect(12, 0, 326, 1); g.fillRect(12, 143, 326, 1)
        }
        assertTrue(hasPaintedFlightListCard(ordinary))
        val hoverStale = image(1050, 454, 0x101522)
        hoverStale.createGraphics().useGraphics { g -> g.drawImage(hovered, 0, -240, null) }
        assertFalse(hasPaintedFlightListCard(hoverStale))
        val stale = image(350, 150, 0x101522)
        stale.createGraphics().useGraphics { g -> g.drawImage(card, 0, -80, null) }
        assertFalse(hasPaintedFlightListCard(stale))
        assertFalse(hasPaintedFlightListCard(image(350, 150, 0x171E2D)))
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
