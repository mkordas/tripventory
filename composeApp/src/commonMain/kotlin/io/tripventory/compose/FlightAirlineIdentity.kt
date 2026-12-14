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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.compose.resources.Res
import io.tripventory.compose.resources.airline_mark_af
import io.tripventory.compose.resources.airline_mark_ay
import io.tripventory.compose.resources.airline_mark_dl
import io.tripventory.compose.resources.airline_mark_kl
import io.tripventory.compose.resources.airline_mark_lo
import io.tripventory.compose.resources.airline_mark_lx
import io.tripventory.compose.resources.airline_mark_u2
import kotlinx.datetime.LocalDate
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

private val iataCarrierCode = Regex("[A-Z0-9]{2}")
private val numberedIataFlight = Regex("([A-Z0-9]{2})\\s*[0-9]{1,4}[A-Z]?")

/** Current reference mark for the displayed carrier, not historical branding or operating-carrier evidence. */
internal fun flightAirlineMarkResource(
    carrierCode: String?,
    flightNumber: String,
    departureLocal: String?
): DrawableResource? {
    val date = departureLocal?.take(10)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    if (date == null || date.year < 2010) return null
    val code = if (carrierCode.isNullOrBlank()) {
        numberedIataFlight.matchEntire(flightNumber.trim().uppercase())?.groupValues?.get(1)
    } else {
        carrierCode.trim().uppercase()
    } ?: return null
    if (!iataCarrierCode.matches(code) || code.none { it in 'A'..'Z' }) return null
    // Explicit bindings keep unreviewed additions out of the flight UI.
    return when (code) {
        "AF" -> Res.drawable.airline_mark_af
        "AY" -> Res.drawable.airline_mark_ay
        "DL" -> Res.drawable.airline_mark_dl
        "KL" -> Res.drawable.airline_mark_kl
        "LO" -> Res.drawable.airline_mark_lo
        "LX" -> Res.drawable.airline_mark_lx
        "U2" -> Res.drawable.airline_mark_u2
        else -> null
    }
}

@Composable
internal fun FlightAirlineIdentity(
    label: String,
    carrierCode: String?,
    flightNumber: String,
    departureLocal: String?
) {
    val mark = flightAirlineMarkResource(carrierCode, flightNumber, departureLocal)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (mark != null) {
            // A neutral white substrate preserves the original brand colors in both themes.
            Surface(
                modifier = Modifier.size(40.dp),
                shape = MaterialTheme.shapes.small,
                color = Color.White,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Image(
                    painter = painterResource(mark),
                    contentDescription = null, // the adjacent text is the accessible name
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.padding(7.dp).testTag("flight-detail-airline-mark")
                )
            }
        }
        Text(label, modifier = Modifier.weight(1f, fill = false).testTag("flight-detail-airline"))
    }
}
