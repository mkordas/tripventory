package io.tripventory.compose

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp
import io.tripventory.compose.resources.readBundledResourceBytes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal const val AIRLINE_ARTWORK_PACK = "files/catalogue/airline-artwork.tsv"
private val artworkSha = Regex("[0-9a-f]{40}")

internal enum class AirlineMarkFormat { V, H, B }

internal data class AirlineArtworkMark(
    val sha: String, val format: AirlineMarkFormat, val ink: AirlineInkBounds,
    val darkBackground: Color, val lightBackground: Color, val circular: Boolean,
    val badgeWidth: Float, val badgeHeight: Float, val padding: Float
) {
    val path: String get() = when (format) {
        AirlineMarkFormat.V -> "files/catalogue/airline-vectors/$sha.tsv"
        AirlineMarkFormat.H -> "files/catalogue/airline-hd/$sha.png"
        AirlineMarkFormat.B -> "files/catalogue/airline-marks/$sha.png"
    }

    fun badge(darkHeader: Boolean) = AirlineBadgeStyle(
        badgeWidth, badgeHeight, padding, if (darkHeader) darkBackground else lightBackground
    )
}

/** Compact runtime projection. Exact source/derivative hashes are checked at build time. */
internal fun parseAirlineArtwork(raw: String): Map<String, AirlineArtworkMark> {
    val lines = raw.lineSequence().filter { it.isNotBlank() }.toList()
    require(lines.firstOrNull() == "mark_sha\tformat\tleft\ttop\twidth\theight\tdark_bg\tlight_bg\tshape\tbadge_width\tbadge_height\tpadding")
    fun color(value: String): Color {
        require(Regex("[0-9A-F]{8}").matches(value))
        return Color(value.toLong(16))
    }
    val rows = lines.drop(1).map { line ->
        val f = line.split('\t')
        require(f.size == 12 && artworkSha.matches(f[0]))
        val ink = AirlineInkBounds(f[2].toInt(), f[3].toInt(), f[4].toInt(), f[5].toInt())
        require(ink.left in 0..159 && ink.top in 0..159 && ink.width in 1..160 && ink.height in 1..160)
        require(ink.left + ink.width <= 160 && ink.top + ink.height <= 160)
        require(f[8] in setOf("original", "circle"))
        val width = f[9].toFloat()
        val height = f[10].toFloat()
        val padding = f[11].toFloat()
        require(width in 40f..144f && height in 40f..56f && padding in 4f..5f)
        AirlineArtworkMark(f[0], AirlineMarkFormat.valueOf(f[1]), ink, color(f[6]), color(f[7]),
            f[8] == "circle", width, height, padding)
    }
    require(rows.map { it.sha }.distinct().size == rows.size)
    return rows.associateBy { it.sha }
}

/** Strict, flattened solid-fill SVG path subset; unsupported geometry stays in the raster fallback. */
internal fun parseAirlineVector(raw: String): ImageVector {
    val lines = raw.lineSequence().filter { it.isNotBlank() }.toList()
    require(lines.size >= 3 && lines[0] == "width\theight\tx\ty")
    val bounds = lines[1].split('\t').map(String::toFloat)
    require(bounds.size == 4 && bounds.all { it.isFinite() && kotlin.math.abs(it) <= 100000f })
    val (width, height, x, y) = bounds
    require(width > 0 && height > 0 && lines[2] == "fill\tfill_rule\tpath" && lines.size > 3)
    val builder = ImageVector.Builder("AirlineMark", 30.dp, (30 * height / width).dp, width, height)
    builder.addGroup(translationX = -x, translationY = -y)
    lines.drop(3).forEach { line ->
        val f = line.split('\t')
        require(f.size == 3 && Regex("#[0-9a-f]{6}").matches(f[0]) &&
            f[1] in setOf("nonzero", "evenodd") && f[2].length in 1..32000)
        builder.addPath(
            pathData = PathParser().parsePathString(f[2]).toNodes(),
            pathFillType = if (f[1] == "evenodd") PathFillType.EvenOdd else PathFillType.NonZero,
            fill = SolidColor(Color(0xff000000L or f[0].removePrefix("#").toLong(16)))
        )
    }
    builder.clearGroup()
    return builder.build()
}

/** Atomic, retryable metadata cache: no repeated table parse per flight and no eager bitmap loading. */
internal object FlightAirlineArtwork {
    private val lock = Mutex()
    private var cached: Map<String, AirlineArtworkMark>? = null

    suspend fun load(): Map<String, AirlineArtworkMark>? = lock.withLock {
        cached?.let { return@withLock it }
        if (OfflineMode.disconnected.value) return@withLock null
        try {
            parseAirlineArtwork(readBundledResourceBytes(AIRLINE_ARTWORK_PACK).decodeToString()).also { cached = it }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }
}
