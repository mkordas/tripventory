package io.tripventory.compose.flight.journey

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tripventory.compose.TripventoryIcons
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiStrings
import io.tripventory.compose.globe.GlobeRouteKind
import io.tripventory.shared.api.FlightJourneyDto
import io.tripventory.shared.flight.journey.FlightJourneyPhase
import io.tripventory.shared.marginalia.DistanceUnit
import kotlin.time.Instant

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
    val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    Surface(
        modifier = modifier.fillMaxWidth().testTag("flight-journey-top-bar"),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.90f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        BoxWithConstraints {
            val badgeWidth = if (maxWidth < 380.dp) maxWidth * 0.34f else maxWidth * 0.39f
            val compactHeader = maxWidth < 480.dp * fontScale
            val title = if (compactHeader) number ?: route else listOfNotNull(number, route).joinToString(" · ")
            Row(
                modifier = Modifier.fillMaxWidth().padding(6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                IconButton(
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
                        text = if (replaying) listOfNotNull(strings.text(UiTextFlightJourney.REPLAY), replayTime).joinToString(" · ") else strings.text(phaseLabelKey(phase)),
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
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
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
    val speedLabel = speedKmh?.let { formatJourneySpeed(it, unit, strings) }
    val altLabel = altitudeMeters?.let { formatJourneyAltitude(it, unit, strings) }
    Surface(
        modifier = modifier.testTag("flight-journey-telemetry-pill"),
        shape = RoundedCornerShape(999.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.32f)),
        shadowElevation = 4.dp
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (speedLabel != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.semantics(mergeDescendants = true) {
                        contentDescription = "${strings.text(UiTextFlightJourney.SPEED)}: $speedLabel"
                    }
                ) {
                    Icon(TripventoryIcons.Speed, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                    Text(
                        text = speedLabel,
                        style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1
                    )
                }
            }
            if (altLabel != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.semantics(mergeDescendants = true) {
                        contentDescription = "${strings.text(UiTextFlightJourney.ALTITUDE)}: $altLabel"
                    }
                ) {
                    Icon(TripventoryIcons.Altitude, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                    Text(
                        text = altLabel,
                        style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurface,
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
    dayNightAvailable: Boolean,
    hasAircraft: Boolean,
    strings: UiStrings,
    onFollowAircraft: () -> Unit,
    onFitRoute: () -> Unit,
    onToggleDayNight: () -> Unit,
    horizontal: Boolean = false,
    modifier: Modifier = Modifier
) {
    val content: @Composable () -> Unit = {
        if (hasAircraft) {
            val active = cameraMode == JourneyCameraMode.FOLLOW_AIRCRAFT
            MapControlButton(
                active = active,
                icon = TripventoryIcons.MyLocation,
                label = strings.text(UiTextFlightJourney.FOLLOW),
                tag = "journey-control-follow",
                onClick = onFollowAircraft
            )
        }
        MapControlButton(
            active = cameraMode == JourneyCameraMode.FIT_ROUTE,
            icon = TripventoryIcons.CenterFocusStrong,
            label = strings.text(UiTextFlightJourney.FIT_ROUTE),
            tag = "journey-control-fit-route",
            onClick = onFitRoute
        )
        if (dayNightAvailable) {
            MapControlButton(
                active = showDayNight,
                icon = TripventoryIcons.DayNight,
                label = strings.text(UiTextFlightJourney.DAY_NIGHT),
                tag = "journey-control-day-night",
                onClick = onToggleDayNight
            )
        }
    }
    if (horizontal) {
        Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) { content() }
    } else {
        Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
    }
}

@Composable
private fun MapControlButton(
    active: Boolean,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tag: String,
    onClick: () -> Unit
) {
    Surface(
        shape = CircleShape,
        color = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f),
        border = BorderStroke(
            1.dp,
            if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.55f) else MaterialTheme.colorScheme.outlineVariant
        ),
        shadowElevation = 2.dp
    ) {
        FilledTonalIconButton(
            onClick = onClick,
            modifier = Modifier.size(48.dp).testTag(tag).semantics { selected = active },
            colors = IconButtonDefaults.filledTonalIconButtonColors(
                containerColor = Color.Transparent,
                contentColor = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
            )
        ) {
            Icon(icon, contentDescription = label, modifier = Modifier.size(20.dp))
        }
    }
}

/** Journey summary, progress, metrics, honest provenance note, flight plan, and optional replay controls. */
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
    onAirportClick: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier,
    routeLegend: GlobeRouteKind? = null,
    routeHasGaps: Boolean = false
) {
    val focusManager = LocalFocusManager.current
    val origin = journey.origin
    val dest = effectiveDestination(journey)
    val depIso = journey.actualDepartureUtc ?: journey.revisedDepartureUtc ?: journey.scheduledDepartureUtc
    val depClock = formatJourneyClockTime(depIso, origin?.timeZoneId, strings)
    val depLabel = when {
        journey.actualDepartureUtc != null -> UiTextFlightJourney.TIME_ACTUAL
        journey.revisedDepartureUtc != null -> UiTextFlightJourney.TIME_ESTIMATED
        else -> UiTextFlightJourney.TIME_SCHEDULED
    }
    val observedArrival = journey.actualArrivalUtc ?: journey.revisedArrivalUtc
    // A scheduled arrival belongs to the planned airport, never to the diversion airport.
    val routeArrival = observedArrival ?: journey.scheduledArrivalUtc.takeIf { journey.actualDestination == null }
    val arrClock = formatJourneyClockTime(routeArrival, dest?.timeZoneId, strings)
    val arrLabel = when {
        journey.actualArrivalUtc != null -> UiTextFlightJourney.TIME_ACTUAL
        journey.revisedArrivalUtc != null -> UiTextFlightJourney.TIME_ESTIMATED
        else -> UiTextFlightJourney.TIME_SCHEDULED
    }
    val (reconciledTraveled, reconciledRemaining) = remember(displayedTraveledKm, displayedRemainingKm, journey.progress.totalDistanceKm, unit) {
        reconciledJourneyDistances(displayedTraveledKm, displayedRemainingKm, journey.progress.totalDistanceKm, unit)
    }
    var mobilePlanExpanded by remember(journey.flightId) { mutableStateOf(false) }

    Surface(
        modifier = modifier.fillMaxWidth().testTag("flight-journey-panel"),
        shape = if (compact) RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp) else MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        BoxWithConstraints {
            val effectiveWidth = maxWidth.value / LocalDensity.current.fontScale.coerceAtLeast(1f)
            val wrapMetrics = effectiveWidth < 250f
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = if (compact) 14.dp else 18.dp),
                verticalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 14.dp)
            ) {
                // Origin → Destination route header with explorable IATA codes and tabular clock times.
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.Start) {
                        IataHeaderCode(origin?.iataCode, onAirportClick)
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
                        IataHeaderCode(dest?.iataCode, onAirportClick)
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

                // Key distance / ETA metrics grid (wraps gracefully at 200% font scale).
                val flownVal = reconciledTraveled?.let { formatJourneyDistance(it, unit, strings) } ?: "—"
                val remVal = reconciledRemaining?.let { formatJourneyDistance(it, unit, strings) } ?: "—"
                val arrVal = arrClock ?: strings.text(phaseLabelKey(phase))
                if (wrapMetrics) {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        MetricCell(strings.text(UiTextFlightJourney.FLOWN), flownVal)
                        MetricCell(strings.text(UiTextFlightJourney.REMAINING), remVal)
                        MetricCell(
                            label = strings.text(UiTextFlightJourney.ETA),
                            value = arrVal,
                            valueModifier = Modifier.testTag("flight-journey-arrival-value").semantics {
                                contentDescription = arrClock?.let { strings.text(arrLabel, it) } ?: strings.text(phaseLabelKey(phase))
                            }
                        )
                    }
                } else {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        MetricCell(strings.text(UiTextFlightJourney.FLOWN), flownVal, Modifier.weight(1f))
                        MetricCell(strings.text(UiTextFlightJourney.REMAINING), remVal, Modifier.weight(1f))
                        MetricCell(
                            label = strings.text(UiTextFlightJourney.ETA),
                            value = arrVal,
                            modifier = Modifier.weight(1f),
                            valueModifier = Modifier.testTag("flight-journey-arrival-value").semantics {
                                contentDescription = arrClock?.let { strings.text(arrLabel, it) } ?: strings.text(phaseLabelKey(phase))
                            }
                        )
                    }
                }

                // Replay playback controls for completed flights using an accessible Material 3 Slider.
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
                                    imageVector = if (replayPlaying) TripventoryIcons.Pause else Icons.Filled.PlayArrow,
                                    contentDescription = strings.text(if (replayPlaying) UiTextFlightJourney.PAUSE else UiTextFlightJourney.PLAY),
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                            val sliderValue = (if (isReplaying) replayProgress else (displayedProgressFraction ?: 1.0)).coerceIn(0.0, 1.0).toFloat()
                            val replayLabel = strings.text(UiTextFlightJourney.REPLAY)
                            Slider(
                                value = sliderValue,
                                onValueChange = { onSeekReplay(it.toDouble()) },
                                valueRange = 0f..1f,
                                colors = SliderDefaults.colors(
                                    thumbColor = MaterialTheme.colorScheme.onSurface,
                                    activeTrackColor = MaterialTheme.colorScheme.primary,
                                    inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                                ),
                                modifier = Modifier.weight(1f).testTag("journey-replay-slider").semantics {
                                    contentDescription = replayLabel
                                }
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
                    Row(
                        Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            strings.text("flight_journey.offline_status"),
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        TextButton(
                            onClick = { focusManager.clearFocus(force = true); onRetry() },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("flight-journey-retry")
                        ) {
                            Text(strings.text(UiTextFlightJourney.RETRY))
                        }
                    }
                }

                if (routeLegend != null) {
                    val estimate = routeLegend == GlobeRouteKind.ESTIMATED
                    val routeColor = when (routeLegend) {
                        GlobeRouteKind.LIVE -> TripventorySemanticColors.success
                        GlobeRouteKind.RECORDED -> MaterialTheme.colorScheme.onSurface
                        else -> MaterialTheme.colorScheme.primary
                    }
                    val routeKey = when (routeLegend) {
                        GlobeRouteKind.LIVE -> UiTextFlightJourney.PATH_LIVE
                        GlobeRouteKind.RECORDED -> UiTextFlightJourney.PATH_RECORDED
                        else -> UiTextFlightJourney.PATH_ESTIMATE
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.testTag("journey-route-legend")) {
                        JourneyLineLegend(strings.text(routeKey), routeColor, if (estimate) 5f else null)
                        if (routeHasGaps) JourneyLineLegend(strings.text(UiTextFlightJourney.PATH_GAP), MaterialTheme.colorScheme.onSurfaceVariant, 1f)
                    }
                }
                val note = journeyProvenanceNote(journey, sourcePresentation, strings)
                val showFreshness = !isReplaying && (journey.positionSource == "LIVE_OBSERVED" || journey.positionSource == "LAST_KNOWN") &&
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
                            text = strings.text(UiTextFlightJourney.UPDATED_AGO, formatFreshnessAge(freshnessSeconds, strings)),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f)
                        )
                    }
                }

                if (compact) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                    TextButton(
                        onClick = { mobilePlanExpanded = !mobilePlanExpanded },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("flight-journey-plan-toggle")
                    ) {
                        Icon(TripventoryIcons.Route, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(strings.text(if (mobilePlanExpanded) UiTextFlightJourney.HIDE_PLAN else UiTextFlightJourney.SHOW_PLAN))
                    }
                    if (mobilePlanExpanded) {
                        FlightPlanCard(journey, unit, strings, onAirportClick, embedded = true)
                    }
                }
            }
        }
    }

    // Desktop route plan card: rich itinerary + duration + aircraft details.
    if (!compact) {
        FlightPlanCard(journey, unit, strings, onAirportClick, embedded = false)
    }
}

@Composable
private fun IataHeaderCode(code: String?, onClick: ((String) -> Unit)?) {
    val label = code ?: "—"
    val interactive = code != null && onClick != null
    Text(
        text = label,
        style = MaterialTheme.typography.headlineSmall,
        fontWeight = FontWeight.Bold,
        color = if (interactive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        modifier = if (interactive) {
            Modifier.clip(RoundedCornerShape(8.dp)).clickable { onClick(code) }.padding(horizontal = 2.dp)
                .testTag("journey-header-airport-$code")
        } else Modifier
    )
}

@Composable
private fun FlightPlanCard(
    journey: FlightJourneyDto,
    unit: DistanceUnit,
    strings: UiStrings,
    onAirportClick: ((String) -> Unit)?,
    embedded: Boolean
) {
    val origin = journey.origin
    val plannedDestination = journey.destination
    val totalKm = plannedJourneyDistanceKm(journey)
    val schedDep = formatJourneyClockTime(journey.scheduledDepartureUtc, origin?.timeZoneId, strings)
    val schedArr = formatJourneyClockTime(journey.scheduledArrivalUtc, plannedDestination?.timeZoneId, strings)
    val durationText = remember(journey.scheduledDepartureUtc, journey.scheduledArrivalUtc) {
        formatScheduledDuration(journey.scheduledDepartureUtc, journey.scheduledArrivalUtc)
    }
    val aircraft = listOfNotNull(
        journey.aircraftTypeCode?.takeIf(String::isNotBlank),
        journey.aircraftRegistration?.takeIf(String::isNotBlank)
    ).joinToString(" · ")
    if (totalKm == null && aircraft.isBlank() && origin == null && plannedDestination == null) return

    val inner: @Composable () -> Unit = {
        Column(
            modifier = Modifier.fillMaxWidth().padding(if (embedded) 4.dp else 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(TripventoryIcons.Route, contentDescription = null, modifier = Modifier.size(19.dp), tint = MaterialTheme.colorScheme.primary)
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
                        Column(Modifier.padding(horizontal = 10.dp, vertical = 7.dp), horizontalAlignment = Alignment.End) {
                            Text(strings.text(UiTextFlightJourney.DIRECT_DISTANCE), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                formatJourneyDistance(distance, unit, strings),
                                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
            if (origin != null || plannedDestination != null) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    origin?.let { airport ->
                        JourneyPlanStop(airport.iataCode, airport.name, schedDep, strings, false, "flight-journey-plan-origin", onAirportClick)
                    }
                    if (origin != null && plannedDestination != null) {
                        Box(
                            Modifier.padding(start = 27.dp).width(2.dp).height(12.dp)
                                .clip(RoundedCornerShape(999.dp)).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.30f))
                        )
                    }
                    plannedDestination?.let { airport ->
                        JourneyPlanStop(airport.iataCode, airport.name, schedArr, strings, true, "flight-journey-plan-destination", onAirportClick)
                    }
                }
            }
            if (durationText != null || aircraft.isNotBlank()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    durationText?.let { dur ->
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(strings.text(UiTextFlightJourney.FLIGHT_DURATION), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(dur, style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"), fontWeight = FontWeight.Medium)
                        }
                    }
                    if (aircraft.isNotBlank()) {
                        Row(
                            modifier = Modifier.weight(1f).testTag("flight-journey-plan-aircraft"),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(TripventoryIcons.Flight, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(strings.text("flightd.plane_title"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(aircraft, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }
            }
        }
    }

    if (embedded) {
        inner()
    } else {
        Surface(
            modifier = Modifier.fillMaxWidth().testTag("flight-journey-details-card"),
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) { inner() }
    }
}

private fun formatScheduledDuration(depIso: String?, arrIso: String?): String? {
    if (depIso.isNullOrBlank() || arrIso.isNullOrBlank()) return null
    val dep = runCatching { Instant.parse(depIso) }.getOrNull() ?: return null
    val arr = runCatching { Instant.parse(arrIso) }.getOrNull() ?: return null
    val mins = (arr - dep).inWholeMinutes
    if (mins <= 0L) return null
    val h = mins / 60L
    val m = mins % 60L
    return if (h > 0L) "${h}h ${m.toString().padStart(2, '0')}m" else "${m}m"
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
        Icon(
            TripventoryIcons.Flight,
            null,
            Modifier.size(22.dp).background(MaterialTheme.colorScheme.surfaceContainerLow, CircleShape).padding(2.dp).rotate(90f),
            tint = ink
        )
    }
}

@Composable
private fun JourneyPlanStop(
    code: String,
    airportName: String?,
    scheduledClock: String?,
    strings: UiStrings,
    arrival: Boolean,
    tag: String,
    onAirportClick: ((String) -> Unit)?
) {
    val ink = MaterialTheme.colorScheme.primary
    Row(
        modifier = Modifier.fillMaxWidth().testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Surface(
            modifier = Modifier.width(56.dp).heightIn(min = 48.dp).then(
                if (onAirportClick != null) Modifier.clip(RoundedCornerShape(13.dp)).clickable { onAirportClick(code) } else Modifier
            ),
            color = ink.copy(alpha = if (arrival) 0.15f else 0.07f),
            shape = RoundedCornerShape(13.dp),
            border = BorderStroke(1.dp, ink.copy(alpha = if (arrival) 0.40f else 0.21f))
        ) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 12.dp)) {
                Text(
                    code,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = if (arrival) ink else MaterialTheme.colorScheme.onSurface
                )
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            airportName?.takeIf { it.isNotBlank() }?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
            }
            scheduledClock?.let { time ->
                Text(
                    strings.text(UiTextFlightJourney.TIME_SCHEDULED, time),
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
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

@Composable
private fun JourneyLineLegend(label: String, color: Color, dash: Float?) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(width = 22.dp, height = 10.dp)) {
            drawLine(color, Offset(0f, size.height / 2), Offset(size.width, size.height / 2),
                strokeWidth = 2.dp.toPx(),
                pathEffect = dash?.let { PathEffect.dashPathEffect(floatArrayOf(it.dp.toPx(), 4.dp.toPx())) })
        }
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
