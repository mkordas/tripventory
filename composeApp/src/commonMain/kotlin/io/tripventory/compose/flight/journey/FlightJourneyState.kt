package io.tripventory.compose.flight.journey

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiStrings
import io.tripventory.shared.api.FlightJourneyDto
import io.tripventory.shared.domain.FlightDistanceCalculator
import io.tripventory.shared.flight.journey.FlightJourneyPhase
import io.tripventory.shared.flight.journey.PositionSource
import io.tripventory.shared.marginalia.DistanceUnit
import kotlinx.datetime.toLocalDateTime
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.time.Instant

/** Direct estimate for the scheduled itinerary; never use flown-track or diversion distance here. */
internal fun plannedJourneyDistanceKm(journey: FlightJourneyDto): Double? = FlightDistanceCalculator.tryGreatCircleKm(
    journey.origin?.latitude, journey.origin?.longitude,
    journey.destination?.latitude, journey.destination?.longitude,
)

/** Historical illumination is based only on a trustworthy replay timestamp, not today's clock. */
internal fun journeySolarEpochMillis(
    replaying: Boolean,
    replayRecordedAtUtc: String?,
    evaluatedAtUtc: String,
    ageSinceFetchSeconds: Long,
): Long? {
    fun parsed(value: String?): Long? = value?.let {
        runCatching { Instant.parse(it).toEpochMilliseconds() }.getOrNull()
    }
    return if (replaying) parsed(replayRecordedAtUtc)
    else parsed(evaluatedAtUtc)?.plus(ageSinceFetchSeconds * 1000)
}

/** Camera behavior on the Live Flight Journey map. */
enum class JourneyCameraMode {
    FOLLOW_AIRCRAFT,
    FREE_EXPLORE,
    FIT_ROUTE,
    /** Globe only: behind and above the aircraft. */
    CHASE_AIRCRAFT,
    /** Globe only: scripted replay. */
    CINEMATIC,
    /** Globe only: show the complete Earth disc. */
    OVERVIEW
}

/** The flat map has no camera behind the aircraft; it keeps the closest equivalent when the view changes. */
internal fun JourneyCameraMode.onFlatMap(): JourneyCameraMode = when (this) {
    JourneyCameraMode.CHASE_AIRCRAFT -> JourneyCameraMode.FOLLOW_AIRCRAFT
    JourneyCameraMode.CINEMATIC, JourneyCameraMode.OVERVIEW -> JourneyCameraMode.FIT_ROUTE
    else -> this
}

/** Allowed historical replay speed multipliers. */
val REPLAY_SPEED_OPTIONS = listOf(1, 4, 16, 60)

/** Semantic badge styling paired with non-color label + icon role. */
@Immutable
data class JourneySourcePresentation(
    val labelKey: String,
    val noteKey: String,
    val accent: Color,
    val container: Color,
    val onContainer: Color,
    val isLiveObserved: Boolean,
    val isWarning: Boolean
)

/** Maps epistemic [PositionSource] to binding Tripventory semantic color roles. Synthetic data never receives green. */
internal fun presentPositionSource(
    source: PositionSource,
    primary: Color,
    surfaceVariant: Color,
    onSurfaceVariant: Color,
    isSynthetic: Boolean = false
): JourneySourcePresentation =
    when {
        isSynthetic -> JourneySourcePresentation(
            labelKey = UiTextFlightJourney.SOURCE_DEMO,
            noteKey = if (source == PositionSource.RECORDED_TRAJECTORY) UiTextFlightJourney.RECORDED_NOTE else UiTextFlightJourney.ESTIMATE_NOTE,
            accent = primary,
            container = primary.copy(alpha = 0.16f),
            onContainer = primary,
            isLiveObserved = false,
            isWarning = false
        )
        source == PositionSource.LIVE_OBSERVED -> JourneySourcePresentation(
            labelKey = UiTextFlightJourney.SOURCE_LIVE,
            noteKey = UiTextFlightJourney.LIVE_NOTE,
            accent = TripventorySemanticColors.success,
            container = TripventorySemanticColors.successContainer,
            onContainer = TripventorySemanticColors.onSuccessContainer,
            isLiveObserved = true,
            isWarning = false
        )
        source == PositionSource.LAST_KNOWN -> JourneySourcePresentation(
            labelKey = UiTextFlightJourney.SOURCE_LAST_KNOWN,
            noteKey = UiTextFlightJourney.LAST_KNOWN_NOTE,
            accent = TripventorySemanticColors.warning,
            container = TripventorySemanticColors.warning.copy(alpha = 0.16f),
            onContainer = TripventorySemanticColors.warning,
            isLiveObserved = false,
            isWarning = true
        )
        source == PositionSource.ESTIMATED -> JourneySourcePresentation(
            labelKey = UiTextFlightJourney.SOURCE_ESTIMATED,
            noteKey = UiTextFlightJourney.ESTIMATE_NOTE,
            accent = primary,
            container = primary.copy(alpha = 0.16f),
            onContainer = primary,
            isLiveObserved = false,
            isWarning = false
        )
        source == PositionSource.RECORDED_TRAJECTORY -> JourneySourcePresentation(
            labelKey = UiTextFlightJourney.SOURCE_RECORDED,
            noteKey = UiTextFlightJourney.RECORDED_NOTE,
            accent = primary,
            container = primary.copy(alpha = 0.16f),
            onContainer = primary,
            isLiveObserved = false,
            isWarning = false
        )
        source == PositionSource.ESTIMATED_HISTORICAL_ROUTE -> JourneySourcePresentation(
            labelKey = UiTextFlightJourney.SOURCE_ESTIMATED_ROUTE,
            noteKey = UiTextFlightJourney.HISTORICAL_ESTIMATE_NOTE,
            accent = primary,
            container = primary.copy(alpha = 0.16f),
            onContainer = primary,
            isLiveObserved = false,
            isWarning = false
        )
        else -> JourneySourcePresentation(
            labelKey = UiTextFlightJourney.SOURCE_UNAVAILABLE,
            noteKey = UiTextFlightJourney.UNAVAILABLE_NOTE,
            accent = onSurfaceVariant,
            container = surfaceVariant,
            onContainer = onSurfaceVariant,
            isLiveObserved = false,
            isWarning = false
        )
    }

internal fun presentedPositionSource(source: PositionSource, freshnessSeconds: Long?, refreshFailed: Boolean): PositionSource =
    if (source == PositionSource.LIVE_OBSERVED &&
        (refreshFailed || freshnessSeconds == null || freshnessSeconds !in 0L..io.tripventory.shared.flight.journey.LIVE_POSITION_FRESHNESS_SECONDS)
    ) PositionSource.LAST_KNOWN else source

internal fun parsePositionSource(raw: String?): PositionSource =
    PositionSource.entries.firstOrNull { it.name == raw } ?: PositionSource.UNAVAILABLE

internal fun parseJourneyPhase(raw: String?): FlightJourneyPhase =
    FlightJourneyPhase.entries.firstOrNull { it.name == raw } ?: FlightJourneyPhase.UNKNOWN

internal fun phaseLabelKey(phase: FlightJourneyPhase): String = when (phase) {
    FlightJourneyPhase.SCHEDULED -> UiTextFlightJourney.PHASE_SCHEDULED
    FlightJourneyPhase.BOARDING -> UiTextFlightJourney.PHASE_BOARDING
    FlightJourneyPhase.DEPARTED -> UiTextFlightJourney.PHASE_DEPARTED
    FlightJourneyPhase.CLIMBING -> UiTextFlightJourney.PHASE_CLIMBING
    FlightJourneyPhase.CRUISING -> UiTextFlightJourney.PHASE_CRUISING
    FlightJourneyPhase.DESCENDING -> UiTextFlightJourney.PHASE_DESCENDING
    FlightJourneyPhase.APPROACHING -> UiTextFlightJourney.PHASE_APPROACHING
    FlightJourneyPhase.LANDED -> UiTextFlightJourney.PHASE_LANDED
    FlightJourneyPhase.DIVERTED -> UiTextFlightJourney.PHASE_DIVERTED
    FlightJourneyPhase.DELAYED -> UiTextFlightJourney.PHASE_DELAYED
    FlightJourneyPhase.CANCELLED -> UiTextFlightJourney.PHASE_CANCELLED
    FlightJourneyPhase.UNKNOWN -> UiTextFlightJourney.PHASE_UNKNOWN
}

/** The header describes the current viewing mode, not the historical flight phase, during replay. */
internal fun journeyHeaderLabelKey(phase: FlightJourneyPhase, isReplaying: Boolean): String =
    if (isReplaying) UiTextFlightJourney.REPLAY else phaseLabelKey(phase)

/** Transitions camera to FREE_EXPLORE on manual user gesture so FIT_ROUTE and FOLLOW_AIRCRAFT never fight the user. */
internal fun cameraModeAfterUserGesture(current: JourneyCameraMode): JourneyCameraMode =
    if (current == JourneyCameraMode.FOLLOW_AIRCRAFT || current == JourneyCameraMode.FIT_ROUTE) {
        JourneyCameraMode.FREE_EXPLORE
    } else current

/** Advances replay progress smoothly using real elapsed frame ms and speed multiplier. */
internal fun advanceReplayProgress(
    currentProgress: Double,
    elapsedMs: Long,
    speedMultiplier: Int,
    baseDurationSeconds: Double = 60.0
): Double {
    if (elapsedMs <= 0L || speedMultiplier <= 0) return currentProgress.coerceIn(0.0, 1.0)
    val delta = (elapsedMs / 1000.0) * speedMultiplier / baseDurationSeconds.coerceAtLeast(10.0)
    return (currentProgress + delta).coerceIn(0.0, 1.0)
}

/**
 * Rounds flown and remaining distances consistently against [totalKm] when they share the same
 * route total so displayed `Flown + Remaining` always equals `Total` without off-by-1 rounding drift.
 */
internal fun reconciledJourneyDistances(
    traveledKm: Double?,
    remainingKm: Double?,
    totalKm: Double?,
    unit: DistanceUnit
): Pair<Double?, Double?> {
    if (traveledKm == null || remainingKm == null) return traveledKm to remainingKm
    val factor = if (unit == DistanceUnit.MILES) 1.0 / io.tripventory.shared.marginalia.MarginaliaFormatter.KM_PER_MILE else 1.0
    val refTotal = totalKm?.takeIf { abs((traveledKm + remainingKm) - it) <= 1.5 } ?: (traveledKm + remainingKm)
    val totalRounded = (refTotal * factor).roundToInt()
    val traveledRounded = (traveledKm * factor).roundToInt().coerceIn(0, totalRounded)
    val remainingRounded = (totalRounded - traveledRounded).coerceAtLeast(0)
    return (traveledRounded / factor) to (remainingRounded / factor)
}

private fun kmToUnitInt(km: Double, unit: DistanceUnit): Int = when (unit) {
    DistanceUnit.KILOMETERS -> km.roundToInt()
    DistanceUnit.MILES -> (km / io.tripventory.shared.marginalia.MarginaliaFormatter.KM_PER_MILE).roundToInt()
}

/** Formats distance cleanly with locale-aware grouping and localized unit labels. */
internal fun formatJourneyDistance(km: Double, unit: DistanceUnit, strings: UiStrings? = null): String {
    val value = kmToUnitInt(km, unit)
    val formatted = strings?.integer(value.toLong()) ?: formatGroupedInt(value)
    return when (unit) {
        DistanceUnit.KILOMETERS -> strings?.text(UiTextFlightJourney.UNIT_KM, formatted) ?: "$formatted km"
        DistanceUnit.MILES -> strings?.text(UiTextFlightJourney.UNIT_MI, formatted) ?: "$formatted mi"
    }
}

/** Formats ground speed without false precision. */
internal fun formatJourneySpeed(kmh: Int, unit: DistanceUnit, strings: UiStrings? = null): String {
    val value = when (unit) {
        DistanceUnit.KILOMETERS -> kmh
        DistanceUnit.MILES -> (kmh / io.tripventory.shared.marginalia.MarginaliaFormatter.KM_PER_MILE).roundToInt()
    }
    val formatted = strings?.integer(value.toLong()) ?: formatGroupedInt(value)
    return when (unit) {
        DistanceUnit.KILOMETERS -> strings?.text(UiTextFlightJourney.UNIT_KMH, formatted) ?: "$formatted km/h"
        DistanceUnit.MILES -> strings?.text(UiTextFlightJourney.UNIT_MPH, formatted) ?: "$formatted mph"
    }
}

/** Formats altitude cleanly in meters or feet. */
internal fun formatJourneyAltitude(meters: Int, unit: DistanceUnit, strings: UiStrings? = null): String {
    val value = when (unit) {
        DistanceUnit.KILOMETERS -> meters
        DistanceUnit.MILES -> (meters * 3.28084).roundToInt()
    }
    val formatted = strings?.integer(value.toLong()) ?: formatGroupedInt(value)
    return when (unit) {
        DistanceUnit.KILOMETERS -> strings?.text(UiTextFlightJourney.UNIT_M, formatted) ?: "$formatted m"
        DistanceUnit.MILES -> strings?.text(UiTextFlightJourney.UNIT_FT, formatted) ?: "$formatted ft"
    }
}

/** Formats age in compact localized form ("<1 min", "2 min", "1 h"). */
internal fun formatFreshnessAge(freshnessSeconds: Long, strings: UiStrings? = null): String {
    val s = freshnessSeconds.coerceAtLeast(0L)
    return when {
        s < 60L -> strings?.text(UiTextFlightJourney.AGE_LT_MIN) ?: "<1m"
        s < 3600L -> {
            val mins = (s / 60L).toString()
            strings?.text(UiTextFlightJourney.AGE_MIN, mins) ?: "${mins}m"
        }
        else -> {
            val hours = (s / 3600L).toString()
            strings?.text(UiTextFlightJourney.AGE_HOUR, hours) ?: "${hours}h"
        }
    }
}

/** Formats integer with thin space thousands grouping for unit-test fallback without UiStrings. */
private fun formatGroupedInt(value: Int): String {
    val sign = if (value < 0) "-" else ""
    val digits = abs(value.toLong()).toString()
    if (digits.length <= 3) return "$sign$digits"
    val sb = StringBuilder()
    var count = 0
    for (i in digits.lastIndex downTo 0) {
        if (count > 0 && count % 3 == 0) sb.append('\u2009')
        sb.append(digits[i])
        count++
    }
    return sign + sb.reverse().toString()
}

/**
 * Formats an ISO UTC instant as local `HH:mm` in [timeZoneId] when available;
 * appends localized `"UTC"` when no timezone is known so local city names never show misleading raw UTC times.
 */
internal fun formatJourneyClockTime(iso: String?, timeZoneId: String? = null, strings: UiStrings? = null): String? {
    if (iso.isNullOrBlank()) return null
    val instant = runCatching { kotlin.time.Instant.parse(iso) }.getOrNull()
    if (instant != null && !timeZoneId.isNullOrBlank()) {
        val zone = runCatching { kotlinx.datetime.TimeZone.of(timeZoneId) }.getOrNull()
        if (zone != null) {
            val local = instant.toLocalDateTime(zone)
            return "${local.hour.toString().padStart(2, '0')}:${local.minute.toString().padStart(2, '0')}"
        }
    }
    val t = iso.substringAfter('T', "")
    if (t.length < 5) return null
    val hhmm = t.substring(0, 5)
    return hhmm.takeIf { it[2] == ':' && it[0].isDigit() && it[1].isDigit() && it[3].isDigit() && it[4].isDigit() }
        ?.let { if (iso.endsWith("Z")) (strings?.text(UiTextFlightJourney.UTC_SUFFIX, it) ?: "$it UTC") else it }
}

/** Formats a clean flight journey subtitle combining origin and effective destination. */
internal fun effectiveDestination(journey: FlightJourneyDto) =
    journey.actualDestination ?: journey.destination

/** Builds a localized source note, flagging synthetic demo telemetry honestly. */
internal fun journeyProvenanceNote(journey: FlightJourneyDto, presentation: JourneySourcePresentation, strings: UiStrings): String {
    val base = strings.text(presentation.noteKey)
    return if (journey.isSynthetic || journey.providerCode == "DEMO_SYNTHETIC") {
        strings.text(UiTextFlightJourney.SOURCE_SYNTHETIC_NOTE)
    } else {
        base
    }
}

internal fun journeyCanShowRemaining(journey: FlightJourneyDto, replaying: Boolean, inGap: Boolean): Boolean {
    val phase = parseJourneyPhase(journey.phase)
    if (inGap || phase == FlightJourneyPhase.CANCELLED || journey.status == "CANCELLED") return false
    if (replaying) return true
    val source = parsePositionSource(journey.positionSource)
    return journey.status != "COMPLETED" && phase != FlightJourneyPhase.LANDED &&
        source != PositionSource.RECORDED_TRAJECTORY && source != PositionSource.ESTIMATED_HISTORICAL_ROUTE
}
