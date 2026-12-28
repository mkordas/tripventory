package io.tripventory.compose.wrapped

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.tripventory.compose.FlightReferenceNames
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiTextDiscovery
import io.tripventory.compose.UiTextWrapped
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.common.rememberReducedMotion
import io.tripventory.compose.globe.*
import io.tripventory.compose.platformPrefersReducedMotion
import io.tripventory.compose.platformUsesWheelZoom
import io.tripventory.compose.resources.Res
import io.tripventory.compose.resources.worldmark_aircraft
import io.tripventory.compose.resources.worldmark_airports
import io.tripventory.compose.resources.worldmark_countries
import io.tripventory.compose.resources.worldmark_places
import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.domain.wrapped.AtlasRing
import io.tripventory.shared.domain.wrapped.AtlasRingDomain
import io.tripventory.compose.map.WorldMapData
import io.tripventory.compose.map.loadFlightRouteBasemap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource

@Composable
internal fun WorldmarkCard(
    snapshot: WorldmarkSnapshot, labels: Map<String, String>,
    worldmark: WorldmarkReturn, navigate: (AppRoute) -> Unit, onDismiss: () -> Unit
) {
    val rings = snapshot.rings
    val gestureHint = LocalUiStrings.current.text(
        if (platformUsesWheelZoom()) "wrapped.worldmark_gestures_wheel" else "wrapped.worldmark_gestures"
    )
    // Only the first expansion after Back inherits the old offsets. New selections reveal normally.
    var restored by remember { mutableStateOf(worldmark.position) }
    var expanded by remember { mutableStateOf(restored?.index) }
    val motion = remember { restored?.motion ?: WorldmarkMotion() }
    var referenceReady by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        FlightReferenceNames.ensureLoaded()
        referenceReady = true
    }
    val strings = LocalUiStrings.current
    val colors = MaterialTheme.colorScheme
    var selected by remember { mutableIntStateOf(restored?.index ?: 0) }
    var showLegend by remember { mutableStateOf(restored?.legend ?: true) }
    val space = remember { globePalette().space }
    val accent = rings[selected].domain.orbitColor()
    // The page selection container lives in a separate layout tree from the dialog on Wasm.
    DisableSelection {
        Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            val focus = LocalFocusManager.current
            val scroll = rememberScrollState(restored?.scroll ?: 0)
            val reduced = rememberReducedMotion() || platformPrefersReducedMotion()
            var heroHeight by remember { mutableIntStateOf(0) }
            val visible by remember { derivedStateOf { scroll.value < heroHeight } }
            // Reveal the expanded list after layout, keeping the category controls in view.
            // Back restores the saved outer and inner offsets without a second reveal.
            LaunchedEffect(expanded) {
                if (expanded != null && restored == null) {
                    // Measure the new content once. Reopening tips must retain its own scroll-to-top.
                    withFrameNanos { }
                    scroll.scrollTo(minOf(heroHeight, scroll.maxValue))
                }
            }
            RunWorldmarkMotion(motion, reduced, visible)
            val scope = rememberCoroutineScope()
            val largeText = LocalDensity.current.fontScale > 1.25f
            Surface(
                modifier = Modifier.padding(16.dp).widthIn(max = 460.dp).fillMaxWidth().testTag("worldmark-card"),
                shape = RoundedCornerShape(28.dp),
                color = space,
                border = BorderStroke(1.dp, accent.copy(alpha = 0.32f))
            ) {
                Column {
                    Row(
                        Modifier.fillMaxWidth().padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconToggleButton(checked = showLegend, onCheckedChange = {
                            showLegend = it
                            if (it) scope.launch { scroll.scrollTo(0) }
                        },
                            modifier = Modifier.testTag("worldmark-info")) {
                            Icon(if (showLegend) Icons.Filled.KeyboardArrowUp else Icons.Filled.Info,
                                strings.text(if (showLegend) "wrapped.worldmark_hide" else "wrapped.worldmark_open_hint"),
                                tint = if (showLegend) accent else colors.onSurfaceVariant)
                        }
                        Text(strings.text(UiTextWrapped.WORLDMARK_OPEN), Modifier.weight(1f),
                            textAlign = TextAlign.Center, style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold)
                        IconButton(onClick = { focus.clearFocus(force = true); onDismiss() }, modifier = Modifier.testTag("worldmark-close")) {
                            Icon(Icons.Filled.Close, strings.text(UiTextDiscovery.CARD_CLOSE))
                        }
                    }
                    Column(
                        Modifier.fillMaxWidth().verticalScroll(scroll)
                            .background(Brush.verticalGradient(listOf(space, colors.surfaceContainerLow)))
                            .padding(bottom = 16.dp)
                    ) {
                        Column(Modifier.background(space).onSizeChanged { heroHeight = it.height }) {
                            if (showLegend) {
                                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(strings.text("wrapped.worldmark_read"), style = MaterialTheme.typography.bodyMedium)
                                    Text(gestureHint, style = MaterialTheme.typography.bodySmall,
                                        color = colors.onSurfaceVariant)
                                }
                            }
                            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                WorldmarkSelectedSummary(rings[selected], accent, Modifier.weight(1f))
                                TextButton(onClick = { motion.playing = !motion.playing },
                                    modifier = Modifier.testTag("worldmark-playback"),
                                    border = BorderStroke(1.dp, accent.copy(alpha = 0.42f)),
                                    colors = ButtonDefaults.textButtonColors(containerColor = accent.copy(alpha = 0.08f))) {
                                    Text(strings.text(if (motion.playing) "motion.pause" else "story.record.resume"), color = accent)
                                }
                            }
                            WorldmarkOrbits(snapshot, selected, motion, reduced, gestureHint) {
                                restored = null
                                selected = it
                                expanded = null
                            }
                            if (expanded == null) Box(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 24.dp, vertical = 8.dp),
                                contentAlignment = Alignment.Center) {
                                Text(strings.text("wrapped.worldmark_story_${rings[selected].domain.name.lowercase()}"),
                                    style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
                            }
                        }
                        // Keep the four touch targets mounted while their contents change on Wasm.
                        rings.forEachIndexed { index, ring ->
                            val open = expanded == index
                            Column(Modifier.fillMaxWidth()) {
                                WorldmarkEntry(ring, selected == index, open, largeText, ring.domain.orbitColor()) {
                                    focus.clearFocus(force = true)
                                    restored = null
                                    selected = index
                                    expanded = if (open) null else index
                                }
                                if (open) {
                                    val members = remember(snapshot, labels, ring.domain, referenceReady) {
                                        snapshot.members(ring.domain, labels)
                                    }
                                    Text(strings.text("wrapped.worldmark_story_${ring.domain.name.lowercase()}"),
                                        Modifier.padding(horizontal = 28.dp, vertical = 10.dp),
                                        style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                                    val hasUnlisted = ring.domain == AtlasRingDomain.AIRCRAFT && snapshot.unlistedTypes.isNotEmpty()
                                    if (hasUnlisted) {
                                        Text(strings.text("wrapped.worldmark_unlisted", snapshot.unlistedTypes.sorted().joinToString(", ")),
                                            Modifier.padding(horizontal = 28.dp, vertical = 8.dp),
                                            style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                                    }
                                    if ((members.isEmpty() && !hasUnlisted) || ring.collected != members.size) {
                                        val key = if (ring.collected == 0) "wrapped.worldmark_empty" else "wrapped.worldmark_partial"
                                        Text(strings.text(key), Modifier.padding(horizontal = 28.dp, vertical = 12.dp),
                                            color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                                    }
                                    if (members.isNotEmpty()) {
                                        val list = rememberLazyListState(restored?.first ?: 0, restored?.offset ?: 0)
                                        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp), state = list) {
                                            itemsIndexed(members) { position, member ->
                                                WorldmarkMemberRow(member, accent, "worldmark-member-${ring.domain.name}-$position") { route ->
                                                    focus.clearFocus(force = true)
                                                    worldmark.position = WorldmarkPosition(
                                                        route, index, showLegend, scroll.value, list.firstVisibleItemIndex,
                                                        list.firstVisibleItemScrollOffset, motion
                                                    )
                                                    navigate(route)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WorldmarkMemberRow(member: WorldmarkMember, accent: Color, tag: String, open: (AppRoute) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val route = member.route
    val action = if (route == null) Modifier else Modifier.heightIn(min = 48.dp)
        .clickable(role = Role.Button) { open(route) }
    Row(Modifier.fillMaxWidth().testTag(tag).then(action).padding(horizontal = 28.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        if (member.code != null) {
            Text(member.code, Modifier.widthIn(min = 48.dp, max = 80.dp)
                .background(accent.copy(alpha = 0.10f), RoundedCornerShape(8.dp)).padding(6.dp),
                style = MaterialTheme.typography.labelLarge, color = accent, textAlign = TextAlign.Center)
        } else {
            Box(Modifier.size(6.dp).background(accent, RoundedCornerShape(8.dp)))
        }
        Column(Modifier.weight(1f)) {
            Text(member.name, style = MaterialTheme.typography.bodyLarge)
            member.context?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant) }
        }
        if (route != null) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null,
            Modifier.size(18.dp), tint = colors.onSurfaceVariant)
    }
}

/** The same visible selected total is also one live, unambiguous accessibility label. */
@Composable
internal fun WorldmarkSelectedSummary(ring: AtlasRing, accent: Color, modifier: Modifier = Modifier) {
    val description = worldmarkRingDescription(ring, LocalUiStrings.current)
    Text(description, modifier.clearAndSetSemantics {
        testTag = "worldmark-selected"
        contentDescription = description
        liveRegion = LiveRegionMode.Polite
    }, style = MaterialTheme.typography.titleMedium, color = accent)
}

@Composable
private fun WorldmarkEntry(ring: AtlasRing, active: Boolean, expanded: Boolean, largeText: Boolean, accent: Color, select: () -> Unit) {
    val strings = LocalUiStrings.current
    val colors = MaterialTheme.colorScheme
    val icon = when (ring.domain) {
        AtlasRingDomain.COUNTRIES -> Res.drawable.worldmark_countries
        AtlasRingDomain.AIRPORTS -> Res.drawable.worldmark_airports
        AtlasRingDomain.PLACES -> Res.drawable.worldmark_places
        AtlasRingDomain.SETS -> return
        AtlasRingDomain.AIRCRAFT -> Res.drawable.worldmark_aircraft
    }
    val background = Brush.horizontalGradient(listOf(accent.copy(alpha = 0.20f), accent.copy(alpha = 0.055f)))
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp).clip(RoundedCornerShape(16.dp))
            .then(if (active) Modifier.background(background) else Modifier)
            .clickable(role = Role.Button, onClick = select)
            .testTag("worldmark-ring-${ring.domain.name}")
            .heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(Modifier.size(9.dp).background(accent, RoundedCornerShape(8.dp)))
        Image(painterResource(icon), null, Modifier.size(32.dp))
        Column(Modifier.weight(1f)) {
            Text(strings.text(ring.domain.statKey()), Modifier.fillMaxWidth(), style = MaterialTheme.typography.titleSmall,
                color = if (active) colors.onSurface else colors.onSurfaceVariant)
            if (largeText) LargeWorldmarkValue(ring, active, accent)
        }
        if (!largeText) WorldmarkValue(ring, active, accent)
        Icon(if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, null,
            Modifier.size(18.dp), tint = colors.onSurfaceVariant)
    }
}

/** Let the denominator wrap onto a new line instead of measuring it in the leftover row width. */
@Composable
internal fun LargeWorldmarkValue(ring: AtlasRing, active: Boolean, accent: Color) {
    val strings = LocalUiStrings.current
    val count = ring.collected
    Text(
        worldmarkValueDescription(ring, strings),
        modifier = Modifier.fillMaxWidth(),
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.Bold,
        color = if (active && count != null) accent else MaterialTheme.colorScheme.onSurface,
    )
}

@Composable
private fun WorldmarkValue(ring: AtlasRing, active: Boolean, accent: Color) {
    val strings = LocalUiStrings.current
    val count = ring.collected
    val total = ring.total
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(Modifier.clearAndSetSemantics {
        contentDescription = worldmarkValueDescription(ring, strings)
    }, verticalAlignment = Alignment.CenterVertically) {
        Text(count?.let { strings.integer(it.toLong()) } ?: strings.text("wrapped.worldmark_no_data"),
            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
            color = if (count == null) muted else if (active) accent else MaterialTheme.colorScheme.onSurface)
        if (count != null && total != null && total > 0) {
            Text(" / ${strings.integer(total.toLong())}", style = MaterialTheme.typography.bodyMedium, color = muted)
        }
    }
}

@Composable
private fun WorldmarkOrbits(
    snapshot: WorldmarkSnapshot, selected: Int, motion: WorldmarkMotion, reduced: Boolean, label: String, onSelect: (Int) -> Unit
) {
    val rings = snapshot.rings
    val lifts = rings.indices.map { index ->
        animateFloatAsState(if (selected == index) 1f else 0f, if (reduced) snap() else tween(260))
    }
    val categories = snapshot.categories
    val geography by produceState<List<GlobeRing>?>(null, categories) {
        value = null
        if (!categories.includeUkConstituents && categories.isoExpandedGroups.isEmpty() && categories.includeDisputedOverlays) {
            value = GlobeGeography.ensureLoaded()
        } else {
            val source = loadFlightRouteBasemap()
            value = withContext(Dispatchers.Default) {
                GlobeRings.build(WorldMapData.visibleRings(
                    sourceRings = source, includeUkConstituents = categories.includeUkConstituents,
                    expandedGroups = categories.isoExpandedGroups, includeDisputedOverlays = categories.includeDisputedOverlays
                ))
            }
        }
    }
    val renderer = remember(geography) { GlobeRenderer(geography.orEmpty()) }
    val palette = remember {
        globePalette().copy(visitedLand = TripventorySemanticColors.onAchievementContainer,
            visitedGradientEnd = AtlasRingDomain.COUNTRIES.orbitColor())
    }
    val scene = remember(snapshot.visitedKeys) { GlobeScene(visitedKeys = snapshot.visitedKeys) }
    val imagery by produceState<GlobeImagery?>(null) { if (GlobeShaders.isSupported) value = GlobeImagery.load() }
    Canvas(Modifier.fillMaxWidth().aspectRatio(1.30f).clipToBounds()
        .worldmarkGestures(motion, rings.size, label, onSelect)) {
        val band = motion.band(size.width, rings.size)
        val limb = motion.limb(size.width)
        val view = motion.view(size)
        val detail = if (motion.playing || motion.touching) GlobeDetail.MOVING else GlobeDetail.FINE
        with(renderer) { draw(view, scene, palette, detail, null, style = GlobeStyle.SATELLITE, imagery = imagery) }

        drawWorldmarkSky(palette, limb, rings[selected].domain.orbitColor())
        withTransform({
            rotate(WorldmarkMotion.ROLL, center)
            scale(1f, WorldmarkMotion.TILT, center)
            rotate(WorldmarkMotion.START_ROTATION, center)
        }) {
            rings.forEachIndexed { index, ring ->
                drawOrbit(ring, motion.orbit(size.width, index, rings.size), band,
                    lifts[index].value, motion.phase, palette)
            }
        }
    }
}
