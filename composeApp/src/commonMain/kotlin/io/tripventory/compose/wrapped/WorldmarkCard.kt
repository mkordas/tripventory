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
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.tripventory.compose.AirportChipDialog
import io.tripventory.compose.CountryInfoCard
import io.tripventory.compose.CountryCardActions
import io.tripventory.compose.SightChipDialog
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.compose.FlightReferenceNames
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiTextDiscovery
import io.tripventory.compose.UiTextWrapped
import io.tripventory.compose.accent
import io.tripventory.compose.common.rememberReducedMotion
import io.tripventory.compose.globe.*
import io.tripventory.compose.platformPrefersReducedMotion
import io.tripventory.compose.resources.Res
import io.tripventory.compose.resources.worldmark_aircraft
import io.tripventory.compose.resources.worldmark_airports
import io.tripventory.compose.resources.worldmark_countries
import io.tripventory.compose.resources.worldmark_places
import io.tripventory.shared.domain.wrapped.AtlasRing
import io.tripventory.shared.domain.wrapped.AtlasRingDomain
import io.tripventory.shared.domain.wrapped.AtlasRings
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource

@Composable
internal fun WorldmarkCard(
    snapshot: WorldmarkSnapshot, labels: Map<String, String>, api: TravelDataApi,
    onOpenEntity: (String) -> Unit, onDismiss: () -> Unit
) {
    var detail by remember { mutableStateOf<WorldmarkPlace?>(null) }
    val closeDetail = { detail = null }
    val openEntity: (String) -> Unit = { id -> onDismiss(); onOpenEntity(id) }
    val rings = snapshot.rings
    var expanded by remember { mutableStateOf<Int?>(null) }
    var referenceReady by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        FlightReferenceNames.ensureLoaded()
        referenceReady = true
    }
    val strings = LocalUiStrings.current
    val colors = MaterialTheme.colorScheme
    var selected by remember { mutableIntStateOf(0) }
    var showLegend by remember { mutableStateOf(false) }
    val space = remember { globePalette().space }
    val accent = lerp(rings[selected].tier?.accent() ?: colors.primary, colors.onSurface, 0.26f)
    // The page selection container lives in a separate layout tree from the dialog on Wasm.
    DisableSelection {
        Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            val focus = LocalFocusManager.current
            val scroll = rememberScrollState()
            val reduced = rememberReducedMotion() || platformPrefersReducedMotion()
            var heroHeight by remember { mutableIntStateOf(0) }
            val visible by remember { derivedStateOf { scroll.value < heroHeight } }
            val motion = rememberWorldmarkMotion(reduced, visible && detail == null)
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
                            Icon(Icons.Filled.Info, strings.text(UiTextWrapped.WORLDMARK_OPEN_HINT),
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
                                Text(strings.text("wrapped.worldmark_gestures"), Modifier.padding(horizontal = 24.dp),
                                    style = MaterialTheme.typography.bodyMedium)
                                Text(strings.text("wrapped.worldmark_read"), Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                                    style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                            }
                            WorldmarkOrbits(rings, selected, accent, motion, reduced) {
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
                            val reveal = remember { BringIntoViewRequester() }
                            val open = expanded == index
                            Column(Modifier.fillMaxWidth().bringIntoViewRequester(reveal)) {
                                WorldmarkEntry(ring, selected == index, open, largeText, accent) {
                                    focus.clearFocus(force = true)
                                    selected = index
                                    expanded = if (open) null else index
                                }
                                if (open) {
                                    LaunchedEffect(Unit) {
                                        withFrameNanos { }
                                        reveal.bringIntoView()
                                    }
                                    val members = remember(snapshot, labels, ring.domain, referenceReady) {
                                        snapshot.members(ring.domain, labels)
                                    }
                                    Text(strings.text("wrapped.worldmark_story_${ring.domain.name.lowercase()}"),
                                        Modifier.padding(horizontal = 28.dp, vertical = 10.dp),
                                        style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                                    if (members.isEmpty() || ring.collected != members.size) {
                                        val key = if (ring.collected == 0) "wrapped.worldmark_empty" else "wrapped.worldmark_partial"
                                        Text(strings.text(key), Modifier.padding(horizontal = 28.dp, vertical = 12.dp),
                                            color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                                    }
                                    if (members.isNotEmpty()) {
                                        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
                                            itemsIndexed(members) { position, member ->
                                                WorldmarkMemberRow(member, accent, "worldmark-member-${ring.domain.name}-$position") { place ->
                                                    focus.clearFocus(force = true)
                                                    if (place is WorldmarkPlace.MissingAirport) openEntity(place.id)
                                                    else detail = place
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
        when (val place = detail) {
            is WorldmarkPlace.Country -> Dialog(onDismissRequest = closeDetail) {
                CountryInfoCard(place.item, CountryCardActions.None, closeDetail,
                    modifier = Modifier.verticalScroll(rememberScrollState()))
            }
            is WorldmarkPlace.Airport -> with(place.item) {
                AirportChipDialog(iataCode, mapOf(iataCode to this), strings, closeDetail)
            }
            is WorldmarkPlace.Sight -> with(place.item) {
                SightChipDialog(geoEntityId, name, CollectibleCategory.fromPlaceCode(categoryCode) ?: CollectibleCategory.LANDMARK,
                    unescoRef != null, api, strings, openEntity, closeDetail)
            }
            is WorldmarkPlace.MissingAirport, null -> Unit
        }
    }
}

@Composable
private fun WorldmarkMemberRow(member: WorldmarkMember, accent: Color, tag: String, open: (WorldmarkPlace) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val place = member.place
    val action = if (place == null) Modifier else Modifier.heightIn(min = 48.dp)
        .clickable(role = Role.Button) { open(place) }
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
        if (place != null) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null,
            Modifier.size(18.dp), tint = colors.onSurfaceVariant)
    }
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
        Image(painterResource(icon), null, Modifier.size(32.dp))
        Column(Modifier.weight(1f)) {
            Text(strings.text(ring.domain.statKey()), style = MaterialTheme.typography.titleSmall,
                color = if (active) colors.onSurface else colors.onSurfaceVariant)
            if (largeText) WorldmarkValue(ring, active, accent)
        }
        if (!largeText) WorldmarkValue(ring, active, accent)
        Icon(if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, null,
            Modifier.size(18.dp), tint = colors.onSurfaceVariant)
    }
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
        Text(count?.let { strings.integer(it.toLong()) } ?: "—",
            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
            color = if (count == null) muted else if (active) accent else MaterialTheme.colorScheme.onSurface)
        if (count != null && total != null && total > 0) {
            Text(" / ${strings.integer(total.toLong())}", style = MaterialTheme.typography.bodyMedium, color = muted)
        }
    }
}

@Composable
private fun WorldmarkOrbits(
    rings: List<AtlasRing>, selected: Int, accent: Color, motion: WorldmarkMotion, reduced: Boolean, onSelect: (Int) -> Unit
) {
    val lifts = rings.indices.map { index ->
        animateFloatAsState(if (selected == index) 1f else 0f, if (reduced) snap() else tween(260))
    }
    var geography by remember { mutableStateOf(GlobeGeography.rings) }
    LaunchedEffect(Unit) { if (geography == null) geography = GlobeGeography.ensureLoaded() }
    val renderer = remember(geography) { GlobeRenderer(geography.orEmpty()) }
    val palette = remember { globePalette() }
    val scene = remember { GlobeScene() }
    val label = LocalUiStrings.current.text("wrapped.worldmark_gestures")
    Canvas(Modifier.fillMaxWidth().aspectRatio(1.60f).clipToBounds()
        .worldmarkGestures(motion, rings.size, label, onSelect)) {
        val radius = motion.radius(size.width)
        val stroke = radius * 0.62f / rings.size * 0.62f
        val limb = motion.limb(size.width)
        val view = motion.view(size)
        val detail = if (motion.playing || motion.touching) GlobeDetail.MOVING else GlobeDetail.FINE
        with(renderer) { draw(view, scene, palette, detail, null) }

        // At overview distance the limb is a circle. Hide the far halves of the orbits behind it.
        drawRect(Brush.radialGradient(
            0f to Color.Transparent, 0.27f to Color.Transparent,
            0.30f to palette.oceanShelf.copy(alpha = 0.48f),
            0.64f to accent.copy(alpha = 0.13f), 1f to Color.Transparent, center = center, radius = radius * 1.12f
        ))
        drawRect(Brush.verticalGradient(
            0f to palette.space, 0.06f to Color.Transparent, 0.94f to Color.Transparent, 1f to palette.space
        ))
        drawCircle(Brush.linearGradient(listOf(palette.ink, palette.brand, palette.space),
            center - Offset(limb, limb), center + Offset(limb, limb)), limb, style = Stroke(1.dp.toPx()))
        rotate(WorldmarkMotion.ROLL) {
            val farLimb = Path().apply {
                arcTo(Rect(center, limb), 180f, 180f, true)
                close()
            }
            clipPath(farLimb, ClipOp.Difference) {
                scale(1f, WorldmarkMotion.TILT, center) {
                    rings.forEachIndexed { i, ring ->
                        val lift = lifts[i].value
                        val origin = center - Offset(0f, stroke * 0.35f * lift)
                        val r = radius * AtlasRings.radiusFraction(i, rings.size) - stroke * 0.65f
                        val ink = ring.tier?.accent() ?: palette.brand
                        val light = lerp(ink, palette.ink, 0.52f)
                        val rim = Brush.sweepGradient(
                            0f to ink, 0.12f to light, 0.30f to palette.oceanDeep, 0.52f to ink,
                            0.64f to palette.ink, 0.77f to ink, 0.90f to palette.oceanDeep, 1f to ink, center = origin
                        )
                        if (lift > 0f) {
                            drawCircle(ink.copy(alpha = 0.11f * lift), r, origin, style = Stroke(stroke * 1.85f))
                            drawCircle(light.copy(alpha = 0.18f * lift), r, origin, style = Stroke(stroke * 1.24f))
                        }
                        if (ring.fraction != null) {
                            drawCircle(palette.space, r, origin + Offset(0f, stroke * 0.46f), style = Stroke(stroke))
                            drawCircle(rim, r, origin + Offset(0f, stroke * 0.42f), alpha = 0.45f, style = Stroke(stroke))
                            drawCircle(palette.oceanDeep, r, origin, style = Stroke(stroke))
                            drawCircle(rim, r, origin, alpha = 0.38f + lift * 0.30f, style = Stroke(stroke))
                            drawCircle(rim, r + stroke * 0.44f, origin, style = Stroke(stroke * 0.12f))
                            drawCircle(palette.space, r - stroke * 0.44f, origin, style = Stroke(stroke * 0.12f))
                        }
                        drawWorldmarkRing(ring, i, rings.size, origin, radius, stroke, density, 0.12f)
                        if (lift > 0f) {
                            val point = origin + Offset(r * cos(motion.phase), r * sin(motion.phase))
                            drawCircle(Brush.radialGradient(listOf(light, ink.copy(alpha = 0.4f), Color.Transparent),
                                point, stroke * 1.6f), stroke * 1.6f, point, alpha = lift)
                            drawCircle(palette.ink, stroke * 0.48f, point, alpha = lift)
                        }
                    }
                }
            }
        }
    }
}
