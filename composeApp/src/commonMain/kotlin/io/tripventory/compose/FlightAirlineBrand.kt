package io.tripventory.compose

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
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
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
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

internal data class AirlineBadgeStyle(val width: Float, val height: Float, val padding: Float, val background: Color)

internal fun airlineMarkStacks(available: Float, badge: Float, fontScale: Float): Boolean =
    available - badge - 10f < 120f * fontScale.coerceAtLeast(1f)

// If physical source pixels limit a wide raster, reduce the backing with the ink.
// Qualified marks at their nominal density retain exactly the requested badge.
internal fun airlineSourceLimitedBadgeWidth(
    badge: AirlineBadgeStyle, sourceWidth: Float?, sourceHeight: Float?
): Float {
    if (sourceWidth == null || sourceHeight == null || sourceWidth <= sourceHeight || sourceHeight <= 0f) return badge.width
    val inset = 2f * badge.padding
    val scale = minOf((badge.width - inset) / sourceWidth, (badge.height - inset) / sourceHeight)
    return if (scale > 1f) minOf(badge.width, (sourceWidth + inset).coerceAtLeast(badge.height)) else badge.width
}

private data class LoadedAirlineArtwork(val sha: String, val vector: ImageVector?, val bitmap: ImageBitmap?, val highResolution: Boolean)

@OptIn(ExperimentalResourceApi::class)
@Composable
internal fun FlightAirlineBrandRow(carrier: ResolvedFlightCarrier, date: LocalDate?, label: String) {
    val disconnected by OfflineMode.disconnected.collectAsState()
    val metadata by produceState<Map<String, AirlineArtworkMark>?>(null, carrier.code, date, disconnected) {
        if (!disconnected && !OfflineMode.disconnected.value) value = FlightAirlineArtwork.load()
    }
    val raster = airlineRasterFor(carrier, date)
    val mark = raster?.sha?.let { metadata?.get(it) }
    val loaded by produceState<LoadedAirlineArtwork?>(null, raster?.sha, mark, disconnected) {
        if (value?.sha != raster?.sha || value?.let { it.vector == null && it.bitmap == null } == true) value = null
        if (mark != null && value == null && !disconnected && !OfflineMode.disconnected.value) {
            suspend fun <T> safely(load: suspend () -> T): T? = try {
                load()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            // The archive is not bundled. Exactly one primary format is loaded.
            if (mark.format == AirlineMarkFormat.V) {
                val vector = safely { parseAirlineVector(readBundledResourceBytes(mark.path).decodeToString()) }
                if (vector != null && !OfflineMode.disconnected.value) value = LoadedAirlineArtwork(mark.sha, vector, null, false)
            } else {
                val bitmap = safely { readBundledResourceBytes(mark.path).decodeToImageBitmap() }
                if (bitmap != null && !OfflineMode.disconnected.value) value = LoadedAirlineArtwork(mark.sha, null, bitmap, mark.format == AirlineMarkFormat.H)
            }
        }
    }
    // Never paint a previous flight's image, even while a replacement is loading.
    val art = loaded?.takeIf { it.sha == raster?.sha }
    val bitmap = art?.bitmap
    val vector = art?.vector
    val originalInk = mark?.ink
    val ink = remember(bitmap, originalInk, art?.highResolution) {
        bitmap?.let { image ->
            // High-resolution variants are exported with transparent padding cropped at import.
            if (art?.highResolution == true) AirlineInkBounds(0, 0, image.width, image.height)
            else originalInk?.takeIf { it.left + it.width <= image.width && it.top + it.height <= image.height }
                ?: AirlineInkBounds(0, 0, image.width, image.height)
        }
    }
    val density = LocalDensity.current
    val fontScale = density.fontScale.coerceAtLeast(1f)
    val sourceWidth = ink?.width?.let { with(density) { it.toDp() } }
    val sourceHeight = ink?.height?.let { with(density) { it.toDp() } }
    val darkHeader = MaterialTheme.colorScheme.surfaceContainerLow.luminance() < 0.5f
    val circular = mark?.circular == true && bitmap != null
    val badge = mark?.badge(darkHeader) ?: AirlineBadgeStyle(40f, 40f, 5f, Color.Transparent)
    BoxWithConstraints {
        val badgeWidth = minOf(airlineSourceLimitedBadgeWidth(badge, sourceWidth?.value, sourceHeight?.value).dp, maxWidth)
        val hasMark = bitmap != null || vector != null
        // At large font sizes or very narrow widths, wrap the whole mark/name layout
        // instead of shrinking the brand to illegibility or squeezing the name.
        val stack = hasMark && airlineMarkStacks(maxWidth.value, badgeWidth.value, fontScale)
        if (stack) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                AirlineBrandBadge(bitmap, ink, vector, badgeWidth, badge.height.dp, badge.padding.dp, badge.background, circular)
                AirlineBrandName(carrier.name, label)
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (hasMark) AirlineBrandBadge(bitmap, ink, vector, badgeWidth, badge.height.dp, badge.padding.dp, badge.background, circular)
                AirlineBrandName(carrier.name, label, Modifier.weight(1f, fill = false))
            }
        }
    }
}

@Composable
private fun AirlineBrandBadge(
    bitmap: ImageBitmap?, ink: AirlineInkBounds?, vector: ImageVector?, width: Dp, height: Dp, padding: Dp,
    background: Color, circular: Boolean
) {
    Surface(
        color = background,
        shape = MaterialTheme.shapes.small,
        modifier = Modifier.width(width).height(height).testTag("flight-detail-airline-logo")
    ) {
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
            val modifier = Modifier.clipToBounds().let { if (circular) it.clip(CircleShape) else it }
            if (bitmap != null && ink != null) {
                val density = LocalDensity.current
                val available = with(density) {
                    IntSize((width.roundToPx() - 2 * padding.roundToPx()).coerceAtLeast(1),
                        (height.roundToPx() - 2 * padding.roundToPx()).coerceAtLeast(1))
                }
                val target = airlineRasterFit(IntSize(ink.width, ink.height), available)
                val painter = remember(bitmap, ink, target) {
                    BitmapPainter(prefilterAirlineRaster(bitmap, ink, target), filterQuality = FilterQuality.None)
                }
                // Place the already filtered physical pixels 1:1, including on 1x Wasm.
                Image(painter = painter, contentDescription = null, contentScale = ContentScale.None,
                    modifier = modifier.size(with(density) { target.width.toDp() }, with(density) { target.height.toDp() }))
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
