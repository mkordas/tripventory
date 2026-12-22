package io.tripventory.compose.story

import androidx.compose.ui.graphics.Color
import io.tripventory.shared.api.StoryTimeDto

/**
 * Reuse exact Tripventory dark-atlas palette tokens (§6, DESIGN_SYSTEM.md):
 * - Brand blue (`#879CF3`) for pre-confirmation / actionable selections (never green).
 * - Warning (`#FFB96D`) for uncertainty / inferred assumptions (never achievement gold).
 * - Confirmed green (`#48B591`) strictly for server-confirmed state.
 */
internal object StoryPalette {
    val Background = Color(0xFF101522)
    val Surface = Color(0xFF202A3C)
    val SurfaceHigh = Color(0xFF263247)
    val BrandBlue = Color(0xFF879CF3)
    val BrandBlueContainer = Color(0xFF253257)
    val Warning = Color(0xFFFFB96D)
    val WarningContainer = Color(0xFF3A2E20)
    val Confirmed = Color(0xFF48B591)
    val ConfirmedContainer = Color(0xFF1B352D)
    val SubtleBorder = Color(0xFF324059)
}

internal fun formatStoryPeriod(time: StoryTimeDto): String {
    val raw = time.rawExpression?.takeIf { it.isNotBlank() }
    val start = time.startsOn?.takeIf { it.isNotBlank() }
    val end = time.endsOn?.takeIf { it.isNotBlank() }
    return when (time.precision.uppercase()) {
        "EXACT_DAY" -> start ?: raw ?: ""
        "MONTH" -> start?.take(7) ?: raw ?: ""
        "MONTH_RANGE" -> {
            val s = start?.take(7)
            val e = end?.take(7)
            if (s != null && e != null) "$s – $e" else raw ?: s ?: ""
        }
        "YEAR" -> start?.take(4) ?: raw ?: ""
        "YEAR_RANGE" -> {
            val s = start?.take(4)
            val e = end?.take(4)
            if (s != null && e != null && s != e) "$s–$e" else raw ?: s ?: ""
        }
        "SEASON" -> listOfNotNull(time.season?.lowercase()?.replaceFirstChar(Char::uppercase), start?.take(4)).joinToString(" ").ifBlank { raw ?: "" }
        "DECADE" -> time.decade?.let { "${it}s" } ?: raw ?: ""
        "DATE_RANGE" -> if (start != null && end != null) "$start – $end" else raw ?: start ?: ""
        else -> raw ?: ""
    }
}

internal fun formatElapsedClock(totalSeconds: Int): String {
    val safe = totalSeconds.coerceAtLeast(0)
    val mins = safe / 60
    val secs = safe % 60
    return "${mins.toString().padStart(2, '0')}:${secs.toString().padStart(2, '0')}"
}

internal fun currentUtcYear(): Int {
    val now = kotlin.time.Clock.System.now()
    return kotlinx.datetime.LocalDate.fromEpochDays((now.epochSeconds / 86_400L).toInt()).year
}
