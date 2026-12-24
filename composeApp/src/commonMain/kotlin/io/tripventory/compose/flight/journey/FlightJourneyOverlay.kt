package io.tripventory.compose.flight.journey

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tripventory.compose.TripventoryIcons
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiStrings
import io.tripventory.shared.api.FlightJourneyDto
import io.tripventory.shared.flight.journey.FlightJourneyPhase
import io.tripventory.shared.marginalia.DistanceUnit

/** Translucent top overlay header with single back affordance, route identity, and semantic status pill. */
@Composable
internal fun FlightJourneyTopBar(
    journey: FlightJourneyDto,
    sourcePresentation: JourneySourcePresentation,
    phase: FlightJourneyPhase,
    strings: UiStrings,
    onBack: () -> Unit,
    offlineActions: @Composable () -> Unit = {},
    modifier: Modifier = Modifier,
    replaying: Boolean = false,
    replayTime: String? = null
) {
    val origin = journey.origin?.iataCode ?: "—"
    val dest = effectiveDestination(journey)?.iataCode ?: "—"
    val number = journey.flightNumber?.takeIf { it.isNotBlank() && it != "UNKNOWN" }
    val route = "$origin → $dest"
    Surface(
        modifier = modifier.fillMaxWidth().testTag("flight-journey-top-bar"),
        shape = MaterialTheme.shapes.large,
        color = Color(0xD90E1626),
        border = BorderStroke(1.dp, Color(0x3377839A))
    ) {
        BoxWithConstraints {
            val badgeWidth = maxWidth * 0.39f
            val compactHeader = maxWidth < 480.dp * LocalDensity.current.fontScale
            val title = if (compactHeader) number ?: route else listOfNotNull(number, route).joinToString(" · ")
            Row(
                modifier = Modifier.fillMaxWidth().padding(6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                androidx.compose.material3.IconButton(
                    onClick = onBack,
                    modifier = Modifier.size(48.dp).testTag("flight-journey-back")
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = strings.text(UiTextFlightJourney.BACK),
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("flight-journey-title")
                    )
                    Text(
                        text = if (replaying) listOfNotNull(strings.text(UiTextFlightJourney.REPLAY), replayTime).joinToString(" · ")
                        else strings.text(phaseLabelKey(phase)),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("flight-journey-phase")
                    )
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = sourcePresentation.container,
                    border = BorderStroke(1.dp, sourcePresentation.accent.copy(alpha = 0.45f)),
                    modifier = Modifier.widthIn(max = badgeWidth).testTag("flight-journey-source-badge")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        if (sourcePresentation.isLiveObserved) {
                            Box(Modifier.size(7.dp).clip(CircleShape).background(sourcePresentation.accent))
                        } else if (sourcePresentation.isWarning) {
                            Icon(Icons.Filled.Warning, contentDescription = null, modifier = Modifier.size(13.dp), tint = sourcePresentation.onContainer)
                        } else {
                            Icon(Icons.Filled.Info, contentDescription = null, modifier = Modifier.size(13.dp), tint = sourcePresentation.onContainer)
                        }
                        Text(
                            text = strings.text(sourcePresentation.labelKey),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = sourcePresentation.onContainer,
                            overflow = TextOverflow.Ellipsis,
                            maxLines = 2
                        )
                    }
                }
                offlineActions()
            }
        }
    }
}

/** Compact floating telemetry pill displaying observed speed and altitude when actually available. */
@Composable
internal fun FlightTelemetryPill(
    speedKmh: Int?,
    altitudeMeters: Int?,
    unit: DistanceUnit,
    strings: UiStrings,
    modifier: Modifier = Modifier
) {
    if (speedKmh == null && altitudeMeters == null) return
    Surface(
        modifier = modifier.testTag("flight-journey-telemetry-pill"),
        shape = RoundedCornerShape(999.dp),
        color = Color(0xE00B1B2E),
        border = BorderStroke(1.dp, Color(0x44879CF3)),
        shadowElevation = 4.dp
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (speedKmh != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.semantics(mergeDescendants = true) {
                        contentDescription = "${strings.text(UiTextFlightJourney.SPEED)}: ${formatJourneySpeed(speedKmh, unit)}"
                    }
                ) {
                    Icon(JourneyIcons.Speed, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                    Text(
                        text = formatJourneySpeed(speedKmh, unit),
                        style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                        color = Color.White,
                        maxLines = 1
                    )
                }
            }
            if (altitudeMeters != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.semantics(mergeDescendants = true) {
                        contentDescription = "${strings.text(UiTextFlightJourney.ALTITUDE)}: ${formatJourneyAltitude(altitudeMeters, unit)}"
                    }
                ) {
                    Icon(JourneyIcons.Altitude, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                    Text(
                        text = formatJourneyAltitude(altitudeMeters, unit),
                        style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                        color = Color.White,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

/** Compact floating map control cluster (Follow aircraft / Fit route / Day-night terminator). */
@Composable
internal fun FlightMapControls(
    cameraMode: JourneyCameraMode,
    showDayNight: Boolean,
    hasAircraft: Boolean,
    strings: UiStrings,
    onFollowAircraft: () -> Unit,
    onFitRoute: () -> Unit,
    onToggleDayNight: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (hasAircraft) {
            val active = cameraMode == JourneyCameraMode.FOLLOW_AIRCRAFT
            FilledTonalIconButton(
                onClick = onFollowAircraft,
                modifier = Modifier.size(48.dp).testTag("journey-control-follow"),
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = if (active) MaterialTheme.colorScheme.primaryContainer else Color(0xD90E1626),
                    contentColor = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                )
            ) {
                Icon(TripventoryIcons.MyLocation, contentDescription = strings.text(UiTextFlightJourney.FOLLOW), modifier = Modifier.size(20.dp))
            }
        }
        val fitActive = cameraMode == JourneyCameraMode.FIT_ROUTE
        FilledTonalIconButton(
            onClick = onFitRoute,
            modifier = Modifier.size(48.dp).testTag("journey-control-fit-route"),
            colors = IconButtonDefaults.filledTonalIconButtonColors(
                containerColor = if (fitActive) MaterialTheme.colorScheme.primaryContainer else Color(0xD90E1626),
                contentColor = if (fitActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
            )
        ) {
            Icon(TripventoryIcons.CenterFocusStrong, contentDescription = strings.text(UiTextFlightJourney.FIT_ROUTE), modifier = Modifier.size(20.dp))
        }
        FilledTonalIconButton(
            onClick = onToggleDayNight,
            modifier = Modifier.size(48.dp).testTag("journey-control-day-night"),
            colors = IconButtonDefaults.filledTonalIconButtonColors(
                containerColor = if (showDayNight) MaterialTheme.colorScheme.primaryContainer else Color(0xD90E1626),
                contentColor = if (showDayNight) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
            )
        ) {
            Icon(JourneyIcons.DayNight, contentDescription = strings.text(UiTextFlightJourney.DAY_NIGHT), modifier = Modifier.size(20.dp))
        }
    }
}

/** Journey summary, progress, metrics, honest provenance note, and optional replay controls. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FlightJourneyPanel(
    journey: FlightJourneyDto,
    sourcePresentation: JourneySourcePresentation,
    phase: FlightJourneyPhase,
    displayedProgressFraction: Double?,
    displayedTraveledKm: Double?,
    displayedRemainingKm: Double?,
    freshnessSeconds: Long?,
    isReplaying: Boolean,
    replayProgress: Double,
    replayPlaying: Boolean,
    replaySpeed: Int,
    unit: DistanceUnit,
    strings: UiStrings,
    onToggleReplayPlay: () -> Unit,
    onSeekReplay: (Double) -> Unit,
    onCycleReplaySpeed: () -> Unit,
    compact: Boolean,
    onRetry: (() -> Unit)?,
    modifier: Modifier = Modifier
) {
    val origin = journey.origin
    val dest = effectiveDestination(journey)
    val depClock = formatJourneyClockTime(journey.actualDepartureUtc ?: journey.revisedDepartureUtc ?: journey.scheduledDepartureUtc, origin?.timeZoneId)
    val depLabel = when {
        journey.actualDepartureUtc != null -> UiTextFlightJourney.TIME_ACTUAL
        journey.revisedDepartureUtc != null -> UiTextFlightJourney.TIME_ESTIMATED
        else -> UiTextFlightJourney.TIME_SCHEDULED
    }
    val observedArrival = journey.actualArrivalUtc ?: journey.revisedArrivalUtc
    // A scheduled arrival belongs to the planned airport, never to the diversion airport.
    val routeArrival = observedArrival ?: journey.scheduledArrivalUtc.takeIf { journey.actualDestination == null }
    val arrClock = formatJourneyClockTime(routeArrival, dest?.timeZoneId)
    val arrLabel = when {
        journey.actualArrivalUtc != null -> UiTextFlightJourney.TIME_ACTUAL
        journey.revisedArrivalUtc != null -> UiTextFlightJourney.TIME_ESTIMATED
        else -> UiTextFlightJourney.TIME_SCHEDULED
    }

    Surface(
        modifier = modifier.fillMaxWidth().testTag("flight-journey-panel"),
        shape = if (compact) RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp) else MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = if (compact) 14.dp else 18.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 14.dp)
        ) {
            // Origin → Destination route header with local tabular clock times.
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(origin?.iataCode ?: "—", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    val originSub = origin?.cityName.orEmpty()
                    if (originSub.isNotBlank()) {
                        Text(originSub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    depClock?.let { time ->
                        Text(strings.text(depLabel, time), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                JourneyRouteArc()
                Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                    Text(dest?.iataCode ?: "—", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    val destSub = dest?.cityName.orEmpty()
                    if (destSub.isNotBlank()) {
                        Text(destSub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    arrClock?.let { time ->
                        Text(strings.text(arrLabel, time), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            // Progress bar (clean capsule with no Material 3 trailing stop dot).
            displayedProgressFraction?.let { frac ->
                val clamped = frac.coerceIn(0.0, 1.0).toFloat()
                LinearProgressIndicator(
                    progress = { clamped },
                    modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(999.dp)).testTag("flight-journey-progress"),
                    color = sourcePresentation.accent,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    gapSize = 0.dp,
                    drawStopIndicator = {}
                )
            }

            // Warning flags (holding pattern / diversion / delay).
            if (journey.holdingPatternDetected || journey.actualDestination != null || (journey.progress.arrivalDelayMinutes ?: 0) >= 15) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (journey.holdingPatternDetected) {
                        StatusChip(strings.text(UiTextFlightJourney.HOLDING_PATTERN), TripventorySemanticColors.warning)
                    }
                    journey.actualDestination?.let { diverted ->
                        StatusChip(strings.text(UiTextFlightJourney.DIVERTED_TO, diverted.iataCode), TripventorySemanticColors.warning)
                    }
                    journey.progress.arrivalDelayMinutes?.takeIf { it >= 15 }?.let { delay ->
                        StatusChip(strings.text(UiTextFlightJourney.DELAY_MINUTES, delay.toString()), TripventorySemanticColors.warning)
                    }
                }
            }

            // Key distance / ETA metrics grid.
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MetricCell(
                    label = strings.text(UiTextFlightJourney.FLOWN),
                    value = displayedTraveledKm?.let { formatJourneyDistance(it, unit) } ?: "—",
                    modifier = Modifier.weight(1f)
                )
                MetricCell(
                    label = strings.text(UiTextFlightJourney.REMAINING),
                    value = displayedRemainingKm?.let { formatJourneyDistance(it, unit) } ?: "—",
                    modifier = Modifier.weight(1f)
                )
                MetricCell(
                    label = strings.text(UiTextFlightJourney.ETA),
                    // The destination header already labels the hour as actual, estimated
                    // or scheduled. Keep the compact metric focused on the complete clock.
                    value = arrClock ?: strings.text(phaseLabelKey(phase)),
                    modifier = Modifier.weight(1f),
                    valueModifier = Modifier.testTag("flight-journey-arrival-value").semantics {
                        contentDescription = arrClock?.let { strings.text(arrLabel, it) }
                            ?: strings.text(phaseLabelKey(phase))
                    }
                )
            }

            // Replay playback controls for completed flights using a sleek capsule scrubber.
            if (journey.replayAvailable) {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth().testTag("flight-journey-replay-controls")
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FilledTonalIconButton(
                            onClick = onToggleReplayPlay,
                            modifier = Modifier.size(48.dp).testTag("journey-replay-play-pause")
                        ) {
                            Icon(
                                imageVector = if (replayPlaying) JourneyIcons.Pause else Icons.Filled.PlayArrow,
                                contentDescription = strings.text(if (replayPlaying) UiTextFlightJourney.PAUSE else UiTextFlightJourney.PLAY),
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        val sliderValue = (if (isReplaying) replayProgress else (displayedProgressFraction ?: 1.0)).coerceIn(0.0, 1.0).toFloat()
                        ReplayScrubberBar(
                            value = sliderValue,
                            onSeek = { onSeekReplay(it.toDouble()) },
                            accent = MaterialTheme.colorScheme.primary,
                            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                            modifier = Modifier.weight(1f).testTag("journey-replay-slider")
                        )
                        TextButton(
                            onClick = onCycleReplaySpeed,
                            modifier = Modifier.heightIn(min = 48.dp).testTag("journey-replay-speed"),
                            contentPadding = PaddingValues(horizontal = 8.dp)
                        ) {
                            Text(
                                text = strings.text(UiTextFlightJourney.REPLAY_SPEED, replaySpeed.toString()),
                                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum")
                            )
                        }
                    }
                }
            }

            // Keep recovery inside the sheet so it cannot hide the aircraft or airport labels.
            if (onRetry != null) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(strings.text("flight_journey.offline_status"), Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = onRetry, modifier = Modifier.testTag("flight-journey-retry")) {
                        Text(strings.text(UiTextFlightJourney.RETRY))
                    }
                }
            }
            val note = journeyProvenanceNote(journey, sourcePresentation, strings)
            val showFreshness = (journey.positionSource == "LIVE_OBSERVED" || journey.positionSource == "LAST_KNOWN") &&
                !journey.isSynthetic && freshnessSeconds != null && freshnessSeconds < 7 * 86_400L
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = note,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = if (compact) 2 else 4,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("flight-journey-provenance")
                )
                if (showFreshness) {
                    Text(
                        text = strings.text(UiTextFlightJourney.UPDATED_AGO, formatFreshnessAge(freshnessSeconds)),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f)
                    )
                }
            }
        }
    }

    // Desktop route plan: a compact itinerary, not an unlabeled metadata dump.
    // The destination here is intentionally the scheduled airport, even after a diversion.
    if (!compact) {
        val totalKm = plannedJourneyDistanceKm(journey)
        val schedDep = formatJourneyClockTime(journey.scheduledDepartureUtc, origin?.timeZoneId)
        val plannedDestination = journey.destination
        val schedArr = formatJourneyClockTime(journey.scheduledArrivalUtc, plannedDestination?.timeZoneId)
        val aircraft = listOfNotNull(
            journey.aircraftTypeCode?.takeIf(String::isNotBlank),
            journey.aircraftRegistration?.takeIf(String::isNotBlank)
        ).joinToString(" · ")
        if (totalKm != null || aircraft.isNotBlank() || origin != null || plannedDestination != null) {
            Surface(
                modifier = Modifier.fillMaxWidth().testTag("flight-journey-details-card"),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(TripventoryIcons.Route, contentDescription = null, modifier = Modifier.size(19.dp),
                            tint = MaterialTheme.colorScheme.primary)
                        Text(
                            strings.text(UiTextFlightJourney.FLIGHT_PLAN),
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        totalKm?.let { distance ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier.testTag("flight-journey-plan-distance")
                            ) {
                                Column(Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                    horizontalAlignment = Alignment.End) {
                                    Text(strings.text(UiTextFlightJourney.DIRECT_DISTANCE), style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text(formatJourneyDistance(distance, unit),
                                        style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                                        fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                    if (origin != null || plannedDestination != null) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            origin?.let { airport ->
                                JourneyPlanStop(airport.iataCode, airport.name, schedDep,
                                    strings, false, "flight-journey-plan-origin")
                            }
                            if (origin != null && plannedDestination != null) {
                                // Keep the visual connection aligned with the two code tiles.
                                Box(Modifier.padding(start = 27.dp).width(2.dp).height(12.dp)
                                    .clip(RoundedCornerShape(999.dp)).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.30f)))
                            }
                            plannedDestination?.let { airport ->
                                JourneyPlanStop(airport.iataCode, airport.name, schedArr,
                                    strings, true, "flight-journey-plan-destination")
                            }
                        }
                    }
                    if (aircraft.isNotBlank()) {
                        Spacer(Modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)))
                        Row(
                            modifier = Modifier.fillMaxWidth().testTag("flight-journey-plan-aircraft"),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(TripventoryIcons.Flight, contentDescription = null, modifier = Modifier.size(20.dp),
                                tint = MaterialTheme.colorScheme.primary)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(strings.text("flightd.plane_title"), style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(aircraft, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun JourneyRouteArc() {
    val ink = MaterialTheme.colorScheme.primary
    Box(Modifier.width(64.dp).height(32.dp), contentAlignment = Alignment.TopCenter) {
        Canvas(Modifier.fillMaxWidth().height(28.dp)) {
            val left = Offset(5.dp.toPx(), size.height * 0.8f)
            val right = Offset(size.width - left.x, left.y)
            val arc = Path().apply {
                moveTo(left.x, left.y)
                quadraticTo(size.width / 2f, -2.dp.toPx(), right.x, right.y)
            }
            drawPath(arc, ink.copy(alpha = 0.58f), style = Stroke(1.5.dp.toPx()))
            drawCircle(ink, 2.5.dp.toPx(), left)
            drawCircle(ink, 2.5.dp.toPx(), right, style = Stroke(1.5.dp.toPx()))
        }
        Icon(TripventoryIcons.Flight, null, Modifier.size(22.dp)
            .background(MaterialTheme.colorScheme.surfaceContainerLow, CircleShape)
            .padding(2.dp).rotate(90f), tint = ink)
    }
}

@Composable
private fun JourneyPlanStop(
    code: String,
    airportName: String?,
    scheduledClock: String?,
    strings: UiStrings,
    arrival: Boolean,
    tag: String
) {
    val ink = MaterialTheme.colorScheme.primary
    Row(
        modifier = Modifier.fillMaxWidth().testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Surface(
            modifier = Modifier.width(56.dp).heightIn(min = 48.dp),
            color = ink.copy(alpha = if (arrival) 0.15f else 0.07f),
            shape = RoundedCornerShape(13.dp),
            border = BorderStroke(1.dp, ink.copy(alpha = if (arrival) 0.40f else 0.21f))
        ) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 12.dp)) {
                Text(code, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                    color = if (arrival) ink else MaterialTheme.colorScheme.onSurface)
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            airportName?.takeIf { it.isNotBlank() }?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface)
            }
            scheduledClock?.let { time ->
                Text(strings.text(UiTextFlightJourney.TIME_SCHEDULED, time),
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Razor-sharp 4dp capsule scrubber with crisp circular thumb and full pointer/drag/a11y support. */
@Composable
private fun ReplayScrubberBar(
    value: Float,
    onSeek: (Float) -> Unit,
    accent: Color,
    trackColor: Color,
    modifier: Modifier = Modifier
) {
    val clamped = value.coerceIn(0f, 1f)
    androidx.compose.foundation.layout.BoxWithConstraints(
        modifier = modifier
            .height(48.dp)
            .semantics {
                progressBarRangeInfo = androidx.compose.ui.semantics.ProgressBarRangeInfo(clamped, 0f..1f)
                setProgress { target ->
                    onSeek(target.coerceIn(0f, 1f))
                    true
                }
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val w = size.width.toFloat().coerceAtLeast(1f)
                    onSeek((down.position.x / w).coerceIn(0f, 1f))
                    down.consume()
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull() ?: break
                        if (!change.pressed) break
                        onSeek((change.position.x / w).coerceIn(0f, 1f))
                        change.consume()
                    }
                }
            },
        contentAlignment = Alignment.CenterStart
    ) {
        val barWidth = maxWidth
        Box(
            modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(999.dp)).background(trackColor)
        ) {
            Box(
                modifier = Modifier.fillMaxWidth(clamped).height(4.dp).clip(RoundedCornerShape(999.dp)).background(accent)
            )
        }
        val thumbSize = 14.dp
        val offsetX = ((barWidth - thumbSize) * clamped).coerceAtLeast(0.dp)
        Surface(
            modifier = Modifier.padding(start = offsetX).size(thumbSize),
            shape = CircleShape,
            color = Color.White,
            shadowElevation = 2.dp
        ) {}
    }
}

@Composable
private fun MetricCell(label: String, value: String, modifier: Modifier = Modifier, valueModifier: Modifier = Modifier) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            value,
            style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = valueModifier
        )
    }
}

@Composable
private fun StatusChip(text: String, accent: Color) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = accent.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.4f))
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = accent
        )
    }
}

/** Lightweight inline vector icons so we never require material-icons-extended. */
internal object JourneyIcons {
    val Speed: ImageVector by lazy {
        ImageVector.Builder("JourneySpeed", 24.dp, 24.dp, 24f, 24f).path(fill = SolidColor(Color.White)) {
            moveTo(12f, 4f); curveTo(6.48f, 4f, 2f, 8.48f, 2f, 14f); lineTo(2f, 16f); lineTo(4f, 16f)
            lineTo(4f, 14f); curveTo(4f, 9.58f, 7.58f, 6f, 12f, 6f); curveTo(16.42f, 6f, 20f, 9.58f, 20f, 14f)
            lineTo(20f, 16f); lineTo(22f, 16f); lineTo(22f, 14f); curveTo(22f, 8.48f, 17.52f, 4f, 12f, 4f); close()
            moveTo(15.5f, 9.5f); lineTo(11f, 13.5f); lineTo(12.4f, 14.9f); lineTo(16.9f, 10.9f); close()
        }.build()
    }

    val Altitude: ImageVector by lazy {
        ImageVector.Builder("JourneyAltitude", 24.dp, 24.dp, 24f, 24f).path(fill = SolidColor(Color.White)) {
            moveTo(4f, 18f); lineTo(20f, 18f); lineTo(20f, 20f); lineTo(4f, 20f); close()
            moveTo(12f, 4f); lineTo(7f, 10f); lineTo(10.5f, 10f); lineTo(10.5f, 16f); lineTo(13.5f, 16f)
            lineTo(13.5f, 10f); lineTo(17f, 10f); close()
        }.build()
    }

    val DayNight: ImageVector by lazy {
        ImageVector.Builder("JourneyDayNight", 24.dp, 24.dp, 24f, 24f).path(fill = SolidColor(Color.White)) {
            moveTo(12f, 3f); curveTo(7.03f, 3f, 3f, 7.03f, 3f, 12f); curveTo(3f, 16.97f, 7.03f, 21f, 12f, 21f)
            curveTo(16.97f, 21f, 21f, 16.97f, 21f, 12f); curveTo(21f, 7.03f, 16.97f, 3f, 12f, 3f); close()
            moveTo(12f, 19f); curveTo(8.13f, 19f, 5f, 15.87f, 5f, 12f); curveTo(5f, 8.13f, 8.13f, 5f, 12f, 5f)
            lineTo(12f, 19f); close()
        }.build()
    }

    val Download: ImageVector by lazy {
        ImageVector.Builder("JourneyDownload", 24.dp, 24.dp, 24f, 24f).path(fill = SolidColor(Color.White)) {
            moveTo(11f, 3f); lineTo(13f, 3f); lineTo(13f, 12f); lineTo(17f, 8f); lineTo(18.5f, 9.5f)
            lineTo(12f, 16f); lineTo(5.5f, 9.5f); lineTo(7f, 8f); lineTo(11f, 12f); close()
            moveTo(4f, 19f); lineTo(20f, 19f); lineTo(20f, 21f); lineTo(4f, 21f); close()
        }.build()
    }

    val Downloaded: ImageVector by lazy {
        ImageVector.Builder("JourneyDownloaded", 24.dp, 24.dp, 24f, 24f).path(fill = SolidColor(Color.White)) {
            moveTo(9f, 14f); lineTo(5f, 10f); lineTo(3.6f, 11.4f); lineTo(9f, 17f)
            lineTo(20.4f, 5.6f); lineTo(19f, 4.2f); close()
            moveTo(4f, 19f); lineTo(20f, 19f); lineTo(20f, 21f); lineTo(4f, 21f); close()
        }.build()
    }

    val Pause: ImageVector by lazy {
        ImageVector.Builder("JourneyPause", 24.dp, 24.dp, 24f, 24f).path(fill = SolidColor(Color.White)) {
            moveTo(6f, 5f); lineTo(10f, 5f); lineTo(10f, 19f); lineTo(6f, 19f); close()
            moveTo(14f, 5f); lineTo(18f, 5f); lineTo(18f, 19f); lineTo(14f, 19f); close()
        }.build()
    }
}
