package io.tripventory.compose.explore.map

import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import kotlin.math.pow

/** Tiles of the bundled world map. Pictures and lines: `scripts/atlas`, format: `docs/architecture/OFFLINE_ATLAS.md`. */
internal enum class AtlasKind(private val prefix: String, val grid: Int, val picture: Boolean) {
    WORLD_1("m", 1, true), WORLD_2("m", 2, true), WORLD_4("m", 4, true), WORLD_8("m", 8, true),
    /** Sea painted on under the land, and land painted on under the sea; the vector coast parts them. */
    SEA("s", 4, true), LAND("l", 16, true),
    LINES_FAR("v", 4, false), LINES_NEAR("v", 16, false), POINTS("p", 16, false);

    fun path(column: Int, row: Int): String =
        if (picture) "relief/$prefix$grid-$column-$row.webp" else "vector/$prefix$grid-$column-$row.bin"
}

internal data class AtlasKey(val kind: AtlasKind, val column: Int, val row: Int) {
    val path: String get() = kind.path(column, row)
}

internal const val ATLAS_TILE_EXTENT: Int = 16384
/** Runways are kept eight times finer, to about 20 m. */
internal const val ATLAS_RUNWAY_FINENESS: Int = 8
private const val CUT_MARGIN = 24

internal enum class AtlasLayer(val code: Int, val area: Boolean = false) {
    LAND(1, true), LAKE(2, true), ICE(3, true), TOWN(4, true),
    RIVER(5), BORDER(6), REGION(7), ROAD(8), RAIL(9), REEF(10);

    companion object { fun of(code: Int): AtlasLayer? = entries.firstOrNull { it.code == code } }
}

/** Natural look of a river or lake. The order is the code in the files; `scripts/data/water-tones.json` says which water has which. */
internal enum class WaterTone { BLUE, GREEN, EMERALD, MILKY, SILT, OCHRE, TEA, ROSE }

/** [widthM] is the estimated width of a river in metres, else 0. */
internal class AtlasShape(
    val layer: AtlasLayer, val rank: Int, val fill: Path?, val line: Path, val tone: WaterTone = WaterTone.BLUE, val widthM: Float = 0f,
)

/** Part of a course with one width. */
internal class AtlasReach(val widthM: Float, val path: Path)

/** Widths are stored in half octaves of metres. */
private fun widthOf(code: Int): Float = 2.0.pow(code / 2.0).toFloat()

internal class AtlasCity(val x: Float, val y: Float, val weight: Int, val capital: Boolean, val name: AtlasName)
internal class AtlasAirport(val x: Float, val y: Float, val rank: Int, val code: String)
internal class AtlasRunway(val x: Float, val y: Float, val endX: Float, val endY: Float, val widthM: Int)
internal class AtlasPeak(val x: Float, val y: Float, val rank: Int, val elevationM: Int, val name: AtlasName)

/** One name and the languages that say it differently. */
internal class AtlasName(val base: String, private val local: Map<String, String>) {
    fun of(language: String): String = local[language] ?: base
}

internal class AtlasPoints(
    val cities: List<AtlasCity>, val airports: List<AtlasAirport>, val runways: List<AtlasRunway>, val peaks: List<AtlasPeak>,
)

/** Name of a sea, range, desert or island. [x], [y] in the unit square of the world, [size] its rough width there. */
internal class AtlasLabel(val kind: Int, val rank: Int, val size: Float, val x: Float, val y: Float, val name: AtlasName)

/** Course of a river or shore of a lake from the collections; a single point when the source has no course. */
internal class AtlasWater(val ids: List<String>, val lake: Boolean, val tone: WaterTone, val reaches: List<AtlasReach>, val points: List<Pair<Float, Float>>)

internal const val ATLAS_WATER_UNITS: Float = 262144f
private val NAME_LANGUAGES = listOf("de", "en", "es", "fr", "it", "pl", "pt")

private class AtlasReader(private val bytes: ByteArray) {
    private var at = 4

    init {
        require(bytes.size > 4 && bytes.decodeToString(0, 4) == "TVA1") { "Not a file of the offline atlas" }
    }

    val finished: Boolean get() = at == bytes.size

    fun byte(): Int = bytes[at++].toInt() and 255

    fun number(): Int {
        var value = 0
        var shift = 0
        while (true) {
            val next = byte()
            value = value or ((next and 127) shl shift)
            if (next < 128) return value
            shift += 7
            require(shift < 35) { "Number too long in the offline atlas" }
        }
    }

    fun step(): Int = number().let { (it ushr 1) xor -(it and 1) }

    fun text(): String {
        val size = number()
        return bytes.decodeToString(at, at + size).also { at += size }
    }

    fun name(): AtlasName {
        val base = text()
        val mask = byte()
        if (mask == 0) return AtlasName(base, emptyMap())
        return AtlasName(base, NAME_LANGUAGES.filterIndexed { i, _ -> mask and (1 shl i) != 0 }.associateWith { text() })
    }

    fun shape(): IntArray {
        val count = number()
        var x = 0
        var y = 0
        return IntArray(count * 2).also { points ->
            for (i in 0 until count) {
                x += step()
                y += step()
                points[i * 2] = x
                points[i * 2 + 1] = y
            }
        }
    }

    fun uuid(): String {
        val hex = buildString(32) { repeat(16) { append(byte().toString(16).padStart(2, '0')) } }
        return "${hex.substring(0, 8)}-${hex.substring(8, 12)}-${hex.substring(12, 16)}-${hex.substring(16, 20)}-${hex.substring(20)}"
    }
}

/** True for an edge that exists only because the tile was cut there: it is no coast and no shore. */
internal fun isTileCut(ax: Int, ay: Int, bx: Int, by: Int): Boolean {
    fun outside(a: Int, b: Int) = a <= 1 - CUT_MARGIN && b <= 1 - CUT_MARGIN ||
        a >= ATLAS_TILE_EXTENT + CUT_MARGIN - 1 && b >= ATLAS_TILE_EXTENT + CUT_MARGIN - 1
    return outside(ax, bx) || outside(ay, by)
}

internal fun decodeAtlasLines(bytes: ByteArray): List<AtlasShape> {
    val reader = AtlasReader(bytes)
    val groups = reader.byte()
    val shapes = ArrayList<AtlasShape>(groups)
    repeat(groups) {
        val layer = requireNotNull(AtlasLayer.of(reader.byte())) { "Unknown layer in the offline atlas" }
        val kind = reader.byte()
        val water = layer == AtlasLayer.RIVER || layer == AtlasLayer.LAKE
        val widthM = if (layer == AtlasLayer.RIVER) widthOf(reader.byte()) else 0f
        val fill = if (layer.area) Path().apply { fillType = PathFillType.EvenOdd } else null
        val line = Path()
        repeat(reader.number()) {
            val p = reader.shape()
            fill?.trace(p, close = true)
            if (fill == null) line.trace(p, close = false) else line.shore(p)
        }
        shapes += if (water) AtlasShape(layer, kind and 15, fill, line, WaterTone.entries[kind shr 4], widthM) else AtlasShape(layer, kind, fill, line)
    }
    require(reader.finished) { "Unexpected data after the lines of the offline atlas" }
    return shapes
}

private fun Path.trace(p: IntArray, close: Boolean) {
    for (i in p.indices step 2) {
        if (i == 0) moveTo(p[0].toFloat(), p[1].toFloat()) else lineTo(p[i].toFloat(), p[i + 1].toFloat())
    }
    if (close && p.isNotEmpty()) close()
}

private fun Path.shore(p: IntArray) {
    var open = false
    val n = p.size / 2
    for (i in 0 until n) {
        val j = (i + 1) % n
        if (isTileCut(p[i * 2], p[i * 2 + 1], p[j * 2], p[j * 2 + 1])) {
            open = false
            continue
        }
        if (!open) moveTo(p[i * 2].toFloat(), p[i * 2 + 1].toFloat())
        open = true
        lineTo(p[j * 2].toFloat(), p[j * 2 + 1].toFloat())
    }
}

internal fun decodeAtlasPoints(bytes: ByteArray): AtlasPoints {
    val reader = AtlasReader(bytes)
    val cities = ArrayList<AtlasCity>()
    val airports = ArrayList<AtlasAirport>()
    val runways = ArrayList<AtlasRunway>()
    val peaks = ArrayList<AtlasPeak>()
    repeat(reader.byte()) {
        val layer = reader.byte()
        reader.byte()
        repeat(reader.number()) {
            val x = reader.number().toFloat()
            val y = reader.number().toFloat()
            when (layer) {
                20 -> cities += AtlasCity(x, y, reader.byte(), reader.byte() == 1, reader.name())
                21 -> airports += AtlasAirport(x, y, reader.byte(), reader.text())
                22 -> {
                    val fine = ATLAS_RUNWAY_FINENESS.toFloat()
                    runways += AtlasRunway(x / fine, y / fine, (x + reader.step()) / fine, (y + reader.step()) / fine, reader.byte())
                }
                23 -> peaks += AtlasPeak(x, y, reader.byte(), reader.number(), reader.name())
                else -> error("Unknown points in the offline atlas")
            }
        }
    }
    require(reader.finished) { "Unexpected data after the points of the offline atlas" }
    return AtlasPoints(cities, airports, runways, peaks)
}

internal fun decodeAtlasLabels(bytes: ByteArray): List<AtlasLabel> {
    val reader = AtlasReader(bytes)
    return List(reader.number()) {
        val kind = reader.byte()
        val rank = reader.byte()
        val size = reader.byte() / 1000f
        AtlasLabel(kind, rank, size, reader.number() / 65536f, reader.number() / 65536f, reader.name())
    }.also { require(reader.finished) { "Unexpected data after the labels of the offline atlas" } }
}

internal fun decodeAtlasWaters(bytes: ByteArray): List<AtlasWater> {
    val reader = AtlasReader(bytes)
    return List(reader.number()) {
        val look = reader.byte()
        val lake = look and 1 == 1
        val ids = List(reader.byte()) { reader.uuid() }
        val shapes = List(reader.number()) { (if (lake) 0 else reader.byte()) to reader.shape() }
        val points = shapes.filter { it.second.size == 2 }.map { (_, p) -> p[0].toFloat() to p[1].toFloat() }
        val lines = shapes.filter { it.second.size > 2 }
        // A lake is one shore with its islands, a river one path for each width.
        val reaches = lines.groupBy { it.first }.map { (code, group) ->
            AtlasReach(widthOf(code), Path().apply {
                fillType = PathFillType.EvenOdd
                group.forEach { trace(it.second, close = lake) }
            })
        }
        AtlasWater(ids, lake, WaterTone.entries[look shr 1], reaches, points)
    }.also { require(reader.finished) { "Unexpected data after the waters of the offline atlas" } }
}
