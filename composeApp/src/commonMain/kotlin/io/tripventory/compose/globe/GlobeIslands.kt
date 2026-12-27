package io.tripventory.compose.globe

import io.tripventory.compose.map.WorldMapRing
import io.tripventory.compose.resources.readBundledResourceBytes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Coasts of small islands (Natural Earth 1:10m, `scripts/globe/build-islands.py`) for pictures from so low that the photograph of the
 * whole Earth no longer shows them. Read only when a film goes that close.
 */
internal class GlobeIslands internal constructor(private val outlines: List<WorldMapRing>) {
    private val centers = outlines.map { GlobeVector.of((it.minLat + it.maxLat) / 2.0, (it.minLon + it.maxLon) / 2.0) }
    /** Built when first seen. Several workers may build the same one; the results are equal. */
    private val built = arrayOfNulls<GlobeRing>(outlines.size)
    val size: Int get() = outlines.size

    /** Islands that can be in the picture; everything farther away is too small to see from here. */
    fun near(view: GlobeView): List<GlobeRing> {
        val reach = view.pose.range * REACH + MAX_SPAN
        return centers.indices.mapNotNull { i ->
            if (GlobeVector.angle(centers[i], view.pose.target) > reach) null
            else built[i] ?: outlines[i].let { GlobeRings.build(it.copy(coordinates = rounded(it.coordinates))) }?.also { built[i] = it }
        }
    }

    companion object {
        private const val REACH = 7.0
        private const val MAX_SPAN = 0.02
        private const val UNIT = 1e-4

        /** Opacity of the drawn coasts at this distance: none in a view of a continent, all of it among islands. */
        fun alpha(range: Double): Float = ((FROM - range) / (FROM - FULL)).coerceIn(0.0, 1.0).toFloat()
        const val FROM = 0.24
        private const val FULL = 0.13

        private var loaded: GlobeIslands? = null

        /** Null when they cannot be read: the picture of the Earth stays as it is. */
        suspend fun load(): GlobeIslands? = loaded ?: try {
            val bytes = readBundledResourceBytes("files/globe/islands.bin")
            withContext(Dispatchers.Default) { GlobeIslands(decode(bytes)) }.also { loaded = it }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        }

        internal fun decode(bytes: ByteArray): List<WorldMapRing> {
            require(bytes.size > 6 && bytes.decodeToString(0, 4) == "TVI1") { "Not a file of islands" }
            var at = 4
            fun byte() = bytes[at++].toInt() and 255
            fun short() = byte() or (byte() shl 8)
            fun int() = short() or (short() shl 16)
            fun step(): Int {
                var value = 0
                var shift = 0
                while (true) { val next = byte(); value = value or ((next and 127) shl shift); if (next < 128) break; shift += 7 }
                return (value ushr 1) xor -(value and 1)
            }
            return List(short()) {
                val count = short()
                var x = int()
                var y = int()
                val points = FloatArray(count * 2)
                for (i in 0 until count) {
                    if (i > 0) { x += step(); y += step() }
                    points[i * 2] = (x * UNIT).toFloat()
                    points[i * 2 + 1] = (y * UNIT).toFloat()
                }
                val lon = points.filterIndexed { i, _ -> i % 2 == 0 }
                val lat = points.filterIndexed { i, _ -> i % 2 == 1 }
                WorldMapRing("", points, lon.min(), lon.max(), lat.min(), lat.max())
            }.also { require(at == bytes.size) { "Unexpected data after the islands" } }
        }

        /** Cuts every corner twice (Chaikin): a coast of a dozen points reads as a coast and not as a polygon. */
        internal fun rounded(points: FloatArray): FloatArray {
            var line = points
            repeat(if (points.size > 400) 1 else 2) {
                val n = line.size / 2
                line = FloatArray(n * 4) { k ->
                    val i = k / 4
                    val near = if (k % 4 < 2) 0.75f else 0.25f
                    line[i * 2 + k % 2] * near + line[(i + 1) % n * 2 + k % 2] * (1 - near)
                }
            }
            return line
        }
    }
}
