package io.tripventory.e2e

import java.awt.Color
import java.awt.image.BufferedImage
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PaintedManualSaveTest {
    @Test
    fun `filled save witness distinguishes actual button from country impact card`() {
        fun frame(color: Color): BufferedImage = BufferedImage(318, 52, BufferedImage.TYPE_INT_RGB).also {
            val graphics = it.createGraphics()
            try { graphics.color = color; graphics.fillRect(0, 0, it.width, it.height) }
            finally { graphics.dispose() }
        }

        val button = frame(Color(135, 156, 243))
        val text = button.createGraphics()
        try {
            text.color = Color(16, 22, 36)
            text.fillRect(125, 19, 68, 13)
        } finally { text.dispose() }
        assertTrue(isManualSaveButtonPaint(button))
        assertFalse(isManualSaveButtonPaint(frame(Color(40, 51, 79))))
        assertFalse(isManualSaveButtonPaint(BufferedImage(20, 20, BufferedImage.TYPE_INT_RGB)))
    }
}
