package io.tripventory.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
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

private const val BRAND_PACK = "files/catalogue/airline-brand-icons.tsv"
private val brandSlug = Regex("[a-z0-9-]+")

internal data class AirlineBrandPath(val fill: String, val rule: String, val path: String)
internal data class AirlineBrand(val firstYear: Int, val viewport: Int, val paths: List<AirlineBrandPath>)

internal fun parseAirlineBrands(raw: String): Map<String, AirlineBrand> {
    val lines = raw.lineSequence().filter { it.isNotBlank() }.toList()
    require(lines.firstOrNull() == "slug\tfirst_year\tviewport\tfill\tfill_rule\tpath")
    val rows = lines.drop(1).map { line ->
        val fields = line.split('\t')
        require(fields.size == 6 && brandSlug.matches(fields[0]))
        val year = fields[1].toInt()
        val viewport = fields[2].toInt()
        require(year in 1900..2200 && viewport in setOf(24, 64) && Regex("#[0-9a-f]{6}").matches(fields[3]))
        require(fields[4] == "nonzero" || fields[4] == "evenodd")
        require(fields[5].isNotBlank() && fields[5].length <= 32000)
        Triple(fields[0], year to viewport, AirlineBrandPath(fields[3], fields[4], fields[5]))
    }
    return rows.groupBy { it.first }.mapValues { (_, parts) ->
        val (year, viewport) = parts.first().second
        require(parts.all { it.second == (year to viewport) })
        AirlineBrand(year, viewport, parts.map { it.third })
    }
}

/** Existing draft vectors remain limited to the seven reviewed-source pilot identities. */
internal fun airlineBrandFor(
    brands: Map<String, AirlineBrand>, carrier: ResolvedFlightCarrier, date: LocalDate?
): AirlineBrand? {
    val identity = carrier.identity ?: return null
    if (date == null || !identity.existsIn(date.year) || (identity.brandSince != null && date.year < identity.brandSince)) return null
    return brands[identity.slug]?.takeIf { date.year >= it.firstYear }
}

internal fun AirlineBrand.vector(): ImageVector {
    val builder = ImageVector.Builder("AirlineBrand", 24.dp, 24.dp, viewport.toFloat(), viewport.toFloat())
    paths.forEach { part ->
        builder.addPath(
            pathData = PathParser().parsePathString(part.path).toNodes(),
            pathFillType = if (part.rule == "evenodd") PathFillType.EvenOdd else PathFillType.NonZero,
            fill = SolidColor(Color(0xff000000L or part.fill.removePrefix("#").toLong(16)))
        )
    }
    return builder.build()
}

internal data class AirlineInkBounds(val left: Int, val top: Int, val width: Int, val height: Int) {
    val aspect: Float get() = width.toFloat() / height
}

internal fun airlineInkBounds(width: Int, height: Int, isVisible: (Int, Int) -> Boolean): AirlineInkBounds? {
    var left = width
    var top = height
    var right = -1
    var bottom = -1
    for (y in 0 until height) for (x in 0 until width) {
        if (isVisible(x, y)) {
            left = minOf(left, x)
            top = minOf(top, y)
            right = maxOf(right, x)
            bottom = maxOf(bottom, y)
        }
    }
    return if (right < left || bottom < top) null else AirlineInkBounds(left, top, right - left + 1, bottom - top + 1)
}

/** A symbol uses a compact square; a wordmark gets horizontal space without stretching. */
internal fun airlineBadgeWidth(aspect: Float): Float =
    if (aspect >= 1.8f) (aspect * 30f + 12f).coerceIn(56f, 112f) else 40f

private fun ImageBitmap.inkBounds(): AirlineInkBounds = runCatching {
    val pixels = toPixelMap()
    airlineInkBounds(width, height) { x, y -> pixels[x, y].alpha > 0f }
}.getOrNull() ?: AirlineInkBounds(0, 0, width, height)

@OptIn(ExperimentalResourceApi::class)
@Composable
internal fun FlightAirlineBrandRow(carrier: ResolvedFlightCarrier, date: LocalDate?, label: String) {
    val brands by produceState(emptyMap<String, AirlineBrand>()) {
        value = try {
            parseAirlineBrands(readBundledResourceBytes(BRAND_PACK).decodeToString())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyMap()
        }
    }
    val rasters by produceState(emptyMap<String, AirlineRaster>()) {
        value = try {
            parseAirlineRasters(readBundledResourceBytes(AIRLINE_RASTER_PACK).decodeToString())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyMap()
        }
    }
    val raster = airlineRasterFor(rasters, carrier, date)
    val decoded by produceState<Pair<String, ImageBitmap>?>(null, raster?.path) {
        value = null
        if (raster != null) {
            value = try {
                raster.path to readBundledResourceBytes(raster.path).decodeToImageBitmap()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
        }
    }
    // A previous flight's async bitmap cannot appear for the new carrier.
    val bitmap = decoded?.takeIf { it.first == raster?.path }?.second
    val brand = airlineBrandFor(brands, carrier, date)
    val vector = remember(brand) { brand?.let { runCatching { it.vector() }.getOrNull() } }
    val ink = remember(bitmap) { bitmap?.inkBounds() }
    val painter = remember(bitmap, ink) {
        if (bitmap != null && ink != null) {
            BitmapPainter(bitmap, IntOffset(ink.left, ink.top), IntSize(ink.width, ink.height))
        } else null
    }
    val desiredWidth = airlineBadgeWidth(ink?.aspect ?: 1f).dp
    val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    BoxWithConstraints {
        val badgeWidth = minOf(desiredWidth, maxWidth)
        val hasMark = painter != null || vector != null
        // At large font sizes or very narrow widths, wrap the whole mark/name layout
        // instead of shrinking the brand to illegibility or squeezing the name.
        val stack = hasMark && maxWidth - badgeWidth - 10.dp < 120.dp * fontScale
        if (stack) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                AirlineBrandBadge(painter, vector, badgeWidth)
                AirlineBrandName(carrier.name, label)
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (hasMark) AirlineBrandBadge(painter, vector, badgeWidth)
                AirlineBrandName(carrier.name, label, Modifier.weight(1f, fill = false))
            }
        }
    }
}

@Composable
private fun AirlineBrandBadge(painter: Painter?, vector: ImageVector?, width: Dp) {
    Surface(
        color = Color.White,
        shape = MaterialTheme.shapes.small,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.width(width).height(40.dp).testTag("flight-detail-airline-logo")
    ) {
        val modifier = Modifier.fillMaxSize().padding(5.dp)
        if (painter != null) {
            Image(painter = painter, contentDescription = null, modifier = modifier)
        } else if (vector != null) {
            Image(imageVector = vector, contentDescription = null, modifier = modifier)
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
