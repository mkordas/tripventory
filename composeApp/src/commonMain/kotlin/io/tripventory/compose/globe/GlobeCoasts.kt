package io.tripventory.compose.globe

import io.tripventory.compose.map.WorldMapRing
import io.tripventory.compose.resources.readBundledResourceBytes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Coasts and land borders (Natural Earth 1:10m, `scripts/globe/build-coasts.py`) for pictures from so low that the photograph of the
 * whole Earth is only a blur. Read only when a film goes that close.
 */
internal class GlobeCoasts internal constructor(islands: List<FloatArray>, squares: List<FloatArray>, borders: List<FloatArray>) {
    /** What stands in the picture. Edges of [land] that are only cuts between two squares are not coast. */
    class Near(val islands: List<GlobeRing>, val land: List<GlobeRing>, val borders: List<List<GlobeVector>>)

    private class Shape<T : Any>(val points: FloatArray, private val make: (FloatArray) -> T?) {
        private val center: GlobeVector
        private val radius: Double
        init {
            val lon = points.filterIndexed { i, _ -> i % 2 == 0 }
            val lat = points.filterIndexed { i, _ -> i % 2 == 1 }
            center = GlobeVector.of((lat.min() + lat.max()) / 2.0, (lon.min() + lon.max()) / 2.0)
            radius = lon.indices.maxOf { GlobeVector.angle(center, GlobeVector.of(lat[it].toDouble(), lon[it].toDouble())) }
        }
        /** Built when first seen. Several workers may build the same one; the results are equal. */
        private var built: T? = null
        fun near(target: GlobeVector, reach: Double): T? = if (GlobeVector.angle(center, target) - radius > reach) null else built ?: make(points)?.also { built = it }
    }

    private val islands = islands.map { points -> Shape(points) { GlobeRings.build(ring(rounded(it))) } }
    private val squares = squares.map { points -> Shape(points) { GlobeRings.build(ring(it), SQUARE) } }
    private val borders = borders.map { points -> Shape(points) { p -> List(p.size / 2) { GlobeVector.of(p[it * 2 + 1].toDouble(), p[it * 2].toDouble()) } } }
    val size: Int get() = islands.size + squares.size + borders.size

    fun near(view: GlobeView): Near {
        val reach = view.pose.range * REACH
        fun <T : Any> List<Shape<T>>.here() = mapNotNull { it.near(view.pose.target, reach) }
        return Near(islands.here(), squares.here(), borders.here())
    }

    companion object {
        private const val REACH = 7.0
        /** Sides of the squares in degrees, as in the script. */
        private const val SQUARE = 4

        /** Opacity of the drawn coasts at this distance: none in a view of a continent, all of it among islands. */
        fun alpha(range: Double): Float = ((FROM - range) / (FROM - FULL)).coerceIn(0.0, 1.0).toFloat()
        const val FROM = 0.24
        private const val FULL = 0.13

        private var loaded: GlobeCoasts? = null

        /** Null when they cannot be read: the picture of the Earth stays as it is. */
        suspend fun load(): GlobeCoasts? = loaded ?: try {
            val bytes = readBundledResourceBytes("files/globe/coasts.bin")
            withContext(Dispatchers.Default) { decode(bytes) }.also { loaded = it }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        }

        private fun ring(points: FloatArray): WorldMapRing {
            val lon = points.filterIndexed { i, _ -> i % 2 == 0 }
            val lat = points.filterIndexed { i, _ -> i % 2 == 1 }
            return WorldMapRing("", points, lon.min(), lon.max(), lat.min(), lat.max())
        }

        internal fun decode(bytes: ByteArray): GlobeCoasts = shapes(bytes).let { (islands, squares, borders) -> GlobeCoasts(islands, squares, borders) }

        /** Islands, squares of land and borders, each a row of longitudes and latitudes. */
        internal fun shapes(bytes: ByteArray): List<List<FloatArray>> {
            require(bytes.size > 10 && bytes.decodeToString(0, 4) == "TVC2") { "Not a file of coasts" }
            var at = 4
            fun byte() = bytes[at++].toInt() and 255
            fun short() = byte() or (byte() shl 8)
            fun number(): Int {
                var value = 0
                var shift = 0
                while (true) { val next = byte(); value = value or ((next and 127) shl shift); if (next < 128) break; shift += 7 }
                return value
            }
            fun step() = number().let { (it ushr 1) xor -(it and 1) }
            fun list(): List<FloatArray> {
                val entries = short()
                val units = short().toDouble()
                return List(entries) {
                    var x = 0
                    var y = 0
                    val count = number()
                    FloatArray(count * 2).also { points ->
                        for (i in 0 until count) {
                            x += step()
                            y += step()
                            points[i * 2] = (x / units).toFloat()
                            points[i * 2 + 1] = (y / units).toFloat()
                        }
                    }
                }
            }
            return listOf(list(), list(), list()).also { require(at == bytes.size) { "Unexpected data after the coasts" } }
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
