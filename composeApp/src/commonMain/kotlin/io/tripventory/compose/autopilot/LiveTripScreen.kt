package io.tripventory.compose.autopilot

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiTextAutopilot
import io.tripventory.compose.platformCopyText
import io.tripventory.shared.autopilot.AutopilotSegment
import io.tripventory.shared.autopilot.FlightSplitOutcome
import io.tripventory.shared.autopilot.IncognitoPreset
import kotlin.math.round

private enum class SheetDetent { MINIMAL, PARTIAL, FULL }

/**
 * Full-screen interactive Tripventory Autopilot cockpit (AP03–AP19, F03, F04, F12, F14, F16).
 *
 * - Phone (`maxWidth < 840.dp`): full-screen map behind a 3-detent sheet (`MINIMAL` / `PARTIAL` / `FULL`).
 * - Desktop (`maxWidth >= 840.dp`): side-by-side interactive 2D/3D atlas + 420 dp control panel.
 * - Zero fake data, zero stub callbacks: every button delegates straight to [AutopilotAccountController].
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LiveTripScreen(
    strings: UiStrings,
    controller: AutopilotAccountController,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val segments = controller.effectiveSegments()
    val samples = controller.effectiveSamples()
    val discoveries = controller.discoveries
    val nearby = controller.nearbyCandidates

    val flightTracks = remember(samples, segments, controller.privacyZones) {
        if (segments.none { it.mode == io.tripventory.shared.autopilot.AutopilotMode.PLANE && !it.isPrivate }) emptyList()
        else io.tripventory.shared.autopilot.recordedFlightTracks(
            segments, io.tripventory.shared.autopilot.AutopilotPublicProjection.build(
                "", segments, samples, emptyList(), controller.privacyZones
            )
        )
    }
    var flightKey by remember(controller.selectedTrip?.id) { mutableStateOf<String?>(null) }
    val focusedFlight = flightTracks.firstOrNull { it.key == flightKey }
    var selectedTab by remember { mutableIntStateOf(0) }
    var is3D by remember { mutableStateOf(true) }
    var zoomMultiplier by remember { mutableFloatStateOf(1f) }
    var panOffset by remember { mutableStateOf(Offset.Zero) }
    var detent by remember { mutableStateOf(SheetDetent.PARTIAL) }
    var replayFraction by remember { mutableFloatStateOf(1f) }
    var replayActive by remember { mutableStateOf(false) }
    var exportAspect by remember { mutableStateOf("9:16") }
    var exportDuration by remember { mutableIntStateOf(15) }
    var exportStatus by remember { mutableStateOf<String?>(null) }
    var shareLivePosition by remember { mutableStateOf(false) }
    var selectedEditPointIndex by remember(controller.selectedTrip?.id) { mutableIntStateOf(0) }

    val statusText = when {
        controller.isPaused -> strings.text(UiTextAutopilot.STATUS_PAUSED)
        controller.hasPendingFlightConfirmation -> strings.text(UiTextAutopilot.FLIGHT_AWAITING_CONFIRM)
        controller.isRecordingFlight -> strings.text(UiTextAutopilot.FLIGHT_RECORDING)
        controller.isNoGpsSignal -> strings.text(UiTextAutopilot.FLIGHT_NO_GPS)
        controller.lastStartedNextLegTitle != null && controller.isRecordingActive ->
            "${strings.text(UiTextAutopilot.FLIGHT_STARTED_NEXT)}: ${controller.lastStartedNextLegTitle}"
        controller.isRecordingActive -> strings.text(UiTextAutopilot.STATUS_LIVE)
        replayActive -> "Replay"
        else -> strings.text(UiTextAutopilot.STATUS_OFF)
    }

    val panelContent: @Composable () -> Unit = {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (controller.lastError != null) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth().testTag("autopilot-cockpit-error")
                ) {
                    Text(
                        text = controller.lastError.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }
            if (controller.statusNotice != null) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = TripventorySemanticColors.successContainer,
                    modifier = Modifier.fillMaxWidth().testTag("autopilot-cockpit-notice")
                ) {
                    Text(
                        text = controller.statusNotice.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = TripventorySemanticColors.onSuccessContainer,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            // Smart Flight Split prompt (AP05 / R06) — never uses click time or hardcoded startNext=true.
            when (val split = controller.flightSplitPrompt) {
                is FlightSplitOutcome.CandidatePrompt -> {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = BorderStroke(1.dp, TripventorySemanticColors.achievement),
                        modifier = Modifier.fillMaxWidth().testTag("autopilot-flight-split-prompt")
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = listOfNotNull(split.departureIata, split.arrivalIata).joinToString(" → ").ifBlank { strings.text(UiTextAutopilot.TITLE) },
                                fontWeight = FontWeight.Bold,
                                style = MaterialTheme.typography.titleSmall
                            )
                            val flightId = split.candidateFlightId
                            val departure = split.departureEvidenceMs
                            val landing = split.landingEvidenceMs
                            if (flightId != null && departure != null) {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Button(onClick = {
                                        controller.executeFlightSplit(flightId, departure, startNext = false)
                                    }) { Text(strings.text(UiTextAutopilot.FINISH)) }
                                    if (controller.prefs.autoStartAfterFlight && landing != null && landing >= departure) {
                                        OutlinedButton(onClick = {
                                            controller.executeFlightSplit(flightId, departure, startNext = true, nextTripStartAtMs = landing)
                                        }) { Text(strings.text(UiTextAutopilot.EDITOR_SPLIT)) }
                                    }
                                }
                            }
                        }
                    }
                }
                is FlightSplitOutcome.SplitExecuted -> {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = BorderStroke(1.dp, TripventorySemanticColors.achievement),
                        modifier = Modifier.fillMaxWidth().testTag("autopilot-flight-split-prompt")
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(split.journeyTitle, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                            Button(onClick = {
                                controller.executeFlightSplit(
                                    flightSegmentId = split.linkedFlightSegmentId,
                                    finishAtMs = split.finishedAtMs,
                                    startNext = split.nextTripId != null,
                                    nextTripStartAtMs = split.nextTripStartedAtMs
                                )
                            }) { Text(strings.text(UiTextAutopilot.FINISH)) }
                        }
                    }
                }
                else -> Unit
            }

            // Live Score / Metrics strip
            val score = controller.scoreSummary
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MetricPill(
                    label = strings.text(UiTextAutopilot.METRIC_DISTANCE),
                    value = "${controller.activeDistanceKm} km",
                    modifier = Modifier.weight(1f)
                )
                MetricPill(
                    label = strings.text(UiTextAutopilot.METRIC_DISCOVERIES),
                    value = "${controller.activeDiscoveryCount}",
                    modifier = Modifier.weight(1f)
                )
                MetricPill(
                    label = strings.text(UiTextAutopilot.METRIC_SCORE),
                    value = score?.descriptiveScore?.let { "${round(it * 10) / 10.0}/10" } ?: "—",
                    modifier = Modifier.weight(1f)
                )
            }

            if (flightTracks.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    flightTracks.forEachIndexed { index, track ->
                        val route = controller.recordedFlightLabel(track.flightId) ?: "#${index + 1}"
                        FilterChip(
                            selected = focusedFlight == track,
                            onClick = {
                                flightKey = if (flightKey == track.key) null else track.key
                                zoomMultiplier = 1f
                                panOffset = Offset.Zero
                                replayFraction = 1f
                                replayActive = false
                            },
                            label = {
                                Text("✈  ${strings.text(UiTextAutopilot.FLIGHT_TRACK)} · $route · ${round(track.distanceMeters / 100.0) / 10.0} km")
                            },
                            modifier = Modifier.testTag("autopilot-flight-track-$index")
                        )
                    }
                }
                focusedFlight?.let { track ->
                    val metrics = listOfNotNull(
                        track.peakAltitudeMeters?.let { "${strings.text(UiTextAutopilot.FLIGHT_MAX)}\u00A0${round(it).toInt()}\u00A0m" },
                        track.peakSpeedKmh?.let { "${strings.text(UiTextAutopilot.FLIGHT_MAX)}\u00A0${round(it).toInt()}\u00A0km/h" },
                        "${strings.text(UiTextAutopilot.FLIGHT_PARTS)}:\u00A0${track.runs.size}"
                    )
                    Text(metrics.joinToString("  ·  "), style = MaterialTheme.typography.bodyMedium,
                        color = Color(0xFFD8B4FE), modifier = Modifier.testTag("autopilot-flight-metrics"))
                }
            }

            // Primary Tabs (Discoveries, Radar, Segments, Replay/Export, Recap, Together)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(
                    0 to strings.text(UiTextAutopilot.DISCOVERIES_TITLE),
                    1 to strings.text(UiTextAutopilot.RADAR_TITLE),
                    2 to strings.text(UiTextAutopilot.EDITOR_TITLE),
                    3 to strings.text(UiTextAutopilot.TIME_MACHINE_TITLE),
                    4 to strings.text(UiTextAutopilot.RECAP_TITLE),
                    5 to strings.text(UiTextAutopilot.TOGETHER_TITLE)
                ).forEach { (idx, label) ->
                    FilterChip(
                        selected = selectedTab == idx,
                        onClick = { selectedTab = idx },
                        label = { Text(label) },
                        modifier = Modifier.testTag("autopilot-tab-$idx")
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            when (selectedTab) {
                0 -> {
                    if (discoveries.isEmpty()) {
                        EmptyTabHint("Confirmed visits appear here automatically after dwell detection or check-ins.")
                    } else {
                        discoveries.forEach { d ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                modifier = Modifier.fillMaxWidth().testTag("autopilot-discovery-${d.geoEntityId}")
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(d.name, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                                        val statusTag = when {
                                            d.episodeId != null && d.episodeId in controller.pendingUndoRetryIds -> " · ${strings.text(UiTextAutopilot.ACTION_RETRY)}"
                                            d.pendingSync -> " · ${strings.text(UiTextAutopilot.STATUS_PENDING)}"
                                            !d.isFirstVisit -> " · ${strings.text(UiTextAutopilot.STATUS_REPEAT)}"
                                            else -> ""
                                        }
                                        Text(
                                            "${d.categoryCode} · ${d.countryCode}${d.score?.let { " · ${round(it * 10) / 10.0}/10" } ?: ""}$statusTag",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    val canUndo = d.source != "MANUAL" && d.source != "MANUAL_CHECKIN" &&
                                        (d.visitId != null || d.suggestionId != null)
                                    if (canUndo) {
                                        TextButton(
                                            onClick = { controller.undoDiscoveryEpisode(d, suppressFuture = false) },
                                            modifier = Modifier.testTag("autopilot-undo-${d.geoEntityId}")
                                        ) {
                                            Text(
                                                if (d.episodeId != null && d.episodeId in controller.pendingUndoRetryIds) strings.text(UiTextAutopilot.ACTION_RETRY)
                                                else strings.text(UiTextAutopilot.DISCOVERY_UNDO)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                1 -> {
                    if (nearby.isEmpty()) {
                        EmptyTabHint("No nearby catalogued places loaded yet.")
                    } else {
                        nearby.forEach { c ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                modifier = Modifier.fillMaxWidth().testTag("autopilot-radar-${c.geoEntityId}")
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(c.name, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                                        Text(
                                            "${c.categoryCode}${c.score?.let { " · ${round(it * 10) / 10.0}/10" } ?: ""}${if (c.visited) " · Visited" else ""}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    OutlinedButton(
                                        onClick = { controller.saveWant(c.geoEntityId) },
                                        enabled = !c.wanted,
                                        modifier = Modifier.testTag("autopilot-want-${c.geoEntityId}")
                                    ) { Text(if (c.wanted) "Saved" else "Want") }
                                }
                            }
                        }
                    }
                }
                2 -> {
                    LiveTripPointBoundaryEditor(
                        strings = strings,
                        samples = samples,
                        segments = segments,
                        selectedIndex = selectedEditPointIndex,
                        canSplitBackendTrip = controller.selectedTrip?.let { t ->
                            !controller.isRecordingActive &&
                                !controller.prefs.onDeviceOnly &&
                                controller.prefs.cloudTrackSync &&
                                controller.consents.cloudTrackSync &&
                                controller.captureSession?.isTripLocalOnly(t.id) != true
                        } == true,
                        conflictMessage = controller.topologyConflictMessage,
                        onSelectIndex = { selectedEditPointIndex = it },
                        onSplitTripAtSample = { pt -> controller.splitTripAtSample(pt) },
                        onOverrideModeAtSample = { seg, mode -> controller.overrideSegmentMode(seg.id, mode) },
                        onReloadTrip = { controller.reloadSelectedTrip() }
                    )
                    if (controller.canUndoEdit) {
                        OutlinedButton(
                            onClick = controller::undoLastEdit,
                            modifier = Modifier.testTag("autopilot-segments-undo")
                        ) { Text(strings.text(UiTextAutopilot.EDITOR_UNDO)) }
                    }
                    if (segments.isEmpty()) {
                        EmptyTabHint("Recorded or synced transport segments appear here.")
                    } else {
                        segments.forEachIndexed { idx, seg ->
                            SegmentRow(
                                seg = seg,
                                strings = strings,
                                canMergePrev = idx > 0,
                                onSplit = { controller.splitSegment(seg.id) },
                                onMergePrev = { controller.mergePrevious(seg.id) },
                                onTogglePrivate = { controller.toggleSegmentPrivate(seg.id) }
                            )
                        }
                    }
                }
                3 -> {
                    Text("Time Machine Replay", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Slider(
                        value = replayFraction,
                        onValueChange = {
                            replayActive = true
                            replayFraction = it
                        },
                        valueRange = 0.05f..1f,
                        modifier = Modifier.testTag("autopilot-replay-slider")
                    )
                    Text(
                        text = "${(replayFraction * 100).toInt()}% of route timeline",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Text("Media Export (Zero EXIF/GPS Metadata)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("9:16", "1:1", "16:9").forEach { ratio ->
                            FilterChip(
                                selected = exportAspect == ratio,
                                onClick = { exportAspect = ratio },
                                label = { Text(ratio) },
                                modifier = Modifier.testTag("autopilot-aspect-${ratio.replace(':', 'x')}")
                            )
                        }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(0 to "PNG Poster", 15 to "15s Reel", 30 to "30s Reel", 60 to "60s Reel").forEach { (sec, lbl) ->
                            FilterChip(
                                selected = exportDuration == sec,
                                onClick = { exportDuration = sec },
                                label = { Text(lbl) },
                                modifier = Modifier.testTag("autopilot-duration-$sec")
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                exportStatus = "Rendering…"
                                controller.exportMedia(
                                    aspectRatio = exportAspect,
                                    durationSeconds = exportDuration,
                                    style = if (is3D) "3D" else "2D"
                                ) { res ->
                                    exportStatus = res.fold(onSuccess = { it }, onFailure = { "Error: ${it.message}" })
                                }
                            },
                            modifier = Modifier.testTag("autopilot-export-btn")
                        ) { Text(if (exportDuration == 0) "Export Poster" else "Export Media") }
                        OutlinedButton(
                            onClick = {
                                controller.cancelExport()
                                exportStatus = strings.text(UiTextAutopilot.ACTION_CANCEL)
                            },
                            modifier = Modifier.testTag("autopilot-export-cancel")
                        ) { Text(strings.text(UiTextAutopilot.ACTION_CANCEL)) }
                    }
                    exportStatus?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = TripventorySemanticColors.hub, modifier = Modifier.testTag("autopilot-export-status"))
                    }
                }
                4 -> {
                    val rec = controller.records
                    if (rec != null) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier.fillMaxWidth().testTag("autopilot-records-card")
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(strings.text(UiTextAutopilot.RECORDS_TITLE), fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleSmall)
                                Text("Car km: ${round(rec.totalCarKm * 10) / 10.0} km", style = MaterialTheme.typography.bodySmall)
                                Text("Highest point: ${rec.highestPointName ?: "—"}", style = MaterialTheme.typography.bodySmall)
                                Text("Islands: ${rec.islandCount} · Top 100: ${rec.top100Count}", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    val cov = controller.coverageReport
                    if (cov != null) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier.fillMaxWidth().testTag("autopilot-coverage-card")
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("Coverage · ${cov.regionLabel}", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "${cov.visitedCount} / ${cov.totalQualifiedCount ?: "?"}${cov.coveragePercent?.let { " ($it%)" } ?: ""}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = TripventorySemanticColors.hub
                                )
                                Text(cov.criteriaLabel, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    controller.dailyRecaps.forEach { day ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(day.localDate, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    "${day.totalDistanceKm} km · ${day.newDiscoveriesCount} new · ${day.movingTimeMinutes} min moving",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
                5 -> {
                    Text(
                        text = "Shares default to ONLY_ME. Participants never inherit visits, TP, or private zones.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Allow coarse live position", style = MaterialTheme.typography.bodyMedium)
                        Switch(checked = shareLivePosition, onCheckedChange = { shareLivePosition = it })
                    }
                    Button(
                        onClick = {
                            controller.createTogetherShareAndInvite(
                                title = controller.activeTripTitle.ifBlank { "Shared trip" },
                                livePositionEnabled = shareLivePosition
                            )
                        },
                        enabled = !controller.busy,
                        modifier = Modifier.testTag("autopilot-together-create")
                    ) { Text("Create expiring invite & QR") }

                    controller.latestInvite?.let { invite ->
                        val url = "#/together/${invite.token}"
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier.fillMaxWidth().testTag("autopilot-together-invite-card")
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                QrCodeCanvas(payload = url, size = 148.dp)
                                Text(
                                    url,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TripventorySemanticColors.hub,
                                    modifier = Modifier.testTag("autopilot-together-invite-url")
                                )
                                OutlinedButton(
                                    onClick = { platformCopyText(url) },
                                    modifier = Modifier.testTag("autopilot-together-copy")
                                ) { Text(strings.text(UiTextAutopilot.ACTION_COPY_LINK)) }
                            }
                        }
                    }

                    controller.shares.forEach { s ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier.fillMaxWidth().testTag("autopilot-share-${s.id}")
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(s.title, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                                    Text(
                                        "${if (s.revoked) "REVOKED" else s.visibility} · ${s.scope}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (s.revoked) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (!s.revoked) {
                                    TextButton(
                                        onClick = { controller.revokeTogetherShare(s.id) },
                                        modifier = Modifier.testTag("autopilot-share-revoke-${s.id}")
                                    ) { Text(strings.text(UiTextAutopilot.TOGETHER_REVOKE), color = MaterialTheme.colorScheme.error) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    val mapBlock: @Composable (Modifier) -> Unit = { mapMod ->
        Box(modifier = mapMod) {
            LiveTripMapCanvas(
                segments = segments,
                samples = samples,
                discoveries = discoveries,
                is3D = is3D,
                zoomMultiplier = zoomMultiplier,
                panOffset = panOffset,
                onTransformGesture = { pan, zoom ->
                    zoomMultiplier = (zoomMultiplier * zoom).coerceIn(0.8f, 16f)
                    panOffset += pan
                },
                replayFraction = if (replayActive) replayFraction else null,
                privacyZones = controller.privacyZones,
                flightKey = focusedFlight?.key,
                highlightedSampleSeq = if (selectedTab == 2) samples.getOrNull(selectedEditPointIndex)?.sequenceNo else null
            )

            // Floating map controls (2D/3D, Zoom +/-, Recenter)
            Column(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                MapControlChip(if (is3D) "3D" else "2D", "autopilot-map-3d-toggle") { is3D = !is3D }
                MapControlChip("+", "autopilot-map-zoom-in") { zoomMultiplier = (zoomMultiplier * 1.4f).coerceAtMost(16f) }
                MapControlChip("−", "autopilot-map-zoom-out") { zoomMultiplier = (zoomMultiplier / 1.4f).coerceAtLeast(0.8f) }
                MapControlChip("◎", "autopilot-map-recenter") { zoomMultiplier = 1f; panOffset = Offset.Zero }
            }
        }
    }

    Surface(
        modifier = modifier.fillMaxSize().testTag("autopilot-live-screen"),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Top bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(onClick = onBack, modifier = Modifier.testTag("autopilot-back-btn")) {
                    Text("←")
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = controller.activeTripTitle.ifBlank { strings.text(UiTextAutopilot.TITLE) },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(
                            Modifier.size(7.dp).background(
                                when {
                                    controller.isRecordingActive && !controller.isPaused -> TripventorySemanticColors.hub
                                    controller.isPaused -> TripventorySemanticColors.warning
                                    else -> MaterialTheme.colorScheme.outline
                                }, CircleShape
                            )
                        )
                        Text(statusText, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (controller.isRecordingActive || controller.isPaused) {
                    OutlinedButton(onClick = controller::togglePause, modifier = Modifier.testTag("autopilot-live-pause-btn")) {
                        Text(if (controller.isPaused) strings.text(UiTextAutopilot.RESUME) else strings.text(UiTextAutopilot.PAUSE))
                    }
                    TextButton(onClick = controller::finishTrip, modifier = Modifier.testTag("autopilot-live-finish-btn")) {
                        Text(strings.text(UiTextAutopilot.FINISH))
                    }
                } else {
                    TextButton(
                        onClick = {
                            if (controller.incognitoPreset != null) controller.clearIncognito()
                            else controller.activateIncognito(IncognitoPreset.MIN_15)
                        },
                        modifier = Modifier.testTag("autopilot-live-incognito-btn")
                    ) { Text(if (controller.incognitoPreset != null) strings.text(UiTextAutopilot.INCOGNITO_EXIT) else strings.text(UiTextAutopilot.PRIVACY_INCOGNITO)) }
                }
            }

            // Adaptive full-screen split: desktop side-by-side vs phone 3-detent sheet
            BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
                val isDesktop = maxWidth >= 840.dp
                if (isDesktop) {
                    Row(modifier = Modifier.fillMaxSize()) {
                        mapBlock(Modifier.weight(1f).fillMaxHeight())
                        Surface(
                            modifier = Modifier.width(420.dp).fillMaxHeight(),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            panelContent()
                        }
                    }
                } else {
                    val mapWeight = when (detent) {
                        SheetDetent.MINIMAL -> 0.80f
                        SheetDetent.PARTIAL -> 0.56f
                        SheetDetent.FULL -> 0.16f
                    }
                    Column(modifier = Modifier.fillMaxSize()) {
                        mapBlock(Modifier.fillMaxWidth().weight(mapWeight))
                        Surface(
                            modifier = Modifier.fillMaxWidth().weight(1f - mapWeight),
                            shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Column(modifier = Modifier.fillMaxSize()) {
                                // Detent toggle handle
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            detent = when (detent) {
                                                SheetDetent.MINIMAL -> SheetDetent.PARTIAL
                                                SheetDetent.PARTIAL -> SheetDetent.FULL
                                                SheetDetent.FULL -> SheetDetent.MINIMAL
                                            }
                                        }
                                        .padding(vertical = 8.dp)
                                        .testTag("autopilot-sheet-detent"),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Box(
                                        Modifier.width(44.dp).height(4.dp)
                                            .background(MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(999.dp))
                                    )
                                }
                                Box(modifier = Modifier.weight(1f)) { panelContent() }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MapControlChip(label: String, tag: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = Color(0xDD0F172A),
        border = BorderStroke(1.dp, Color(0xFF334155)),
        modifier = Modifier.size(40.dp).testTag(tag)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = Color.White)
        }
    }
}

@Composable
private fun MetricPill(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainer
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun EmptyTabHint(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(vertical = 8.dp)
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SegmentRow(
    seg: AutopilotSegment,
    strings: UiStrings,
    canMergePrev: Boolean,
    onSplit: () -> Unit,
    onMergePrev: () -> Unit,
    onTogglePrivate: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth().testTag("autopilot-seg-${seg.id}")
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("${humanizeAutopilotMode(seg.mode)}${if (seg.isPrivate) " · Private" else ""}", fontWeight = FontWeight.SemiBold)
                Text("${round(seg.distanceMeters / 100.0) / 10.0} km", style = MaterialTheme.typography.labelMedium, color = TripventorySemanticColors.hub)
            }
            Text("${seg.startLocalDate} · ${humanizeEnumToken(seg.provenance.name)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(onClick = onSplit, modifier = Modifier.testTag("autopilot-split-${seg.id}")) { Text(strings.text(UiTextAutopilot.EDITOR_SPLIT)) }
                if (canMergePrev) {
                    OutlinedButton(onClick = onMergePrev, modifier = Modifier.testTag("autopilot-merge-${seg.id}")) { Text(strings.text(UiTextAutopilot.EDITOR_MERGE)) }
                }
                OutlinedButton(onClick = onTogglePrivate, modifier = Modifier.testTag("autopilot-private-${seg.id}")) {
                    Text(if (seg.isPrivate) strings.text(UiTextAutopilot.EDITOR_MAKE_PUBLIC) else strings.text(UiTextAutopilot.EDITOR_PRIVATE))
                }
            }
        }
    }
}
