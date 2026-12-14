package io.tripventory.compose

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

private const val BRAND_PACK = "files/catalogue/airline-brand-icons.tsv"
private val carrierDesignator = Regex("[A-Z0-9]{2}")
private val numberedFlight = Regex("([A-Z0-9]{2})[0-9]+[A-Z]?")

internal data class AirlineBrandPath(val fill: String, val rule: String, val path: String)
internal data class AirlineBrand(val firstYear: Int, val paths: List<AirlineBrandPath>)

internal fun parseAirlineBrands(raw: String): Map<String, AirlineBrand> {
    val lines = raw.lineSequence().filter { it.isNotBlank() }.toList()
    require(lines.firstOrNull() == "code\tfirst_year\tfill\tfill_rule\tpath")
    val rows = lines.drop(1).map { line ->
        val fields = line.split('\t')
        require(fields.size == 5 && carrierDesignator.matches(fields[0]))
        val year = fields[1].toInt()
        require(year in 1900..2200 && Regex("#[0-9a-f]{6}").matches(fields[2]))
        require(fields[3] == "nonzero" || fields[3] == "evenodd")
        require(fields[4].isNotBlank() && fields[4].length <= 32000)
        Triple(fields[0], year, AirlineBrandPath(fields[2], fields[3], fields[4]))
    }
    return rows.groupBy { it.first }.mapValues { (_, parts) ->
        val year = parts.first().second
        require(parts.all { it.second == year })
        AirlineBrand(year, parts.map { it.third })
    }
}

/** Identify the displayed carrier only, not a guessed operating carrier or a recycled historical code. */
internal fun airlineBrandCode(carrierCode: String?, flightNumber: String): String? {
    val explicit = carrierCode?.trim()?.uppercase()
    if (!explicit.isNullOrEmpty()) return explicit.takeIf(carrierDesignator::matches)
    return numberedFlight.matchEntire(flightNumber.trim().uppercase())?.groupValues?.get(1)
}

internal fun airlineBrandFor(
    brands: Map<String, AirlineBrand>, carrierCode: String?, flightNumber: String, departureLocal: String?
): AirlineBrand? {
    val date = departureLocal ?: return null
    val year = date.take(4).toIntOrNull() ?: return null
    if (date.getOrNull(4) != '-' || year !in 1900..2200) return null
    val code = airlineBrandCode(carrierCode, flightNumber) ?: return null
    return brands[code]?.takeIf { year >= it.firstYear }
}

private fun AirlineBrand.vector(): ImageVector {
    val builder = ImageVector.Builder("AirlineBrand", 24.dp, 24.dp, 24f, 24f)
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
            Surface(color = Color.White, shape = MaterialTheme.shapes.small, modifier = Modifier.size(32.dp)) {
                Image(
                    imageVector = vector,
                    contentDescription = null, // The adjacent name already identifies the carrier.
                    modifier = Modifier.padding(4.dp).testTag("flight-detail-airline-logo")
                )
            }
        }
        Text(label, modifier = Modifier.weight(1f, fill = false).testTag("flight-detail-airline"))
    }
}
