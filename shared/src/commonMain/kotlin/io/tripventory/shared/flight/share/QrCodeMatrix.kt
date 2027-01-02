package io.tripventory.shared.flight.share

/**
 * Pure-Kotlin ISO/IEC 18004 QR Code encoder (Byte mode, Error Correction Level M, Versions 1..10).
 * Zero external dependencies so identical matrices render on Android, iOS, Wasm Web, JVM and Guest HTML SVG.
 */
data class QrCodeMatrix(
    val version: Int,
    val size: Int,
    val modules: BooleanArray,
) {
    fun get(x: Int, y: Int): Boolean {
        if (x !in 0 until size || y !in 0 until size) return false
        return modules[y * size + x]
    }

    /** Crisp standards-compliant SVG with explicit quiet zone and zero embedded branding inside the code. */
    fun toSvg(quietZone: Int = 4, modulePx: Int = 6, darkHex: String = "#101522", lightHex: String = "#FFFFFF"): String {
        val totalModules = size + quietZone * 2
        val dim = totalModules * modulePx
        val sb = StringBuilder()
        sb.append("""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 $dim $dim" width="$dim" height="$dim" shape-rendering="crispEdges" role="img" aria-label="QR code">""")
        sb.append("""<rect width="$dim" height="$dim" fill="$lightHex"/>""")
        sb.append("""<path fill="$darkHex" d="""")
        for (y in 0 until size) {
            var x = 0
            while (x < size) {
                if (get(x, y)) {
                    val startX = x
                    while (x < size && get(x, y)) x++
                    val run = x - startX
                    val px = (startX + quietZone) * modulePx
                    val py = (y + quietZone) * modulePx
                    val w = run * modulePx
                    sb.append("M${px},${py}h${w}v${modulePx}h-${w}z")
                } else {
                    x++
                }
            }
        }
        sb.append(""""/></svg>""")
        return sb.toString()
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is QrCodeMatrix) return false
        return version == other.version && size == other.size && modules.contentEquals(other.modules)
    }

    override fun hashCode(): Int {
        var result = version
        result = 31 * result + size
        result = 31 * result + modules.contentHashCode()
        return result
    }

    companion object {
        // Error Correction Level M parameters for Versions 1..10 (ISO/IEC 18004 Table 9).
        // Each entry: (version, totalDataCodewords, ecCodewordsPerBlock, group1Blocks, group1Data, group2Blocks, group2Data)
        private data class VersionSpec(
            val version: Int,
            val totalDataCodewords: Int,
            val ecPerBlock: Int,
            val g1Blocks: Int,
            val g1Data: Int,
            val g2Blocks: Int,
            val g2Data: Int,
            val alignmentCenters: IntArray,
        )

        private val SPECS_M = arrayOf(
            VersionSpec(1, 16, 10, 1, 16, 0, 0, intArrayOf()),
            VersionSpec(2, 28, 16, 1, 28, 0, 0, intArrayOf(6, 18)),
            VersionSpec(3, 44, 26, 1, 44, 0, 0, intArrayOf(6, 22)),
            VersionSpec(4, 64, 18, 2, 32, 0, 0, intArrayOf(6, 26)),
            VersionSpec(5, 86, 24, 2, 43, 0, 0, intArrayOf(6, 30)),
            VersionSpec(6, 108, 16, 4, 27, 0, 0, intArrayOf(6, 34)),
            VersionSpec(7, 124, 18, 4, 31, 0, 0, intArrayOf(6, 22, 38)),
            VersionSpec(8, 154, 22, 2, 38, 2, 39, intArrayOf(6, 24, 42)),
            VersionSpec(9, 182, 22, 3, 36, 2, 37, intArrayOf(6, 26, 46)),
            VersionSpec(10, 216, 26, 4, 43, 1, 44, intArrayOf(6, 28, 50)),
        )

        // Format info bits for EC Level M (00) + mask 0..7, BCH(15,5) masked with 101010000010010 (0x5412).
        private val FORMAT_INFO_M = intArrayOf(
            0x5412, 0x5125, 0x5E7C, 0x5B4B, 0x45F9, 0x40CE, 0x4F97, 0x4AA0
        )

        // Version info bits (18-bit BCH(18,6)) for versions 7..10.
        private val VERSION_INFO = mapOf(
            7 to 0x07C94,
            8 to 0x085BC,
            9 to 0x09A99,
            10 to 0x0A4D3,
        )

        // GF(256) with primitive polynomial 0x11D.
        private val GF_EXP = IntArray(512)
        private val GF_LOG = IntArray(256)

        init {
            var x = 1
            for (i in 0 until 255) {
                GF_EXP[i] = x
                GF_LOG[x] = i
                x = x shl 1
                if (x and 0x100 != 0) x = x xor 0x11D
            }
            for (i in 255 until 512) {
                GF_EXP[i] = GF_EXP[i - 255]
            }
        }

        private fun gfMul(a: Int, b: Int): Int {
            if (a == 0 || b == 0) return 0
            return GF_EXP[GF_LOG[a] + GF_LOG[b]]
        }

        private fun rsGeneratorPoly(degree: Int): IntArray {
            var poly = intArrayOf(1)
            for (i in 0 until degree) {
                val next = IntArray(poly.size + 1)
                val root = GF_EXP[i]
                for (j in poly.indices) {
                    next[j] = next[j] xor poly[j]
                    next[j + 1] = next[j + 1] xor gfMul(poly[j], root)
                }
                poly = next
            }
            return poly
        }

        private fun rsRemainder(data: IntArray, ecLen: Int): IntArray {
            val gen = rsGeneratorPoly(ecLen)
            val result = IntArray(ecLen)
            for (b in data) {
                val factor = b xor result[0]
                for (i in 0 until ecLen - 1) result[i] = result[i + 1]
                result[ecLen - 1] = 0
                for (i in 0 until ecLen) {
                    result[i] = result[i] xor gfMul(gen[i + 1], factor)
                }
            }
            return result
        }

        fun encode(payload: String): QrCodeMatrix {
            val bytes = payload.encodeToByteArray()
            val spec = SPECS_M.firstOrNull { s ->
                val countBits = if (s.version <= 9) 8 else 16
                val headerBits = 4 + countBits
                headerBits + bytes.size * 8 <= s.totalDataCodewords * 8
            } ?: throw IllegalArgumentException("QR payload too long (${bytes.size} bytes; max 213 bytes for Version 10-M)")

            val codewords = encodeDataCodewords(bytes, spec)
            val interleaved = interleaveWithEc(codewords, spec)
            val size = 17 + spec.version * 4
            val base = BooleanArray(size * size)
            val isFunc = BooleanArray(size * size)

            fun setFunc(x: Int, y: Int, value: Boolean) {
                if (x in 0 until size && y in 0 until size) {
                    val idx = y * size + x
                    base[idx] = value
                    isFunc[idx] = true
                }
            }

            // Timing patterns.
            for (i in 0 until size) {
                setFunc(i, 6, i % 2 == 0)
                setFunc(6, i, i % 2 == 0)
            }

            // Finder patterns + separators.
            placeFinder(0, 0, size, ::setFunc)
            placeFinder(size - 7, 0, size, ::setFunc)
            placeFinder(0, size - 7, size, ::setFunc)

            // Alignment patterns.
            val centers = spec.alignmentCenters
            for (cy in centers) {
                for (cx in centers) {
                    if ((cx == 6 && cy == 6) || (cx == 6 && cy == size - 7) || (cx == size - 7 && cy == 6)) continue
                    for (dy in -2..2) {
                        for (dx in -2..2) {
                            val dist = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
                            setFunc(cx + dx, cy + dy, dist != 1)
                        }
                    }
                }
            }

            // Reserve format info bits and dark module.
            for (i in 0..8) {
                if (i != 6) {
                    setFunc(8, i, false)
                    setFunc(i, 8, false)
                }
            }
            for (i in 0..7) {
                setFunc(size - 1 - i, 8, false)
                setFunc(8, size - 1 - i, false)
            }
            setFunc(8, size - 8, true)

            // Version info (v >= 7).
            VERSION_INFO[spec.version]?.let { bits ->
                for (i in 0 until 18) {
                    val bit = ((bits ushr i) and 1) == 1
                    val a = size - 11 + i % 3
                    val b = i / 3
                    setFunc(a, b, bit)
                    setFunc(b, a, bit)
                }
            }

            // Place data bits in upward/downward zigzag columns.
            var bitIndex = 0
            val totalBits = interleaved.size * 8
            var right = size - 1
            while (right >= 1) {
                if (right == 6) right = 5
                for (vert in 0 until size) {
                    for (j in 0 until 2) {
                        val x = right - j
                        val upward = ((right + 1) and 2) == 0
                        val y = if (upward) size - 1 - vert else vert
                        val idx = y * size + x
                        if (!isFunc[idx] && bitIndex < totalBits) {
                            val byteVal = interleaved[bitIndex ushr 3]
                            val bit = ((byteVal ushr (7 - (bitIndex and 7))) and 1) == 1
                            base[idx] = bit
                            bitIndex++
                        }
                    }
                }
                right -= 2
            }

            // Evaluate all 8 mask patterns and select the lowest penalty score.
            var bestMask = 0
            var bestPenalty = Int.MAX_VALUE
            var bestModules = base
            for (mask in 0..7) {
                val candidate = base.copyOf()
                for (y in 0 until size) {
                    for (x in 0 until size) {
                        val idx = y * size + x
                        if (!isFunc[idx] && maskPredicate(mask, x, y)) {
                            candidate[idx] = !candidate[idx]
                        }
                    }
                }
                applyFormatBits(candidate, size, FORMAT_INFO_M[mask])
                val penalty = computePenalty(candidate, size)
                if (penalty < bestPenalty) {
                    bestPenalty = penalty
                    bestMask = mask
                    bestModules = candidate
                }
            }
            // Format bits already written onto bestModules for bestMask.
            check(bestMask in 0..7)
            return QrCodeMatrix(spec.version, size, bestModules)
        }

        private fun placeFinder(left: Int, top: Int, size: Int, setFunc: (Int, Int, Boolean) -> Unit) {
            for (dy in -1..7) {
                for (dx in -1..7) {
                    val x = left + dx
                    val y = top + dy
                    if (x !in 0 until size || y !in 0 until size) continue
                    val onBorder = dx in -1..7 && dy in -1..7 && (dx == -1 || dx == 7 || dy == -1 || dy == 7)
                    val dark = if (onBorder) {
                        false
                    } else {
                        val dist = maxOf(kotlin.math.abs(dx - 3), kotlin.math.abs(dy - 3))
                        dist != 2
                    }
                    setFunc(x, y, dark)
                }
            }
        }

        private fun applyFormatBits(modules: BooleanArray, size: Int, formatBits: Int) {
            for (i in 0..5) modules[i * size + 8] = ((formatBits ushr i) and 1) == 1
            modules[7 * size + 8] = ((formatBits ushr 6) and 1) == 1
            modules[8 * size + 8] = ((formatBits ushr 7) and 1) == 1
            modules[8 * size + 7] = ((formatBits ushr 8) and 1) == 1
            for (i in 9..14) modules[8 * size + (14 - i)] = ((formatBits ushr i) and 1) == 1

            for (i in 0..7) modules[8 * size + (size - 1 - i)] = ((formatBits ushr i) and 1) == 1
            for (i in 8..14) modules[(size - 15 + i) * size + 8] = ((formatBits ushr i) and 1) == 1
            modules[(size - 8) * size + 8] = true
        }

        private fun maskPredicate(mask: Int, x: Int, y: Int): Boolean = when (mask) {
            0 -> (x + y) % 2 == 0
            1 -> y % 2 == 0
            2 -> x % 3 == 0
            3 -> (x + y) % 3 == 0
            4 -> (y / 2 + x / 3) % 2 == 0
            5 -> (x * y) % 2 + (x * y) % 3 == 0
            6 -> ((x * y) % 2 + (x * y) % 3) % 2 == 0
            7 -> ((x + y) % 2 + (x * y) % 3) % 2 == 0
            else -> false
        }

        private fun encodeDataCodewords(bytes: ByteArray, spec: VersionSpec): IntArray {
            val bits = mutableListOf<Int>()
            fun appendBits(value: Int, count: Int) {
                for (i in count - 1 downTo 0) bits += (value ushr i) and 1
            }
            // Byte mode indicator = 0100.
            appendBits(0b0100, 4)
            appendBits(bytes.size, if (spec.version <= 9) 8 else 16)
            for (b in bytes) appendBits(b.toInt() and 0xFF, 8)
            val maxBits = spec.totalDataCodewords * 8
            val terminator = minOf(4, maxBits - bits.size)
            appendBits(0, terminator)
            while (bits.size % 8 != 0) bits += 0
            val codewords = IntArray(spec.totalDataCodewords)
            var idx = 0
            var pos = 0
            while (pos < bits.size) {
                var v = 0
                for (i in 0 until 8) v = (v shl 1) or bits[pos + i]
                codewords[idx++] = v
                pos += 8
            }
            var pad = 0
            while (idx < codewords.size) {
                codewords[idx++] = if (pad % 2 == 0) 0xEC else 0x11
                pad++
            }
            return codewords
        }

        private fun interleaveWithEc(data: IntArray, spec: VersionSpec): IntArray {
            val dataBlocks = mutableListOf<IntArray>()
            val ecBlocks = mutableListOf<IntArray>()
            var offset = 0
            repeat(spec.g1Blocks) {
                val block = data.copyOfRange(offset, offset + spec.g1Data)
                offset += spec.g1Data
                dataBlocks += block
                ecBlocks += rsRemainder(block, spec.ecPerBlock)
            }
            repeat(spec.g2Blocks) {
                val block = data.copyOfRange(offset, offset + spec.g2Data)
                offset += spec.g2Data
                dataBlocks += block
                ecBlocks += rsRemainder(block, spec.ecPerBlock)
            }
            val maxDataLen = maxOf(spec.g1Data, spec.g2Data)
            val out = ArrayList<Int>(data.size + ecBlocks.size * spec.ecPerBlock)
            for (i in 0 until maxDataLen) {
                for (b in dataBlocks) if (i < b.size) out += b[i]
            }
            for (i in 0 until spec.ecPerBlock) {
                for (b in ecBlocks) out += b[i]
            }
            return out.toIntArray()
        }

        private fun computePenalty(modules: BooleanArray, size: Int): Int {
            var penalty = 0
            // Rule 1: runs of 5+ identical modules in rows/cols.
            for (y in 0 until size) {
                var run = 1
                var prev = modules[y * size]
                for (x in 1 until size) {
                    val cur = modules[y * size + x]
                    if (cur == prev) run++ else {
                        if (run >= 5) penalty += 3 + (run - 5)
                        prev = cur; run = 1
                    }
                }
                if (run >= 5) penalty += 3 + (run - 5)
            }
            for (x in 0 until size) {
                var run = 1
                var prev = modules[x]
                for (y in 1 until size) {
                    val cur = modules[y * size + x]
                    if (cur == prev) run++ else {
                        if (run >= 5) penalty += 3 + (run - 5)
                        prev = cur; run = 1
                    }
                }
                if (run >= 5) penalty += 3 + (run - 5)
            }
            // Rule 2: 2x2 blocks of identical modules.
            for (y in 0 until size - 1) {
                for (x in 0 until size - 1) {
                    val c = modules[y * size + x]
                    if (c == modules[y * size + x + 1] &&
                        c == modules[(y + 1) * size + x] &&
                        c == modules[(y + 1) * size + x + 1]
                    ) penalty += 3
                }
            }
            // Rule 4: dark ratio balance.
            val dark = modules.count { it }
            val total = size * size
            val k = kotlin.math.abs(dark * 20 - total * 10) / total
            penalty += k * 10
            return penalty
        }
    }
}
