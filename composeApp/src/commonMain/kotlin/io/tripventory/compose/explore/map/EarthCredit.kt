package io.tripventory.compose.explore.map

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiStrings
import io.tripventory.shared.earth.EarthImageryDecision
import io.tripventory.shared.earth.EarthImageryKind
import kotlin.math.roundToLong

/** One credit line per source edition that currently contributes drawn pixels. */
internal data class EarthCreditEntry(
    val sourceId: String,
    val kind: EarthImageryKind,
    val credit: String,
    val host: String,
    val edition: String,
    val metersPerPixel: Double?,
    val captured: String?,
)

/** Credits follow pixels: callers pass only decisions of tiles that are decoded and on screen. */
internal fun creditsFor(drawn: Collection<EarthImageryDecision.Allowed>): List<EarthCreditEntry> =
    drawn.map { it.descriptor }
        .distinctBy { it.sourceId to it.edition }
        .sortedWith(compareBy({ it.sourceId }, { it.edition }))
        .map {
            EarthCreditEntry(
                sourceId = it.sourceId,
                kind = it.imageryKind,
                credit = it.credit,
                host = it.networkDestination,
                edition = it.edition,
                metersPerPixel = it.nativeMetersPerPixel.takeIf { value -> it.sourceId != SYNTHETIC_EARTH_SOURCE && value > 0.0 && value.isFinite() },
                captured = it.acquisitionInterval?.trim()?.takeIf { value -> value.isNotEmpty() },
            )
        }

/** Up to two decimals without locale-dependent formatting; larger values lose the fraction. */
internal fun formatMetersPerPixel(value: Double): String {
    if (value >= 10.0) return value.roundToLong().toString()
    val hundredths = (value * 100.0).roundToLong()
    val whole = hundredths / 100
    val fraction = (hundredths % 100).toString().padStart(2, '0').trimEnd('0')
    return if (fraction.isEmpty()) whole.toString() else "$whole.$fraction"
}

internal fun creditDetail(strings: UiStrings, entry: EarthCreditEntry): String = if (entry.sourceId == SYNTHETIC_EARTH_SOURCE) {
    "Generated locally · no geographic measurements"
} else listOfNotNull(
    strings.text(EarthLayerText.EDITION, entry.edition),
    entry.metersPerPixel?.let { strings.text(EarthLayerText.RESOLUTION, formatMetersPerPixel(it)) },
    entry.captured?.let { strings.text(EarthLayerText.CAPTURED, it) } ?: strings.text(EarthLayerText.DATE_UNKNOWN),
).joinToString(" · ")

internal fun creditKindText(strings: UiStrings, kind: EarthImageryKind): String =
    if (kind == EarthImageryKind.AERIAL) strings.text(EarthLayerText.AERIAL) else strings.text(EarthLayerText.SATELLITE_KIND)

/**
 * The one credit control every Earth surface reuses. It sits outside the map's marker viewport,
 * bottom sheet and navigation; it is absent when no imagery pixel is on screen.
 */
@Composable
internal fun EarthCredit(entries: List<EarthCreditEntry>, modifier: Modifier = Modifier) {
    if (entries.isEmpty()) return
    val strings = LocalUiStrings.current
    var open by remember { mutableStateOf(false) }
    var restoreFocus by remember { mutableStateOf(false) }
    val opener = remember { FocusRequester() }
    fun close() {
        restoreFocus = true
        open = false
    }
    // AlertDialog owns a separate focus scope. Restore the actual opener only
    // after that scope is removed, never on first composition. If the imagery
    // expires and this control disappears, the effect is cancelled with it.
    LaunchedEffect(open, restoreFocus) {
        if (!open && restoreFocus) {
            withFrameNanos { }
            withFrameNanos { }
            opener.requestFocus()
            restoreFocus = false
        }
    }
    TextButton(
        onClick = { open = true },
        modifier = modifier.focusRequester(opener).heightIn(min = 48.dp).testTag("earth-credit"),
    ) { DisableSelection { Text(strings.text(EarthLayerText.CREDIT_BUTTON), style = MaterialTheme.typography.labelMedium) } }
    if (open) {
        AlertDialog(
            onDismissRequest = ::close,
            title = { Text(strings.text(EarthLayerText.CREDIT_TITLE)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()).testTag("earth-credit-details")) {
                    entries.forEach { entry ->
                        Text(if (entry.sourceId == SYNTHETIC_EARTH_SOURCE) "Synthetic test image" else creditKindText(strings, entry.kind), style = MaterialTheme.typography.titleSmall)
                        Text(entry.credit, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            creditDetail(strings, entry),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            entry.host,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 12.dp),
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(if (entries.all { it.sourceId == SYNTHETIC_EARTH_SOURCE })
                        "Generated test image only. No external tile request."
                    else strings.text(EarthLayerText.PRIVACY), style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(onClick = ::close, modifier = Modifier.heightIn(min = 48.dp).testTag("earth-credit-close")) {
                    DisableSelection { Text(strings.text(EarthLayerText.CLOSE)) }
                }
            },
        )
    }
}
