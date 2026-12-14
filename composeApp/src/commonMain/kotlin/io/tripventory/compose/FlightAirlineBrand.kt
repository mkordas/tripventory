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
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.compose.resources.readBundledResourceBytes
import kotlinx.coroutines.CancellationException
import kotlinx.datetime.LocalDate

private const val BRAND_PACK = "files/catalogue/airline-brand-icons.tsv"
private val carrierDesignator = Regex("[A-Z0-9]{2}")
private val numberedFlight = Regex("([A-Z0-9]{2})\\s*[0-9]{1,4}[A-Z]?")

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

/** Identify the displayed carrier only, not a guessed operating carrier or a recycled historical code. */
internal fun airlineBrandCode(carrierCode: String?, flightNumber: String): String? {
    val explicit = carrierCode?.trim()?.uppercase()
    if (!explicit.isNullOrEmpty()) return explicit.takeIf { carrierDesignator.matches(it) && it.any { c -> c in 'A'..'Z' } }
    return numberedFlight.matchEntire(flightNumber.trim().uppercase())?.groupValues?.get(1)
        ?.takeIf { it.any { c -> c in 'A'..'Z' } }
}

internal fun airlineBrandFor(
    brands: Map<String, AirlineBrand>, carrierCode: String?, flightNumber: String, departureLocal: String?
): AirlineBrand? {
    val date = departureLocal ?: return null
    if (date.length != 10 && date.getOrNull(10) != 'T') return null
    val year = runCatching { LocalDate.parse(date.take(10)).year }.getOrNull() ?: return null
    if (year !in 1900..2200) return null
    val code = airlineBrandCode(carrierCode, flightNumber) ?: return null
    return brands[code]?.takeIf { year >= it.firstYear }
}

private fun AirlineBrand.vector(): ImageVector {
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

@Composable
internal fun FlightAirlineBrandRow(
    carrierCode: String?, flightNumber: String, departureLocal: String?, label: String
) {
    val brands by produceState(emptyMap<String, AirlineBrand>()) {
        value = try {
            parseAirlineBrands(readBundledResourceBytes(BRAND_PACK).decodeToString())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyMap()
        }
    }
    val brand = airlineBrandFor(brands, carrierCode, flightNumber, departureLocal)
    val vector = remember(brand) { brand?.let { runCatching { it.vector() }.getOrNull() } }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (vector != null) {
            // Fixed neutral backing preserves the original mark in both app themes.
            Surface(
                color = Color.White,
                shape = MaterialTheme.shapes.small,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.size(40.dp)
            ) {
                Image(
                    imageVector = vector,
                    contentDescription = null, // The adjacent name already identifies the carrier.
                    modifier = Modifier.padding(7.dp).testTag("flight-detail-airline-logo")
                )
            }
        }
        Text(label, modifier = Modifier.weight(1f, fill = false).testTag("flight-detail-airline"))
    }
}
