package io.tripventory.compose.explore

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.flight.journey.UiTextFlightJourney
import io.tripventory.compose.resources.Res
import io.tripventory.compose.resources.solar_sunrise
import io.tripventory.compose.resources.solar_sunset
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.explore.HorizonEvent
import io.tripventory.shared.explore.horizonEvents
import kotlinx.coroutines.delay
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.painterResource
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.time.Clock
import kotlin.time.Instant

private const val DAY_MS = 86_400_000L

/** `HH:mm` of an instant in [zone]. */
internal fun solarClock(epochMs: Long, zone: TimeZone): String =
    Instant.fromEpochMilliseconds(epochMs).toLocalDateTime(zone).let { local ->
        local.hour.toString().padStart(2, '0') + ":" + local.minute.toString().padStart(2, '0')
    }

/** How far the current day or night has progressed between its two real horizon crossings. */
internal fun solarProgress(previousMs: Long?, now: Long, nextMs: Long): Float? =
    previousMs?.takeIf { it <= now && nextMs > now }?.let { ((now - it).toDouble() / (nextMs - it)).toFloat() }

/**
 * Next sunrise and sunset around the arc the sun (or the night) is travelling now.
 * On the ground, times use the device's local zone. [inFlight] keeps UTC and the bearing: a phone's
 * zone says nothing about the place below an aircraft, while the bearing tells which window to use.
 */
@Composable
internal fun SolarStrip(point: GeoPoint, height: Double? = null, inFlight: Boolean = false) {
    val strings = LocalUiStrings.current
    var minute by remember { mutableStateOf(Clock.System.now().toEpochMilliseconds() / 60_000) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000)
            minute = Clock.System.now().toEpochMilliseconds() / 60_000
        }
    }
    val now = minute * 60_000
    val events = remember(point, height, minute) { horizonEvents(point, now, height).take(2) }
    val previous = remember(point, height, minute) { horizonEvents(point, now - DAY_MS, height).lastOrNull { it.epochMs <= now } }
    val shape = RoundedCornerShape(18.dp)
    Surface(
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
        modifier = Modifier.fillMaxWidth().heightIn(min = SOLAR_CARD_HEIGHT).testTag("explore-solar-events"),
    ) {
        val next = events.firstOrNull()
        if (next == null) {
            Text(
                strings.text("flight_journey.no_sun"),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 18.dp),
            )
            return@Surface
        }
        val zone = remember(inFlight) { if (inFlight) TimeZone.UTC else TimeZone.currentSystemDefault() }
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SolarMoment(next, zone, inFlight, Modifier)
            // Real progress only; large text gets the room instead of the decorative arc.
            val progress = solarProgress(previous?.epochMs, now, next.epochMs)
            if (progress != null && LocalDensity.current.fontScale < 1.4f) {
                SolarArc(day = !next.rising, progress = progress, modifier = Modifier.weight(1f).height(34.dp))
            } else {
                androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
            }
            events.getOrNull(1)?.let { SolarMoment(it, zone, inFlight, Modifier) }
        }
    }
}

internal val SOLAR_CARD_HEIGHT = 58.dp

@Composable
private fun SolarMoment(event: HorizonEvent, zone: TimeZone, inFlight: Boolean, modifier: Modifier) {
    val strings = LocalUiStrings.current
    val clock = solarClock(event.epochMs, zone)
    val label = strings.text(if (event.rising) UiTextWorld.EXPLORE_SOLAR_SUNRISE else UiTextWorld.EXPLORE_SOLAR_SUNSET)
    val bearing = (event.bearing.roundToInt() % 360 + 360) % 360
    Row(
        modifier = modifier.semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Image(
            painterResource(if (event.rising) Res.drawable.solar_sunrise else Res.drawable.solar_sunset),
            contentDescription = null,
            modifier = Modifier.size(40.dp),
        )
        Column {
            Text(
                if (inFlight) "$label · $bearing°" else label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
            Text(
                if (inFlight) strings.text(UiTextFlightJourney.UTC_SUFFIX, clock) else clock,
                style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun SolarArc(day: Boolean, progress: Float, modifier: Modifier) {
    val accent = if (day) TripventorySemanticColors.achievement else MaterialTheme.colorScheme.primary
    val track = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
    val moonShade = MaterialTheme.colorScheme.surfaceContainerLow
    Canvas(modifier.clearAndSetSemantics {}) {
        val inset = 7.dp.toPx()
        val base = size.height - inset
        val rise = base - inset
        fun at(t: Float) = Offset(inset + (size.width - 2 * inset) * t, base - rise * sin(PI * t).toFloat())
        fun arc(from: Float, to: Float) = Path().apply {
            for (step in 0..32) {
                val p = at(from + (to - from) * step / 32f)
                if (step == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y)
            }
        }
        val dash = PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 4.dp.toPx()))
        drawPath(arc(progress, 1f), track, style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round, pathEffect = dash))
        drawPath(arc(0f, progress), accent.copy(alpha = 0.75f), style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
        val body = at(progress)
        drawCircle(accent.copy(alpha = 0.22f), 7.dp.toPx(), body)
        drawCircle(accent, 4.dp.toPx(), body)
        if (!day) drawCircle(moonShade, 3.2.dp.toPx(), body + Offset(2.dp.toPx(), -1.2.dp.toPx()))
    }
}
