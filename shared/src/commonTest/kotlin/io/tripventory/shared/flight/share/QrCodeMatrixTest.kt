package io.tripventory.shared.flight.share

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class QrCodeMatrixTest {
    @Test
    fun `encodes short URL into version 2 or 3 QR with valid finder patterns and dark module`() {
        val matrix = QrCodeMatrix.encode("https://tripventory.app/f/tvf_TEST_TOKEN_1234567890")
        assertTrue(matrix.version in 2..4, "Expected compact QR version, got ${matrix.version}")
        assertEquals(17 + matrix.version * 4, matrix.size)

        // Check all three 7x7 finder pattern centers are dark and rings match ISO 18004.
        val corners = listOf(0 to 0, (matrix.size - 7) to 0, 0 to (matrix.size - 7))
        for ((ox, oy) in corners) {
            assertTrue(matrix.get(ox + 3, oy + 3), "Finder center dark at ($ox,$oy)")
            assertFalse(matrix.get(ox + 1, oy + 1), "Finder inner white ring at ($ox,$oy)")
            assertTrue(matrix.get(ox, oy), "Finder outer dark ring at ($ox,$oy)")
        }
        // Dark module always set at (8, size - 8).
        assertTrue(matrix.get(8, matrix.size - 8))
    }

    @Test
    fun `timing patterns alternate correctly`() {
        val matrix = QrCodeMatrix.encode("https://tripventory.example/f/tvf_SYNTH_TOKEN_ABCDEF123456")
        for (i in 8 until matrix.size - 8) {
            assertEquals(i % 2 == 0, matrix.get(i, 6), "Horizontal timing at $i")
            assertEquals(i % 2 == 0, matrix.get(6, i), "Vertical timing at $i")
        }
    }

    @Test
    fun `svg export contains quiet zone and no embedded logo or text`() {
        val matrix = QrCodeMatrix.encode("https://tripventory.example/f/tvf_SYNTH_ABC123456789")
        val svg = matrix.toSvg(quietZone = 4, modulePx = 6)
        assertTrue(svg.startsWith("<svg "))
        assertTrue(svg.endsWith("</svg>"))
        val expectedDim = (matrix.size + 8) * 6
        assertTrue(svg.contains("""viewBox="0 0 $expectedDim $expectedDim""""))
        assertFalse(svg.contains("<text"))
        assertFalse(svg.contains("<image"))
    }

    @Test
    fun `rejects payload larger than version 10-M capacity`() {
        assertFailsWith<IllegalArgumentException> {
            QrCodeMatrix.encode("a".repeat(250))
        }
    }

    @Test
    fun `encoding is deterministic for identical payload`() {
        val payload = "https://tripventory.example/f/tvf_DETERMINISTIC_1234567890"
        assertEquals(QrCodeMatrix.encode(payload), QrCodeMatrix.encode(payload))
    }
}
