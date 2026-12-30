package io.tripventory.compose.autopilot

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Pure-KMP QR Code matrix generator (ISO/IEC 18004 byte mode, Level L, Versions 1..6)
 * with zero external dependencies. Used exclusively for real opaque Travel Together invite URLs.
 */
object QrCodeMatrix {
    private data class VersionSpec(val version: Int, val size: Int, val dataBytes: Int, val ecBytes: Int, val align: IntArray)

    private val specs = listOf(
        VersionSpec(1, 21, 19, 7, intArrayOf()),
        VersionSpec(2, 25, 34, 10, intArrayOf(6, 18)),
        VersionSpec(3, 29, 55, 15, intArrayOf(6, 22)),
        VersionSpec(4, 33, 80, 20, intArrayOf(6, 26)),
        VersionSpec(5, 37, 108, 26, intArrayOf(6, 30)),
        VersionSpec(6, 41, 136, 18, intArrayOf(6, 34)) // Note: V6 Level L uses 2 blocks; keep <= 106 bytes (V1..V5 single block!)
    )

    private val gfExp = IntArray(512)
    private val gfLog = IntArray(256)

    init {
        var x = 1
        for (i in 0 until 255) {
            gfExp[i] = x
            gfLog[x] = i
            x = x shl 1
            if (x and 0x100 != 0) x = x xor 0x11D
        }
        for (i in 255 until 512) gfExp[i] = gfExp[i - 255]
    }

    fun encode(text: String): Array<BooleanArray> {
        val bytes = text.encodeToByteArray()
        val spec = specs.take(5).firstOrNull { bytes.size + 2 <= it.dataBytes }
            ?: error("QR payload exceeds supported Version 5 capacity (${bytes.size} bytes)")
        val size = spec.size
        val data = encodeDataCodewords(bytes, spec.dataBytes)
        val ec = reedSolomon(data, spec.ecBytes)
        val stream = ByteArray(data.size + ec.size)
        data.copyInto(stream, 0)
        ec.copyInto(stream, data.size)

        val grid = Array(size) { BooleanArray(size) }
        val reserved = Array(size) { BooleanArray(size) }

        placeFinder(grid, reserved, 0, 0)
        placeFinder(grid, reserved, size - 7, 0)
        placeFinder(grid, reserved, 0, size - 7)
        for (i in 8 until size - 8) {
            val dark = (i % 2 == 0)
            grid[6][i] = dark; reserved[6][i] = true
            grid[i][6] = dark; reserved[i][6] = true
        }
        for (r in spec.align) for (c in spec.align) {
            if (!reserved[r][c]) placeAlignment(grid, reserved, r, c)
        }
        // Dark module
        grid[size - 8][8] = true; reserved[size - 8][8] = true
        reserveFormatAreas(reserved, size)

        // Place bitstream in zig-zag columns (right-to-left)
        var bitIdx = 0
        val totalBits = stream.size * 8
        var col = size - 1
        var upward = true
        while (col > 0) {
            if (col == 6) col--
            for (step in 0 until size) {
                val r = if (upward) size - 1 - step else step
                for (dc in 0..1) {
                    val c = col - dc
                    if (!reserved[r][c]) {
                        val bit = if (bitIdx < totalBits) {
                            ((stream[bitIdx ushr 3].toInt() and 0xFF) ushr (7 - (bitIdx and 7))) and 1
                        } else 0
                        // Mask pattern 0: (r + c) % 2 == 0
                        val masked = if ((r + c) % 2 == 0) bit xor 1 else bit
                        grid[r][c] = masked == 1
                        bitIdx++
                    }
                }
            }
            col -= 2
            upward = !upward
        }

        // Level L (01) + Mask 0 (000) -> BCH formatted 15-bit value = 0x77C4
        writeFormatBits(grid, size, 0x77C4)
        return grid
    }

    private fun encodeDataCodewords(bytes: ByteArray, capacity: Int): ByteArray {
        val bits = StringBuilder(capacity * 8)
        bits.append("0100") // Byte mode
        bits.append(bytes.size.toString(2).padStart(8, '0'))
        for (b in bytes) bits.append((b.toInt() and 0xFF).toString(2).padStart(8, '0'))
        val termLen = minOf(4, capacity * 8 - bits.length)
        repeat(termLen) { bits.append('0') }
        while (bits.length % 8 != 0) bits.append('0')
        val out = ByteArray(capacity)
        var idx = 0
        while (idx * 8 < bits.length && idx < capacity) {
            out[idx] = bits.substring(idx * 8, idx * 8 + 8).toInt(2).toByte()
            idx++
        }
        val pads = byteArrayOf(0xEC.toByte(), 0x11)
        var p = 0
        while (idx < capacity) {
            out[idx++] = pads[p and 1]
            p++
        }
        return out
    }

    private fun reedSolomon(data: ByteArray, ecCount: Int): ByteArray {
        var gen = intArrayOf(1)
        for (i in 0 until ecCount) {
            gen = polyMul(gen, intArrayOf(1, gfExp[i]))
        }
        val res = IntArray(ecCount)
        for (b in data) {
            val factor = (b.toInt() and 0xFF) xor res[0]
            for (i in 0 until ecCount - 1) res[i] = res[i + 1]
            res[ecCount - 1] = 0
            if (factor != 0) {
                for (i in 0 until ecCount) res[i] = res[i] xor gfMul(gen[i + 1], factor)
            }
        }
        return ByteArray(ecCount) { res[it].toByte() }
    }

    private fun polyMul(a: IntArray, b: IntArray): IntArray {
        val out = IntArray(a.size + b.size - 1)
        for (i in a.indices) for (j in b.indices) out[i + j] = out[i + j] xor gfMul(a[i], b[j])
        return out
    }

    private fun gfMul(a: Int, b: Int): Int = if (a == 0 || b == 0) 0 else gfExp[gfLog[a] + gfLog[b]]

    private fun placeFinder(grid: Array<BooleanArray>, reserved: Array<BooleanArray>, top: Int, left: Int) {
        val size = grid.size
        for (dr in -1..7) for (dc in -1..7) {
            val r = top + dr; val c = left + dc
            if (r !in 0 until size || c !in 0 until size) continue
            reserved[r][c] = true
            grid[r][c] = dr in 0..6 && dc in 0..6 && (dr == 0 || dr == 6 || dc == 0 || dc == 6 || (dr in 2..4 && dc in 2..4))
        }
    }

    private fun placeAlignment(grid: Array<BooleanArray>, reserved: Array<BooleanArray>, cr: Int, cc: Int) {
        for (dr in -2..2) for (dc in -2..2) {
            val r = cr + dr; val c = cc + dc
            reserved[r][c] = true
            grid[r][c] = maxOf(kotlin.math.abs(dr), kotlin.math.abs(dc)) != 1
        }
    }

    private fun reserveFormatAreas(reserved: Array<BooleanArray>, size: Int) {
        for (i in 0..8) {
            if (i < size) {
                reserved[8][i] = true
                reserved[i][8] = true
            }
        }
        for (i in 0..7) {
            reserved[8][size - 1 - i] = true
            reserved[size - 1 - i][8] = true
        }
    }

    private fun writeFormatBits(grid: Array<BooleanArray>, size: Int, format: Int) {
        fun bit(pos: Int) = ((format ushr pos) and 1) == 1
        for (i in 0..5) grid[8][i] = bit(14 - i)
        grid[8][7] = bit(8)
        grid[8][8] = bit(7)
        grid[7][8] = bit(6)
        for (i in 0..5) grid[5 - i][8] = bit(5 - i)
        for (i in 0..6) grid[size - 1 - i][8] = bit(14 - i)
        for (i in 0..7) grid[8][size - 8 + i] = bit(7 - i)
    }
}

/** High-contrast crisp QR Canvas with quiet zone, safe for camera scanning even in dark mode. */
@Composable
fun QrCodeCanvas(
    payload: String,
    size: Dp = 156.dp,
    modifier: Modifier = Modifier
) {
    val matrix = remember(payload) { runCatching { QrCodeMatrix.encode(payload) }.getOrNull() } ?: return
    Box(
        modifier = modifier
            .background(Color.White, RoundedCornerShape(12.dp))
            .padding(10.dp)
            .testTag("autopilot-together-qr")
    ) {
        Canvas(modifier = Modifier.size(size)) {
            val n = matrix.size
            val cell = this.size.width / n
            for (r in 0 until n) {
                for (c in 0 until n) {
                    if (matrix[r][c]) {
                        drawRect(
                            color = Color.Black,
                            topLeft = Offset(c * cell, r * cell),
                            size = Size(cell + 0.5f, cell + 0.5f)
                        )
                    }
                }
            }
        }
    }
}
