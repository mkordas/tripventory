package io.tripventory.compose.map

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TripventoryIcons
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextWorld
import kotlin.math.max

/** Camera + projection helper passed to the caller's map overlay renderer. */
internal class WorldMapCamera(
    val widthPx: Float,
    val baseHeight: Float,
    private val zoom: Float,
    private val translateX: Float,
    private val translateY: Float
) {
    fun screenOffset(p: UnwrappedPoint): Offset {
        val (nx, ny) = WorldMapProjection.projectUnwrapped(p.longitude, p.latitude)
        return Offset(nx * widthPx * zoom + translateX, ny * baseHeight * zoom + translateY)
    }
}

/**
 * Shared offline interactive world map primitive used by both `RoadTripMap` and `StoryJourneyMap`.
 * Encapsulates `WorldMapData` loading, antimeridian world copies, `FlightRouteViewport` framing,
 * pinch/pan/scroll-wheel zoom, and accessible 48 dp zoom/fit controls.
 */
@Composable
internal fun InteractiveWorldMapBox(
    framingPoints: List<UnwrappedPoint>,
    description: String,
    height: Dp,
    mapTestTag: String,
    modifier: Modifier = Modifier,
    minHalfSpanLat: Double = 1.35,
    minHalfSpanLon: Double = 2.2,
    maxFitZoom: Float = 120f,
    minUserZoom: Float = 0.6f,
    maxUserZoom: Float = 24f,
    cornerRadius: Dp = 16.dp,
    oceanColor: Color = MaterialTheme.colorScheme.surfaceContainerLowest,
    landColor: Color = MaterialTheme.colorScheme.surfaceContainerHighest,
    controlsAlignment: Alignment = Alignment.BottomEnd,
    controlsTestTagPrefix: String = mapTestTag,
    zoomStepFactor: Float = 1.4f,
    zoomInTag: String = "$controlsTestTagPrefix-zoom-in",
    zoomOutTag: String = "$controlsTestTagPrefix-zoom-out",
    resetTag: String = "$controlsTestTagPrefix-reset",
    alwaysShowReset: Boolean = false,
    drawWorldOverlay: (DrawScope.(scale: Float) -> Unit)? = null,
    drawOverlay: DrawScope.(WorldMapCamera) -> Unit
) {
    var allRings by remember { mutableStateOf(WorldMapData.rings) }
    LaunchedEffect(Unit) {
        if (allRings.isEmpty()) {
            allRings = try {
                WorldMapData.ensureLoaded()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                emptyList()
            }
        }
    }
    val strings = LocalUiStrings.current

    androidx.compose.foundation.text.selection.DisableSelection {
        BoxWithConstraints(modifier.fillMaxWidth()) {
            val density = LocalDensity.current
            val widthPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
            val heightPx = with(density) { height.toPx() }.coerceAtLeast(1f)
            val viewport = remember(framingPoints, widthPx, heightPx, minHalfSpanLat, minHalfSpanLon, maxFitZoom) {
                val framed = if (framingPoints.isEmpty()) framingPoints else {
                    val minLat = framingPoints.minOf { it.latitude }
                    val maxLat = framingPoints.maxOf { it.latitude }
                    val minLon = framingPoints.minOf { it.longitude }
                    val maxLon = framingPoints.maxOf { it.longitude }
                    val cLat = (minLat + maxLat) / 2.0
                    val cLon = (minLon + maxLon) / 2.0
                    val halfLat = max((maxLat - minLat) / 2.0, minHalfSpanLat)
                    val halfLon = max((maxLon - minLon) / 2.0, minHalfSpanLon)
                    listOf(
                        UnwrappedPoint((cLat + halfLat).coerceAtMost(85.0), cLon - halfLon),
                        UnwrappedPoint((cLat - halfLat).coerceAtLeast(-85.0), cLon + halfLon)
                    ) + if (framingPoints.size > 1) framingPoints else emptyList()
                }
                FlightRouteViewport.fitProjected(
                    framed.map { WorldMapProjection.projectUnwrapped(it.longitude, it.latitude) },
                    widthPx, heightPx, maxZoom = maxFitZoom
                )
            }
            var userZoom by remember(viewport) { mutableFloatStateOf(1f) }
            var pan by remember(viewport) { mutableStateOf(Offset.Zero) }
            val centre = Offset(widthPx / 2f, heightPx / 2f)
            fun zoomAt(focus: Offset, factor: Float) {
                val next = (userZoom * factor).coerceIn(minUserZoom, maxUserZoom)
                val z = next / userZoom
                pan = (focus - centre) * (1f - z) + pan * z
                userZoom = next
            }
            val zoom = viewport.zoom * userZoom
            val tx = centre.x + userZoom * (viewport.translateX - centre.x) + pan.x
            val ty = centre.y + userZoom * (viewport.translateY - centre.y) + pan.y
            val baseHeight = widthPx / WorldMapProjection.ASPECT_RATIO
            val copies = remember(framingPoints) {
                if (framingPoints.isEmpty()) listOf(0)
                else worldCopiesFor(framingPoints.minOf { it.longitude }, framingPoints.maxOf { it.longitude }).ifEmpty { listOf(0) }
            }
            val atlases = remember(allRings, widthPx, copies) {
                val visible = WorldMapData.visibleRings(sourceRings = allRings)
                copies.map { buildProjectedAtlas(visible, widthPx, baseHeight, lonOffsetDegrees = 360.0 * it) }
            }
            val camera = remember(widthPx, baseHeight, zoom, tx, ty) {
                WorldMapCamera(widthPx, baseHeight, zoom, tx, ty)
            }

            Box(Modifier.fillMaxWidth().height(height).testTag(mapTestTag)) {
                Canvas(
                    Modifier
                        .matchParentSize()
                        .clip(RoundedCornerShape(cornerRadius))
                        .background(oceanColor)
                        .mapPinchRegion()
                        .semantics { contentDescription = description }
                        .pointerInput(viewport) {
                            detectTransformGestures { focus, panChange, zoomChange, _ ->
                                zoomAt(focus, zoomChange)
                                pan += panChange
                            }
                        }
                        .pointerInput(viewport) {
                            awaitPointerEventScope {
                                while (true) {
                                    val event = awaitPointerEvent()
                                    if (event.type == PointerEventType.Scroll) {
                                        val change = event.changes.firstOrNull() ?: continue
                                        zoomAt(change.position, if (change.scrollDelta.y < 0f) 1.25f else 0.8f)
                                        change.consume()
                                    }
                                }
                            }
                        }
                ) {
                    clipRect {
                        withTransform({
                            translate(tx, ty)
                            scale(zoom, zoom, pivot = Offset.Zero)
                        }) {
                            inset(0f, 0f, size.width - widthPx, size.height - baseHeight) {
                                atlases.forEach { atlas ->
                                    atlas.rings.forEach { drawPath(it.path, landColor) }
                                }
                                drawWorldOverlay?.invoke(this, 1f / zoom)
                            }
                        }
                        drawOverlay(camera)
                    }
                }

                Column(
                    modifier = Modifier.align(controlsAlignment).padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    MapControlButton(Icons.Default.Add, strings.text(UiTextWorld.ROAD_ZOOM_IN), zoomInTag) {
                        zoomAt(centre, zoomStepFactor)
                    }
                    MapControlButton(TripventoryIcons.Remove, strings.text(UiTextWorld.ROAD_ZOOM_OUT), zoomOutTag) {
                        zoomAt(centre, 1f / zoomStepFactor)
                    }
                    if (alwaysShowReset || userZoom != 1f || pan != Offset.Zero) {
                        MapControlButton(TripventoryIcons.CenterFocusStrong, strings.text(UiTextWorld.ROAD_ZOOM_RESET), resetTag) {
                            userZoom = 1f
                            pan = Offset.Zero
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MapControlButton(icon: ImageVector, label: String, tag: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
        modifier = Modifier.size(48.dp).testTag(tag)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = label, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(20.dp))
        }
    }
}
