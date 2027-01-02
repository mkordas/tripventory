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
    fun `airport finder requires actual outlines icon and label`() {
        val finder = image(968, 65, 0x171E2D)
        finder.createGraphics().useGraphics { g ->
            g.color = Color(0x77839A)
            g.drawRoundRect(0, 8, 967, 56, 12, 12)
            g.color = Color(0xC2C9DA)
            g.stroke = java.awt.BasicStroke(2f)
            g.drawOval(16, 24, 12, 12)
            g.drawLine(26, 34, 33, 41)
            g.font = java.awt.Font("SansSerif", java.awt.Font.PLAIN, 16)
            g.drawString("Search airports", 48, 41)
        }
        assertTrue(hasPaintedAirportSearchField(finder))
        // Approximate the filled Material 24dp vector's dimensions with an
        // antialiased lens (center 9.5, radius 6.5/4.5) and low-right stem.
        val material = image(968, 65, 0x171E2D)
        material.createGraphics().useGraphics { g ->
            g.drawImage(finder, 0, 0, null)
            g.color = Color(0x171E2D); g.fillRect(10, 16, 32, 36)
            g.color = Color(0xC2C9DA)
            g.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON)
            g.translate(12, 21)
            val lens = java.awt.geom.Area(java.awt.geom.Ellipse2D.Double(3.0, 3.0, 13.0, 13.0))
            lens.subtract(java.awt.geom.Area(java.awt.geom.Ellipse2D.Double(5.0, 5.0, 9.0, 9.0)))
            val stem = java.awt.geom.Path2D.Double().apply {
                moveTo(13.5, 15.0); lineTo(15.0, 13.5); lineTo(20.5, 19.0); lineTo(19.0, 20.5); closePath()
            }
            lens.add(java.awt.geom.Area(stem))
            g.fill(lens)
        }
        assertTrue(hasPaintedAirportSearchField(material))
        val stale = image(968, 65, 0x101522)
        stale.createGraphics().useGraphics { g -> g.drawImage(finder, 0, -16, null) }
        assertFalse(hasPaintedAirportSearchField(stale))
        val unlabelled = image(968, 65, 0x171E2D)
        unlabelled.createGraphics().useGraphics { g ->
            g.drawImage(finder, 0, 0, null)
            g.color = Color(0x171E2D); g.fillRect(44, 16, 200, 36)
        }
        assertFalse(hasPaintedAirportSearchField(unlabelled))
        val noIcon = image(968, 65, 0x171E2D)
        noIcon.createGraphics().useGraphics { g ->
            g.drawImage(finder, 0, 0, null)
            g.color = Color(0x171E2D); g.fillRect(10, 16, 32, 36)
        }
        assertFalse(hasPaintedAirportSearchField(noIcon))
        val solidIcon = image(968, 65, 0x171E2D)
        solidIcon.createGraphics().useGraphics { g ->
            g.drawImage(finder, 0, 0, null)
            g.color = Color(0x171E2D); g.fillRect(10, 16, 32, 36)
            g.color = Color(0xC2C9DA); g.fillRect(15, 23, 18, 18)
        }
        assertFalse(hasPaintedAirportSearchField(solidIcon))
        val ringWithoutHandle = image(968, 65, 0x171E2D)
        ringWithoutHandle.createGraphics().useGraphics { g ->
            g.drawImage(finder, 0, 0, null)
            g.color = Color(0x171E2D); g.fillRect(10, 16, 32, 36)
            g.color = Color(0xC2C9DA); g.stroke = java.awt.BasicStroke(2f)
            g.drawOval(16, 24, 16, 16)
        }
        assertFalse(hasPaintedAirportSearchField(ringWithoutHandle))
        val wrongRow = image(968, 65, 0x171E2D)
        wrongRow.createGraphics().useGraphics { g ->
            g.color = Color(0x343D52); g.drawRoundRect(0, 0, 967, 64, 12, 12)
            g.color = Color(0xC2C9DA); g.drawString("KRK", 48, 41)
        }
        assertFalse(hasPaintedAirportSearchField(wrongRow))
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
