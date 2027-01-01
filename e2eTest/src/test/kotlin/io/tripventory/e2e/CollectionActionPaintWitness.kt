package io.tripventory.e2e

/** Source-specific paint evidence, never an input or a replacement for the real HTTP assertion. */
internal object CollectionActionPaintWitness {
    private fun near(rgb: Int, expected: Int, tolerance: Int = 8): Boolean =
        listOf(0, 8, 16).all { shift ->
            kotlin.math.abs(((rgb shr shift) and 255) - ((expected shr shift) and 255)) <= tolerance
        }
    internal fun hasField(image: java.awt.image.BufferedImage): Boolean {
        val xs = image.width / 8 until image.width * 7 / 8
        val ys = image.height / 4 until image.height * 3 / 4
        val area = xs.count() * ys.count()
        return area > 0 && ys.sumOf { y -> xs.count { x -> near(image.getRGB(x, y), 0x202A3C) } } * 100 >= area * 85
    }
    internal fun hasOption(image: java.awt.image.BufferedImage): Boolean {
        val w = image.width; val h = image.height
        if (w < 50 || h < 20) return false
        val xs = w / 20 until w * 19 / 20
        val ys = h / 5 until h * 4 / 5
        val area = xs.count() * ys.count()
        val background = ys.sumOf { y -> xs.count { x ->
            // TextButton hover blends primary into the transparent shelf.
            (0..12).any { a ->
                val fill = ((23 + (135 - 23) * a / 100) shl 16) or
                    ((30 + (156 - 30) * a / 100) shl 8) or (45 + (243 - 45) * a / 100)
                near(image.getRGB(x, y), fill, 6)
            }
        } }
        // Source-specific text begins with a literal plus; require its cross
        // and the distinct run of label ink after it (not a rarity stripe).
        fun ink(x: Int, y: Int) = x in 0 until w && y in 0 until h && near(image.getRGB(x, y), 0x879CF3, 18)
        val plus = (w / 25 until w / 5).any { x ->
            (h / 4 until h * 3 / 4).any { y ->
                (-2..2).all { d -> ink(x + d, y) && ink(x, y + d) } &&
                (x + 7 until w * 9 / 10).sumOf { xx -> ys.count { yy -> ink(xx, yy) } } >= 55
            }
        }
        return background * 100 >= area * 65 && plus
    }
}
