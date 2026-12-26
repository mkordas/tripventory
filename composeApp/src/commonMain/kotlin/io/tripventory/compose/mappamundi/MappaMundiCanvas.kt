package io.tripventory.compose.mappamundi

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.tripventory.compose.*
import io.tripventory.compose.common.rememberReducedMotion
import io.tripventory.shared.domain.CountryRarity
import io.tripventory.shared.domain.TravelContinent
import kotlin.math.hypot
import kotlin.math.roundToInt

@Composable
internal fun continentColors(): Map<String, Color> {
    val theme = MaterialTheme.colorScheme
    return mapOf(
        TravelContinent.AF.name to theme.tertiary,
        TravelContinent.AS.name to theme.error,
        TravelContinent.EU.name to theme.primary,
        TravelContinent.NA.name to TripventorySemanticColors.success,
        TravelContinent.SA.name to TripventorySemanticColors.warning,
        TravelContinent.OC.name to theme.onSecondaryContainer,
        TravelContinent.AN.name to theme.onSurface,
    )
}

internal class MappaCamera {
    var zoom by mutableFloatStateOf(1f)
        private set
    var pan by mutableStateOf(Offset.Zero)
        private set
    var size by mutableStateOf(IntSize.Zero)
        private set

    fun resize(value: IntSize) {
        size = value
        reset()
    }

    fun reset() {
        pan = Offset.Zero
        zoom = 1f
    }

    fun move(factor: Float, focus: Offset = center, delta: Offset = Offset.Zero) {
        val next = (zoom * factor).coerceIn(1f, 16f)
        val change = next / zoom
        val shift = (focus - center) * (1f - change) + pan * change + delta
        val limit = center * (next - 1f)
        pan = Offset(shift.x.coerceIn(-limit.x, limit.x), shift.y.coerceIn(-limit.y, limit.y))
        zoom = next
    }

    private val center get() = Offset(size.width / 2f, size.height / 2f)
    val scale get() = minOf(size.width / 2f, size.height.toFloat()) * 0.94f * zoom
    val origin get() = center + pan - Offset(1f, 0.5f) * scale
    fun project(point: Offset) = origin + point * scale
}

@Composable
internal fun MappaZoom(camera: MappaCamera) {
    val strings = LocalUiStrings.current
    AtlasButton(TripventoryIcons.Remove, strings.text(UiTextWorld.COUNTRY_MAP_ZOOM_OUT), "mappa-out") { camera.move(0.7f) }
    AtlasButton(TripventoryIcons.CenterFocusStrong, strings.text(UiTextWorld.COUNTRY_MAP_ZOOM_RESET), "mappa-fit", camera::reset)
    AtlasButton(Icons.Default.Add, strings.text(UiTextWorld.COUNTRY_MAP_ZOOM_IN), "mappa-in") { camera.move(1.45f) }
}

// Opt-in local test probe. Keep draw history outside Compose snapshot state so
// measuring a frame cannot schedule another frame or change camera state.
private class MappaDrawHistory {
    private var lastOrigin: Offset? = null
    private var lastScale: Float? = null

    fun changed(origin: Offset, scale: Float): Boolean {
        val oldOrigin = lastOrigin
        val oldScale = lastScale
        lastOrigin = origin
        lastScale = scale
        return oldOrigin != null && (oldOrigin != origin || oldScale != scale)
    }
}

@Composable
internal fun MappaMundiCanvas(
    world: MappaWorld,
    marks: List<MappaMark>,
    labels: Map<String, String>,
    showDots: Boolean,
    selected: String?,
    camera: MappaCamera,
    onSelect: (String) -> Unit,
) {
    val drawHistory = remember(camera) {
        if (platformMappaDrawProbeEnabled()) MappaDrawHistory() else null
    }
    val land = remember(world) {
        Path().apply {
            for (outline in world.outlines) {
                moveTo(outline[0], outline[1])
                for (i in 2 until outline.size step 2) lineTo(outline[i], outline[i + 1])
                close()
            }
        }
    }
    val reduced = rememberReducedMotion() || platformPrefersReducedMotion()
    val progress = remember(world) { Animatable(if (reduced) 1f else 0f) }
    LaunchedEffect(progress, reduced) {
        if (reduced || marks.isEmpty()) progress.snapTo(1f) else progress.animateTo(1f, tween(900))
    }
    val theme = MaterialTheme.colorScheme
    val palette = continentColors()
    val textMeasurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.titleSmall.copy(color = theme.background)
    val names = remember(marks, textMeasurer, style) {
        marks.map { textMeasurer.measure(it.country.name, style, softWrap = false) }
    }
    val dots = remember(marks, world) {
        val visited = marks.mapTo(hashSetOf()) { it.country.key }
        world.anchors.filterKeys { it !in visited }.values.map { Offset(it.x.toFloat(), it.y.toFloat()) }
    }
    val rings = remember(marks, theme) {
        marks.map { CountryRarity.of(it.country.annualVisitors)?.accent() ?: theme.onSurfaceVariant }
    }
    val select by rememberUpdatedState(onSelect)
    val target = with(LocalDensity.current) { 24.dp.roundToPx() }
    Box(Modifier.fillMaxWidth().aspectRatio(2f).clipToBounds().onSizeChanged(camera::resize)
        .testTag("mappa-canvas")
        .pointerInput(camera) {
            detectTransformGestures { focus, pan, zoom, _ -> camera.move(zoom, focus, pan) }
        }
        .pointerInput(camera) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent()
                    if (event.type != PointerEventType.Scroll) continue
                    val change = event.changes.firstOrNull() ?: continue
                    if (change.scrollDelta.y != 0f) {
                        camera.move(if (change.scrollDelta.y < 0f) 1.2f else 1f / 1.2f, change.position)
                        change.consume()
                    }
                }
            }
        }
        .pointerInput(camera, marks, target) {
            detectTapGestures { point ->
                // Prefer an actual hit to a neighbouring microstate's expanded touch target.
                val hit = marks.minByOrNull {
                    val distance = (camera.project(lerp(it.start, it.center, progress.value)) - point).getDistance()
                    val radius = it.radius * camera.scale * progress.value
                    when {
                        distance <= radius -> distance - radius
                        distance <= target -> distance
                        else -> Float.POSITIVE_INFINITY
                    }
                }
                if (hit != null) {
                    val distance = (camera.project(lerp(hit.start, hit.center, progress.value)) - point).getDistance()
                    if (distance <= maxOf(target.toFloat(), hit.radius * camera.scale * progress.value)) select(hit.country.key)
                }
            }
        }) {
        Canvas(Modifier.matchParentSize()) {
            val t = progress.value
            val unit = camera.scale
            val origin = camera.origin
            withTransform({
                translate(origin.x, origin.y)
                scale(unit, unit, pivot = Offset.Zero)
            }) {
                drawPath(land, theme.primary.copy(alpha = 0.08f + (1f - t) * 0.44f))
            }
            if (showDots) dots.forEach { drawCircle(theme.onSurface.copy(alpha = 0.46f), 1.dp.toPx(), origin + it * unit) }
            marks.forEachIndexed { index, mark ->
                val center = origin + lerp(mark.start, mark.center, t) * unit
                val radius = mark.radius * unit * t
                val ring = rings[index]
                val fill = palette[mark.country.mappa?.continent] ?: theme.secondary
                if (mark.radius == 0f) {
                    drawCircle(ring, 3.dp.toPx(), center, style = Stroke(1.5.dp.toPx()))
                } else if (radius > 0f) {
                    val stroke = minOf(3.dp.toPx(), radius * 0.14f)
                    drawCircle(fill, radius, center)
                    drawCircle(theme.background, radius - stroke * 0.65f, center, style = Stroke(stroke * 1.3f))
                    drawCircle(ring, radius - stroke * 0.4f, center, style = Stroke(stroke * 0.8f))
                    val name = names[index]
                    if (hypot(name.size.width.toFloat(), name.size.height.toFloat()) < (radius - stroke * 2) * 1.84f) {
                        drawText(name, topLeft = center - Offset(name.size.width / 2f, name.size.height / 2f))
                    }
                }
                if (selected == mark.country.key) {
                    drawCircle(theme.onSurface, radius + 4.dp.toPx(), center, style = Stroke(1.5.dp.toPx()))
                }
            }
            if (drawHistory?.changed(origin, unit) == true) platformRecordMappaMovingDraw()
        }
        // Semantics follow the map without remeasuring text or rerunning the solver during a gesture.
        val settled by remember(progress) { derivedStateOf { progress.value == 1f } }
        if (settled) marks.forEach { mark ->
            val key = mark.country.key
            Box(Modifier.offset {
                val p = camera.project(mark.center)
                IntOffset(p.x.roundToInt() - target, p.y.roundToInt() - target)
            }.size(48.dp).testTag("mappa-circle-$key").semantics {
                contentDescription = labels.getValue(key)
                role = Role.Button
                onClick { select(key); true }
            })
        }
    }
}
