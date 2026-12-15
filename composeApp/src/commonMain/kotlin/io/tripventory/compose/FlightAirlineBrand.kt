package io.tripventory.compose

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.tripventory.compose.resources.readBundledResourceBytes
import kotlinx.coroutines.CancellationException
import kotlinx.datetime.LocalDate
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.jetbrains.compose.resources.decodeToImageBitmap

internal data class AirlineInkBounds(val left: Int, val top: Int, val width: Int, val height: Int) {
    val aspect: Float get() = width.toFloat() / height
}

internal const val AIRLINE_INK_PACK = "files/catalogue/airline-brand-ink.tsv"

internal fun parseAirlineInkBounds(raw: String): Map<String, AirlineInkBounds> {
    val lines = raw.lineSequence().filter { it.isNotBlank() }.toList()
    require(lines.firstOrNull() == "mark_sha\tleft\ttop\twidth\theight")
    val rows = lines.drop(1).map { line ->
        val f = line.split('\t')
        require(f.size == 5 && Regex("[0-9a-f]{40}").matches(f[0]))
        val ink = AirlineInkBounds(f[1].toInt(), f[2].toInt(), f[3].toInt(), f[4].toInt())
        require(ink.left in 0..159 && ink.top in 0..159 && ink.width in 1..160 && ink.height in 1..160)
        require(ink.left + ink.width <= 160 && ink.top + ink.height <= 160)
        f[0] to ink
    }
    require(rows.map { it.first }.distinct().size == rows.size)
    return rows.toMap()
}


internal const val AIRLINE_TONE_PACK = "files/catalogue/airline-brand-tone.tsv"

internal enum class AirlineMatte(val code: String, val color: Color) {
    NONE("N", Color.Transparent),
    LIGHT("L", Color(0xFFB8C2D0)),
    DARK("D", Color(0xFF202A3E))
}

internal data class AirlineMarkTone(val dark: AirlineMatte, val light: AirlineMatte, val circular: Boolean) {
    fun matte(darkHeader: Boolean): AirlineMatte = if (darkHeader) dark else light
}

internal fun parseAirlineMarkTones(raw: String): Map<String, AirlineMarkTone> {
    val lines = raw.lineSequence().filter { it.isNotBlank() }.toList()
    require(lines.firstOrNull() == "mark_sha\tdark\tlight\tshape")
    fun matte(code: String): AirlineMatte = requireNotNull(AirlineMatte.entries.singleOrNull { it.code == code })
    val rows = lines.drop(1).map { line ->
        val f = line.split('\t')
        require(f.size == 4 && Regex("[0-9a-f]{40}").matches(f[0]))
        require(f[3] in setOf("original", "circle"))
        f[0] to AirlineMarkTone(matte(f[1]), matte(f[2]), f[3] == "circle")
    }
    require(rows.map { it.first }.distinct().size == rows.size)
    return rows.toMap()
}

/** A symbol uses a compact square; a wordmark gets horizontal space without stretching. */
internal fun airlineBadgeWidth(aspect: Float): Float =
    if (aspect >= 12f) 144f else if (aspect >= 1.8f) (aspect * 30f + 12f).coerceIn(56f, 112f) else 40f

// Thin original vector symbols need more ink at 1×; raster sizing remains density-qualified.
internal fun airlineVectorBadgeWidth(aspect: Float, vector: Boolean): Float =
    if (vector && aspect < 1.8f) 48f else airlineBadgeWidth(aspect)

internal data class AirlineBadgeOverride(
    val width: Float?, val height: Float?, val padding: Float?, val format: String,
    val darkBackground: Color?, val lightBackground: Color?, val matteRequired: String
)

internal fun parseAirlineBadgeOverrides(raw: String): Map<String, AirlineBadgeOverride> {
    val lines = raw.lineSequence().filter { it.isNotBlank() }.toList()
    require(lines.firstOrNull() == "mark_sha\twidth\theight\tpadding\tformat\tdark_bg\tlight_bg\tmatte_required")
    fun color(value: String): Color? = value.takeIf { it.isNotEmpty() }?.let {
        require(Regex("[0-9A-F]{8}").matches(it))
        Color(it.toLong(16))
    }
    val rows = lines.drop(1).map { line ->
        val f = line.split('\t')
        require(f.size == 8 && Regex("[0-9a-f]{40}").matches(f[0]))
        val width = f[1].takeIf { it.isNotEmpty() }?.toFloat()
        val height = f[2].takeIf { it.isNotEmpty() }?.toFloat()
        val padding = f[3].takeIf { it.isNotEmpty() }?.toFloat()
        require(f[4] in setOf("", "V", "R") && f[7] in setOf("", "N", "L", "D"))
        require((width == null && height == null && padding == null && f[4].isEmpty()) ||
            (width != null && width in 40f..144f && height != null && height in 40f..48f &&
                padding != null && padding in 4f..5f && f[4].isNotEmpty()))
        f[0] to AirlineBadgeOverride(width, height, padding, f[4], color(f[5]), color(f[6]), f[7])
    }
    require(rows.map { it.first }.distinct().size == rows.size)
    return rows.toMap()
}

internal data class AirlineBadgeStyle(val width: Float, val height: Float, val padding: Float, val background: Color)

internal fun airlineBadgeStyle(
    aspect: Float, vector: Boolean, matte: AirlineMatte, override: AirlineBadgeOverride?, darkHeader: Boolean
): AirlineBadgeStyle {
    val compact = vector && aspect < 1.8f
    val width = if (compact) 48f else airlineVectorBadgeWidth(aspect, vector)
    val height = if (compact) 48f else 40f
    val padding = if (compact) 4f else 5f
    val background = override?.takeIf { it.matteRequired.isEmpty() || it.matteRequired == matte.code }
        ?.let { if (darkHeader) it.darkBackground else it.lightBackground } ?: matte.color
    val geometry = override?.takeIf { it.format == if (vector) "V" else "R" }
    return AirlineBadgeStyle(geometry?.width ?: width, geometry?.height ?: height, geometry?.padding ?: padding, background)
}

internal fun airlineMarkStacks(available: Float, badge: Float, fontScale: Float): Boolean =
    available - badge - 10f < 120f * fontScale.coerceAtLeast(1f)

private data class LoadedAirlineArtwork(val sha: String, val vector: ImageVector?, val bitmap: ImageBitmap?, val highResolution: Boolean)

@OptIn(ExperimentalResourceApi::class)
@Composable
internal fun FlightAirlineBrandRow(carrier: ResolvedFlightCarrier, date: LocalDate?, label: String) {
    val metadata by produceState<AirlineArtworkMetadata?>(null, carrier.code, date) {
        value = FlightAirlineArtwork.load()
    }
    val raster = metadata?.let { reviewedAirlineRaster(it, carrier, date) }
    val quality = raster?.sha?.let { metadata?.quality?.get(it) }
    val loaded by produceState<LoadedAirlineArtwork?>(null, raster?.sha, quality) {
        value = null
        if (raster != null) {
            suspend fun <T> safely(load: suspend () -> T): T? = try {
                load()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            val vector = quality?.takeIf { it.vectorHash != null }?.let {
                safely { parseAirlineVector(readBundledResourceBytes(it.vectorPath).decodeToString()) }
            }
            // The archive is not bundled. Exactly one primary format is loaded; failure keeps the carrier name.
            if (quality?.vectorHash != null) {
                value = LoadedAirlineArtwork(raster.sha, vector, null, false)
            } else if (quality?.rasterHash != null) {
                val bitmap = safely { readBundledResourceBytes(quality.rasterPath).decodeToImageBitmap() }
                value = LoadedAirlineArtwork(raster.sha, null, bitmap, true)
            } else if (quality != null) {
                val bitmap = safely { readBundledResourceBytes(raster.path).decodeToImageBitmap() }
                value = LoadedAirlineArtwork(raster.sha, null, bitmap, false)
            }
        }
    }
    // Never paint a previous flight's image, even while a replacement is loading.
    val art = loaded?.takeIf { it.sha == raster?.sha }
    val bitmap = art?.bitmap
    val vector = art?.vector
    val originalInk = raster?.sha?.let { metadata?.ink?.get(it) }
    val ink = remember(bitmap, originalInk, art?.highResolution) {
        bitmap?.let { image ->
            // High-resolution variants are exported with transparent padding cropped at import.
            if (art?.highResolution == true) AirlineInkBounds(0, 0, image.width, image.height)
            else originalInk?.takeIf { it.left + it.width <= image.width && it.top + it.height <= image.height }
                ?: AirlineInkBounds(0, 0, image.width, image.height)
        }
    }
    val painter = remember(bitmap, ink) {
        if (bitmap != null && ink != null) BitmapPainter(bitmap, IntOffset(ink.left, ink.top), IntSize(ink.width, ink.height),
            filterQuality = FilterQuality.High) else null
    }
    val density = LocalDensity.current
    val fontScale = density.fontScale.coerceAtLeast(1f)
    val sourceWidth = ink?.width?.let { with(density) { it.toDp() } }
    val sourceHeight = ink?.height?.let { with(density) { it.toDp() } }
    val darkHeader = MaterialTheme.colorScheme.surfaceContainerLow.luminance() < 0.5f
    val tone = raster?.sha?.let { metadata?.tones?.get(it) }
    val matte = tone?.matte(darkHeader) ?: if (darkHeader) AirlineMatte.LIGHT else AirlineMatte.DARK
    val circular = tone?.circular == true && painter != null
    val badge = airlineBadgeStyle(originalInk?.aspect ?: 1f, vector != null, matte, raster?.sha?.let { metadata?.badgeOverrides?.get(it) }, darkHeader)
    BoxWithConstraints {
        val badgeWidth = minOf(badge.width.dp, maxWidth)
        val hasMark = painter != null || vector != null
        // At large font sizes or very narrow widths, wrap the whole mark/name layout
        // instead of shrinking the brand to illegibility or squeezing the name.
        val stack = hasMark && airlineMarkStacks(maxWidth.value, badgeWidth.value, fontScale)
        if (stack) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                AirlineBrandBadge(painter, vector, badgeWidth, badge.height.dp, badge.padding.dp, badge.background, circular, sourceWidth, sourceHeight)
                AirlineBrandName(carrier.name, label)
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (hasMark) AirlineBrandBadge(painter, vector, badgeWidth, badge.height.dp, badge.padding.dp, badge.background, circular, sourceWidth, sourceHeight)
                AirlineBrandName(carrier.name, label, Modifier.weight(1f, fill = false))
            }
        }
    }
}

@Composable
private fun AirlineBrandBadge(
    painter: Painter?, vector: ImageVector?, width: Dp, height: Dp, padding: Dp, background: Color,
    circular: Boolean, sourceWidth: Dp?, sourceHeight: Dp?
) {
    Surface(
        color = background,
        shape = MaterialTheme.shapes.small,
        modifier = Modifier.width(width).height(height).testTag("flight-detail-airline-logo")
    ) {
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
            val modifier = Modifier.clipToBounds().let { if (circular) it.clip(CircleShape) else it }
            if (painter != null && sourceWidth != null && sourceHeight != null) {
                Image(painter = painter, contentDescription = null,
                    modifier = modifier.sizeIn(maxWidth = sourceWidth, maxHeight = sourceHeight).fillMaxSize())
            } else if (vector != null) {
                Image(imageVector = vector, contentDescription = null, modifier = modifier.fillMaxSize())
            }
        }
    }
}

@Composable
private fun AirlineBrandName(name: String, label: String, modifier: Modifier = Modifier) {
    Text(
        name,
        style = MaterialTheme.typography.titleSmall,
        modifier = modifier.testTag("flight-detail-airline").semantics { contentDescription = label }
    )
}
