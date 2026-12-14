package io.tripventory.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.compose.resources.readBundledResourceBytes
import kotlinx.coroutines.CancellationException
import kotlinx.datetime.LocalDate
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.jetbrains.compose.resources.decodeToImageBitmap

private const val BRAND_PACK = "files/catalogue/airline-brand-icons.tsv"
private val carrierDesignator = Regex("[A-Z0-9]{2}")

internal data class AirlineBrandPath(val fill: String, val rule: String, val path: String)
internal data class AirlineBrand(val firstYear: Int, val viewport: Int, val paths: List<AirlineBrandPath>)

internal fun parseAirlineBrands(raw: String): Map<String, AirlineBrand> {
    val lines = raw.lineSequence().filter { it.isNotBlank() }.toList()
    require(lines.firstOrNull() == "code\tfirst_year\tviewport\tfill\tfill_rule\tpath")
    val rows = lines.drop(1).map { line ->
        val fields = line.split('\t')
        require(fields.size == 6 && carrierDesignator.matches(fields[0]))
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
    return brands[identity.iata]?.takeIf { date.year >= it.firstYear }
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
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (bitmap != null || vector != null) {
            Surface(
                color = Color.White,
                shape = MaterialTheme.shapes.small,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.size(40.dp).testTag("flight-detail-airline-logo")
            ) {
                val imageModifier = Modifier.padding(7.dp)
                if (bitmap != null) {
                    Image(bitmap = bitmap, contentDescription = null, modifier = imageModifier)
                } else if (vector != null) {
                    Image(imageVector = vector, contentDescription = null, modifier = imageModifier)
                }
            }
        }
        Text(label, modifier = Modifier.weight(1f, fill = false).testTag("flight-detail-airline"))
    }
}
