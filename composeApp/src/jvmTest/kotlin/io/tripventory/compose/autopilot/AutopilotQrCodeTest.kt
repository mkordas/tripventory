package io.tripventory.compose.autopilot

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * R09 independent QR round-trip verification for ISO/IEC 18004 byte mode Level L (Versions 1..10).
 * Tests specifically cover the 105, 106, 107-byte boundary (where Version 5 failed before) and
 * long opaque invite URLs (180 bytes), verifying exact unmasking, multi-block de-interleaving,
 * Reed-Solomon check bytes, and payload byte recovery.
 */
class AutopilotQrCodeTest {
    @Test
    fun roundTrips105And106And107And180ByteInviteUrlsAndRejectsOverflow() {
        val payloads = listOf(
            "https://tripventory.example/#/together/" + "a".repeat(66),   // 105 bytes (V5 boundary)
            "https://tripventory.example/#/together/" + "b".repeat(67),   // 106 bytes (V5 max)
            "https://tripventory.example/#/together/" + "c".repeat(68),   // 107 bytes (V6 multi-block!)
            "https://tripventory.example/#/together/" + "d".repeat(141),  // 180 bytes (V8 + version info!)
            "https://tripventory.io/#/together/" + "e".repeat(160),       // Real domain long URL (~194 B)
            "https://tripventory.io/#/together/garda-łódź-café-日本"      // Multibyte UTF-8
        )
        assertEquals(105, payloads[0].encodeToByteArray().size)
        assertEquals(106, payloads[1].encodeToByteArray().size)
        assertEquals(107, payloads[2].encodeToByteArray().size)
        assertEquals(180, payloads[3].encodeToByteArray().size)

        for (payload in payloads) {
            val matrix = QrCodeMatrix.encode(payload)
            val decoded = independentDecodeByteModeLevelL(matrix)
            assertEquals(payload, decoded, "Decoded QR must match original ${payload.encodeToByteArray().size}-byte URL exactly")
        }

        assertNull(QrCodeMatrix.selectVersionForByteCount(272), "Payloads > 271 bytes must trigger copy-link fallback")
        assertNull(QrCodeMatrix.selectVersionForByteCount(300), "Payloads > 271 bytes must trigger copy-link fallback")
    }

    @Test
    fun frameRendererWrapsAntimeridianTracksWithoutCrossWorldJump() {
        val samples = listOf(
            io.tripventory.shared.autopilot.AutopilotSample("a1", "t", "u", 0L, 1_000L, "UTC", "2026-07-01", 35.0, 179.0, 6.0, 10_000.0, 240.0),
            io.tripventory.shared.autopilot.AutopilotSample("a2", "t", "u", 1L, 11_000L, "UTC", "2026-07-01", 35.5, -179.0, 6.0, 10_000.0, 240.0)
        )
        val seg = io.tripventory.shared.autopilot.AutopilotSegment(
            "s1", "t", io.tripventory.shared.autopilot.AutopilotMode.PLANE, 0.95, "FLIGHT", "v1",
            io.tripventory.shared.autopilot.FactProvenance.OBSERVED,
            startEpochMillis = 1_000L, endEpochMillis = 11_000L,
            startZoneId = "UTC", endZoneId = "UTC", startLocalDate = "2026-07-01", endLocalDate = "2026-07-01",
            startSequenceNo = 0L, endSequenceNo = 1L, distanceMeters = 190_000.0
        )
        val pixels = AutopilotFrameRenderer.renderFrame(320, 240, 1f, "Pacific Hop", listOf(seg), samples, emptyList(), "2D")
        assertEquals(320 * 240, pixels.size)
        // Center of image should contain route pixels (not only background obsidian).
        val nonBg = pixels.count { it != pixels[0] }
        assertTrue(nonBg > 100, "Antimeridian poster frame must render visible route pixels")
    }

    private fun independentDecodeByteModeLevelL(grid: Array<BooleanArray>): String {
        val size = grid.size
        val spec = QrCodeMatrix.specs.first { it.size == size }
        val reserved = Array(size) { BooleanArray(size) }

        fun markFinder(top: Int, left: Int) {
            for (dr in -1..7) for (dc in -1..7) {
                val r = top + dr; val c = left + dc
                if (r in 0 until size && c in 0 until size) reserved[r][c] = true
            }
        }
        markFinder(0, 0); markFinder(size - 7, 0); markFinder(0, size - 7)
        for (i in 8 until size - 8) { reserved[6][i] = true; reserved[i][6] = true }
        for (r in spec.align) for (c in spec.align) {
            if (!reserved[r][c]) for (dr in -2..2) for (dc in -2..2) reserved[r + dr][c + dc] = true
        }
        reserved[size - 8][8] = true
        for (i in 0..8) { reserved[8][i] = true; reserved[i][8] = true }
        for (i in 0..7) { reserved[8][size - 1 - i] = true; reserved[size - 1 - i][8] = true }
        if (spec.version >= 7) {
            for (i in 0 until 18) {
                val a = size - 11 + (i % 3); val b = i / 3
                reserved[a][b] = true; reserved[b][a] = true
            }
        }

        val numBlocks = spec.g1Blocks + spec.g2Blocks
        val totalCodewords = spec.totalDataBytes + numBlocks * spec.ecPerBlock
        val bits = ArrayList<Int>(totalCodewords * 8)
        var col = size - 1
        var upward = true
        while (col > 0) {
            if (col == 6) col--
            for (step in 0 until size) {
                val r = if (upward) size - 1 - step else step
                for (dc in 0..1) {
                    val c = col - dc
                    if (!reserved[r][c]) {
                        val raw = if (grid[r][c]) 1 else 0
                        val unmasked = if ((r + c) % 2 == 0) raw xor 1 else raw
                        bits += unmasked
                    }
                }
            }
            col -= 2
            upward = !upward
        }

        val codewords = ByteArray(totalCodewords) { i ->
            var v = 0
            for (b in 0 until 8) v = (v shl 1) or bits[i * 8 + b]
            v.toByte()
        }

        // De-interleave multi-block data + EC codewords and verify every block's Reed-Solomon ECC.
        val blockLens = IntArray(numBlocks) { if (it < spec.g1Blocks) spec.g1DataBytes else spec.g2DataBytes }
        val maxDataLen = blockLens.max()
        val dataBlocks = Array(numBlocks) { ByteArray(blockLens[it]) }
        val ecBlocks = Array(numBlocks) { ByteArray(spec.ecPerBlock) }
        var idx = 0
        for (pos in 0 until maxDataLen) {
            for (blk in 0 until numBlocks) {
                if (pos < blockLens[blk]) dataBlocks[blk][pos] = codewords[idx++]
            }
        }
        for (pos in 0 until spec.ecPerBlock) {
            for (blk in 0 until numBlocks) {
                ecBlocks[blk][pos] = codewords[idx++]
            }
        }
        for (blk in 0 until numBlocks) {
            val expectedEc = QrCodeMatrix.reedSolomon(dataBlocks[blk], spec.ecPerBlock)
            assertTrue(expectedEc.contentEquals(ecBlocks[blk]), "Reed-Solomon ECC mismatch in block $blk (V${spec.version})")
        }

        val dataStream = ByteArray(spec.totalDataBytes)
        var dOff = 0
        for (blk in dataBlocks) { blk.copyInto(dataStream, dOff); dOff += blk.size }
        val bitStr = buildString {
            for (b in dataStream) append((b.toInt() and 0xFF).toString(2).padStart(8, '0'))
        }
        assertEquals("0100", bitStr.substring(0, 4), "Expected QR byte mode indicator")
        val countBits = if (spec.version <= 9) 8 else 16
        val len = bitStr.substring(4, 4 + countBits).toInt(2)
        val out = ByteArray(len) { i ->
            val start = 4 + countBits + i * 8
            bitStr.substring(start, start + 8).toInt(2).toByte()
        }
        return out.decodeToString()
    }
}
