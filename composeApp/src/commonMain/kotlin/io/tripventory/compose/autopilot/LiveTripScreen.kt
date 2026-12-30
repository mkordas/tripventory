package io.tripventory.compose.autopilot

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiTextAutopilot
import io.tripventory.shared.autopilot.AutopilotMode
import io.tripventory.shared.autopilot.AutopilotSample
import io.tripventory.shared.autopilot.AutopilotSegment
import io.tripventory.shared.autopilot.ConfirmedDiscoveryFact
import io.tripventory.shared.autopilot.LiveTripScoringEngine
import io.tripventory.shared.autopilot.PrivacyRedactionEngine
import io.tripventory.shared.autopilot.RadarCandidate
import io.tripventory.shared.autopilot.ReelAspectRatio
import io.tripventory.shared.autopilot.ReelDurationPreset
import io.tripventory.shared.autopilot.TimeMachineEngine
import io.tripventory.shared.autopilot.TrackCleanupAndEditEngine
import io.tripventory.shared.autopilot.TripRecapAndCoverageEngine
import kotlin.math.round

/**
 * Full Tripventory Autopilot cockpit (AP08–AP14, AP17):
 * - Phone: ~60-65% map + expandable bottom panel
 * - Wide desktop: synchronized side panel
 * - Tabs: Discoveries, Cleanup/Segments, Radar, Recap/Coverage, Time Machine, Together
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LiveTripScreen(
    strings: UiStrings,
    tripTitle: String,
    isLive: Boolean,
    isPaused: Boolean,
    segments: List<AutopilotSegment>,
    samples: List<AutopilotSample>,
    discoveries: List<ConfirmedDiscoveryFact>,
    nearbyCandidates: List<RadarCandidate>,
    onTogglePause: () -> Unit,
    onBack: () -> Unit,
    onSaveWant: (String) -> Unit,
    onUndoDiscovery: (String) -> Unit,
    onExportReelJson: (String) -> Unit,
    onCreateTogetherLink: () -> Unit,
    onSplitSegment: (String) -> Unit,
    onMergePrevious: (String) -> Unit,
    onTogglePrivate: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var activeTab by remember { mutableStateOf("DISCOVERIES") }
    var highlightedIndex by remember { mutableStateOf<Int?>(null) }
    var replayProgress by remember { mutableDoubleStateOf(0.5) }
    var discoveryFilter by remember { mutableStateOf("ALL") }
    var reelPreset by remember { mutableStateOf(ReelDurationPreset.REEL_15S) }
    var reelAspect by remember { mutableStateOf(ReelAspectRatio.PORTRAIT_9_16) }

    val scoring = remember { LiveTripScoringEngine() }
    val recapEngine = remember { TripRecapAndCoverageEngine(scoring) }
    val timeMachine = remember { TimeMachineEngine() }
    val privacy = remember { PrivacyRedactionEngine() }
    val scoreSummary = remember(discoveries) { scoring.scoreTrip(discoveries) }
    val tripRecap = remember(tripTitle, segments, discoveries) { recapEngine.buildTripRecap(tripTitle, segments, discoveries) }
    val bestDiscovery = remember(discoveries) { discoveries.filter { it.confirmed && it.score != null }.maxByOrNull { it.score!! } }
    val totalDistanceKm = remember(segments) {
        round(segments.filterNot { it.isPrivate || it.mode == AutopilotMode.IDLE || it.mode == AutopilotMode.TRANSFER }.sumOf { it.distanceMeters } / 10.0) / 100.0
    }
    val currentFrame = remember(replayProgress, segments, samples) {
        timeMachine.frameAt(replayProgress, segments, samples)
    }

    val panelContent: @Composable () -> Unit = {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                .verticalScroll(rememberScrollState())
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Mode tabs
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val tabs = listOf(
                    "DISCOVERIES" to strings.text(UiTextAutopilot.DISCOVERIES_TITLE),
                    "EDITOR" to strings.text(UiTextAutopilot.EDITOR_TITLE),
                    "RADAR" to strings.text(UiTextAutopilot.RADAR_TITLE),
                    "RECAP" to strings.text(UiTextAutopilot.RECAP_TITLE),
                    "TIME" to strings.text(UiTextAutopilot.TIME_MACHINE_TITLE),
                    "TOGETHER" to strings.text(UiTextAutopilot.TOGETHER_TITLE)
                )
                tabs.forEach { (id, label) ->
                    FilterChip(
                        selected = activeTab == id,
                        onClick = { activeTab = id },
                        label = { Text(label, maxLines = 1) },
                        modifier = Modifier.testTag("autopilot-tab-${id.lowercase()}")
                    )
                }
            }

            when (activeTab) {
                "DISCOVERIES" -> {
                    // Highlight moment for 9.5+ Champagne Gold (AP09)
                    if (bestDiscovery != null && (bestDiscovery.score ?: 0.0) >= 9.5) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = TripventorySemanticColors.achievementContainer,
                            border = BorderStroke(1.dp, TripventorySemanticColors.achievement),
                            modifier = Modifier.fillMaxWidth().testTag("autopilot-gold-moment")
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = "${bestDiscovery.name} · ${bestDiscovery.score}/10",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = TripventorySemanticColors.onAchievementContainer
                                )
                                Text(
                                    text = strings.text(UiTextAutopilot.SCORE_TITLE) + ": ${scoreSummary.descriptiveScore ?: "—"}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TripventorySemanticColors.onAchievementContainer.copy(alpha = 0.85f)
                                )
                            }
                        }
                    }

                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            "ALL" to UiTextAutopilot.FILTER_ALL,
                            "NEW" to UiTextAutopilot.FILTER_NEW,
                            "TOP" to UiTextAutopilot.FILTER_TOP,
                            "REVIEW" to UiTextAutopilot.FILTER_REVIEW
                        ).forEach { (key, textKey) ->
                            FilterChip(
                                selected = discoveryFilter == key,
                                onClick = { discoveryFilter = key },
                                label = { Text(strings.text(textKey)) }
                            )
                        }
                    }

                    val filtered = discoveries.filter { d ->
                        when (discoveryFilter) {
                            "NEW" -> d.isFirstVisit
                            "TOP" -> (d.score ?: 0.0) >= 9.0
                            "REVIEW" -> !d.confirmed
                            else -> true
                        }
                    }
                    filtered.forEachIndexed { idx, d ->
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            onClick = { highlightedIndex = idx.coerceAtMost(samples.lastIndex.coerceAtLeast(0)) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(d.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        "${d.countryCode} · ${d.score?.let { "$it/10" } ?: "—"} · ${if (d.confirmed) "Confirmed" else "To review"}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                TextButton(onClick = { onUndoDiscovery(d.geoEntityId) }) {
                                    Text(strings.text(UiTextAutopilot.DISCOVERY_UNDO))
                                }
                            }
                        }
                    }
                }

                "EDITOR" -> {
                    val cleanup = remember(samples) { TrackCleanupAndEditEngine().cleanTrack(samples) }
                    Text(
                        text = "${cleanup.cleanedPoints.size} / ${cleanup.rawPoints.size} clean points · ${cleanup.tunnelGaps.size} gaps",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    segments.forEachIndexed { idx, seg ->
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                                    Text(
                                        "${seg.mode.name} · ${round(seg.distanceMeters / 10.0) / 100.0} km",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = autopilotModeColor(seg.mode)
                                    )
                                    Text(seg.provenance.name, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    OutlinedButton(onClick = { onSplitSegment(seg.id) }) { Text(strings.text(UiTextAutopilot.EDITOR_SPLIT)) }
                                    if (idx > 0) {
                                        OutlinedButton(onClick = { onMergePrevious(seg.id) }) { Text(strings.text(UiTextAutopilot.EDITOR_MERGE)) }
                                    }
                                    FilterChip(
                                        selected = seg.isPrivate,
                                        onClick = { onTogglePrivate(seg.id) },
                                        label = { Text(strings.text(UiTextAutopilot.EDITOR_PRIVATE)) }
                                    )
                                }
                            }
                        }
                    }
                }

                "RADAR" -> {
                    Text(strings.text(UiTextAutopilot.RADAR_DONT_MISS), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    nearbyCandidates.filterNot { it.visited }.take(6).forEach { c ->
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(c.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        "${c.score?.let { "$it/10" } ?: "—"} · ${c.categoryCode}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Button(onClick = { onSaveWant(c.geoEntityId) }) {
                                    Text(strings.text(UiTextAutopilot.RADAR_SAVE_WANT))
                                }
                            }
                        }
                    }
                }

                "RECAP" -> {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(strings.text(UiTextAutopilot.RECAP_TITLE), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Text("${tripRecap.totalDistanceKm} km · ${tripRecap.totalCountriesCount} countries · ${tripRecap.totalDiscoveriesCount} discoveries")
                            Text(
                                "${strings.text(UiTextAutopilot.SCORE_TITLE)}: ${scoreSummary.descriptiveScore ?: "—"} (${scoreSummary.diversityCategoryCount} categories)",
                                style = MaterialTheme.typography.bodySmall,
                                color = TripventorySemanticColors.achievement
                            )
                        }
                    }
                    tripRecap.days.forEach { day ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text("${strings.text(UiTextAutopilot.RECAP_DAILY)} · ${day.localDate}", fontWeight = FontWeight.SemiBold)
                                Text(
                                    "${day.totalDistanceKm} km · +${day.filteredElevationGainM.toInt()} m · ${day.movingTimeMinutes}m moving",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                "TIME" -> {
                    Text(
                        text = "${currentFrame.localDate} · ${currentFrame.mode.name} · ${currentFrame.cumulativeDistanceKm} km",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Slider(
                        value = replayProgress.toFloat(),
                        onValueChange = { replayProgress = it.toDouble() },
                        modifier = Modifier.fillMaxWidth().testTag("autopilot-timemachine-slider")
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ReelDurationPreset.entries.forEach { preset ->
                            FilterChip(
                                selected = reelPreset == preset,
                                onClick = { reelPreset = preset },
                                label = { Text("${preset.seconds}s") }
                            )
                        }
                        ReelAspectRatio.entries.forEach { aspect ->
                            FilterChip(
                                selected = reelAspect == aspect,
                                onClick = { reelAspect = aspect },
                                label = { Text(aspect.label) }
                            )
                        }
                    }
                    Button(
                        onClick = {
                            val manifest = timeMachine.buildReelManifest(
                                title = tripTitle,
                                preset = reelPreset,
                                aspect = reelAspect,
                                segments = segments,
                                samples = samples,
                                highlightTitle = bestDiscovery?.name,
                                highlightScore = bestDiscovery?.score,
                                redactPrivate = true
                            )
                            onExportReelJson(timeMachine.encodeManifestJson(manifest))
                        },
                        modifier = Modifier.testTag("autopilot-export-reel-btn")
                    ) {
                        Text(strings.text(UiTextAutopilot.TIME_MACHINE_EXPORT))
                    }
                }

                "TOGETHER" -> {
                    Text(
                        text = strings.text(UiTextAutopilot.TOGETHER_NOTE),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    val safeHint = privacy.buildSafeQrPayload("preview-token")
                    Text("QR: $safeHint", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                    Button(onClick = onCreateTogetherLink, modifier = Modifier.testTag("autopilot-together-create-btn")) {
                        Text(strings.text(UiTextAutopilot.TOGETHER_CREATE))
                    }
                }
            }
            Spacer(Modifier.height(64.dp))
        }
    }

    val mapWithOverlay: @Composable (Modifier) -> Unit = { mapMod ->
        Box(modifier = mapMod) {
            LiveTripMapCanvas(
                samples = samples,
                segments = segments,
                attributionText = strings.text(UiTextAutopilot.ATTRIBUTION_ATLAS),
                highlightedDiscoveryIndex = highlightedIndex,
                modifier = Modifier.fillMaxSize()
            )
            // Floating LIVE summary card (AP08)
            Surface(
                color = Color(0xE6101522),
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(12.dp)
                    .fillMaxWidth()
                    .testTag("autopilot-live-summary-card")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TextButton(onClick = onBack) { Text("←") }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${if (isLive && !isPaused) "● " else ""}$tripTitle",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "$totalDistanceKm km · ${discoveries.size} places · ★ ${scoreSummary.descriptiveScore ?: "—"}",
                            style = MaterialTheme.typography.bodySmall,
                            color = TripventorySemanticColors.hub
                        )
                    }
                    Button(
                        onClick = onTogglePause,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isPaused) TripventorySemanticColors.hub else MaterialTheme.colorScheme.surfaceContainerHighest,
                            contentColor = if (isPaused) TripventorySemanticColors.onSuccess else MaterialTheme.colorScheme.onSurface
                        ),
                        modifier = Modifier.testTag("autopilot-live-pause-resume")
                    ) {
                        Text(if (isPaused) strings.text(UiTextAutopilot.RESUME) else strings.text(UiTextAutopilot.PAUSE))
                    }
                }
            }
        }
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize().testTag("autopilot-live-screen")) {
        val wide = maxWidth >= 840.dp
        if (wide) {
            Row(modifier = Modifier.fillMaxSize()) {
                mapWithOverlay(Modifier.weight(1.4f).fillMaxHeight())
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.width(1.dp).fillMaxHeight())
                Box(modifier = Modifier.weight(1f).fillMaxHeight()) { panelContent() }
            }
        } else {
            Column(modifier = Modifier.fillMaxSize()) {
                mapWithOverlay(Modifier.weight(0.60f).fillMaxWidth())
                Box(modifier = Modifier.weight(0.40f).fillMaxWidth()) { panelContent() }
            }
        }
    }
}
