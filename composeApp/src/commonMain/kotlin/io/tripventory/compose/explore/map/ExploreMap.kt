package io.tripventory.compose.explore.map

import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.map.mapPinchRegion
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.tripventory.shared.explore.GeoBounds
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.explore.MapNode
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot

/** Basemap layer mode (`EXPLORE_ARCHITECTURE.md#map-surface`). */
enum class Basemap { ATLAS, OSM }

/** Default zoom threshold below which the offline [Basemap.ATLAS] is always shown. */
const val ATLAS_MAX_ZOOM_DEFAULT: Double = 4.0

/**
 * Resolves the effective basemap to render: uses [Basemap.ATLAS] whenever requested, below the
 * cross-fade start (`3.5`, centred on [ATLAS_MAX_ZOOM_DEFAULT]), or when OSM tiles are unavailable,
 * unapproved or disabled. `ATLAS` is always drawn beneath `OSM`, so a failing tile never shows a hole.
 */
internal fun resolveEffectiveBasemap(
    requested: Basemap,
    zoom: Double,
    osmAvailable: Boolean,
): Basemap = if (requested == Basemap.OSM && osmAvailable && zoom >= OSM_FADE_START_ZOOM) {
    Basemap.OSM
} else {
    Basemap.ATLAS
}

/** Maps a hardware/accessibility [Key] to a [MapKeyboardAction], or `null` if unhandled. */
internal fun mapKeyToAction(key: Key): MapKeyboardAction? = when (key) {
    Key.DirectionUp -> MapKeyboardAction.PAN_UP
    Key.DirectionDown -> MapKeyboardAction.PAN_DOWN
    Key.DirectionLeft -> MapKeyboardAction.PAN_LEFT
    Key.DirectionRight -> MapKeyboardAction.PAN_RIGHT
    Key.Plus, Key.Equals, Key.NumPadAdd -> MapKeyboardAction.ZOOM_IN
    Key.Minus, Key.NumPadSubtract -> MapKeyboardAction.ZOOM_OUT
    else -> null
}

private const val WHEEL_SETTLE_DEBOUNCE_MS: Long = 160L
private const val TWO_FINGER_TAP_MAX_DURATION_MS: Long = 320L
private const val MIN_FLING_SPEED_PX_PER_SEC: Float = 140f

/**
 * Shared interactive Explore map surface (`EXPLORE_ARCHITECTURE.md#map-surface`).
 *
 * Works identically on Android, iOS, JVM Desktop, and Web/Wasm from common code:
 * - Drag, fling, pinch, double-tap in, two-finger tap out, mouse wheel, `+`/`−`/arrow keys.
 * - Continuous horizontal world wrap across ±180°.
 * - Offline Web-Mercator [AtlasBasemap] with visited-country tinting (always drawn beneath the optional [Basemap.OSM] tile layer).
 * - Shared [MapNodeLayer] with prominence-ordered focus traversal and content descriptions.
 * - Fires [onSettled] once per gesture end and on integer-zoom change (zero per-frame queries).
 */
@Composable
fun ExploreMap(
    camera: MapCameraState,
    nodes: List<MapNode>,
    selectedId: String?,
    onTap: (MapNode) -> Unit,
    onSettled: (GeoBounds, Int) -> Unit,
    modifier: Modifier = Modifier,
    basemap: Basemap = Basemap.ATLAS,
    visitedCountryKeys: Set<String> = emptySet(),
    territoryOptions: AtlasTerritoryOptions = AtlasTerritoryOptions(),
    anchorLookup: (String) -> GeoPoint? = { null },
    nodeMetadata: (MapNode) -> MapNodeMetadata? = { null },
    osmBasemapContent: (@Composable (MapCameraState, Modifier) -> Unit)? = null,
    contextLayer: (@Composable (MapCameraState, Modifier) -> Unit)? = null,
    wheelZoomRequiresModifier: Boolean = false,
    showSinglePlaceLabel: Boolean = false,
    onAuxiliaryTap: (Offset) -> Boolean = { false },
    clusterBadgeObstruction: Rect? = null,
    visitedPlaceIds: Set<String> = emptySet(),
) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val settleTracker = remember(camera) { MapSettleTracker() }
    val latestOnTap by rememberUpdatedState(onTap)
    val latestOnAuxiliaryTap by rememberUpdatedState(onAuxiliaryTap)
    val latestOnSettled by rememberUpdatedState(onSettled)
    val latestNodes by rememberUpdatedState(nodes)
    val latestSelectedId by rememberUpdatedState(selectedId)
    val latestAnchorLookup by rememberUpdatedState(anchorLookup)
    val latestNodeMetadata by rememberUpdatedState(nodeMetadata)
    val latestWheelZoomRequiresModifier by rememberUpdatedState(wheelZoomRequiresModifier)

    val activeMotionJob = remember { arrayOfNulls<Job>(1) }
    val wheelSettleJob = remember { arrayOfNulls<Job>(1) }

    fun cancelActiveMotion() {
        activeMotionJob[0]?.cancel()
        activeMotionJob[0] = null
    }

    fun emitSettleNow() {
        if (camera.viewportSize.width <= 0 || camera.viewportSize.height <= 0) return
        settleTracker.onGestureEnd(camera.visibleBounds, camera.integerZoom) { bounds, zoomInt ->
            latestOnSettled(bounds, zoomInt)
        }
    }

    fun emitInteractionFrame() {
        if (camera.viewportSize.width <= 0 || camera.viewportSize.height <= 0) return
        settleTracker.onInteractionFrame(camera.visibleBounds, camera.integerZoom) { bounds, zoomInt ->
            latestOnSettled(bounds, zoomInt)
        }
    }

    LaunchedEffect(density.density) {
        camera.updateViewport(camera.viewportSize, density.density)
    }

    val effectiveBasemap = resolveEffectiveBasemap(
        requested = basemap,
        zoom = camera.zoom,
        osmAvailable = osmBasemapContent != null,
    )

    val placeHitRadiusPx = with(density) { 24.dp.toPx() }
    val clusterHitRadiusPx = with(density) { 24.dp.toPx() }

    val mapDescription = LocalUiStrings.current.text(UiTextWorld.A11Y_EXPLORE_MAP)
    Box(
        modifier = modifier
            .clipToBounds()
            .mapPinchRegion()
            .semantics { contentDescription = mapDescription }
            .focusable()
            .onSizeChanged { size ->
                val wasEmpty = camera.viewportSize.width <= 0 || camera.viewportSize.height <= 0
                camera.updateViewport(size, density.density)
                if (wasEmpty && size.width > 0 && size.height > 0) {
                    settleTracker.seedInitial(camera.visibleBounds, camera.integerZoom)
                }
            }
            .onPreviewKeyEvent { keyEvent ->
                if (keyEvent.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val action = mapKeyToAction(keyEvent.key) ?: return@onPreviewKeyEvent false
                cancelActiveMotion()
                val changed = camera.applyKeyboardAction(action)
                if (changed) {
                    emitSettleNow()
                }
                true
            }
            // Claim accepted wheel zoom before the enclosing lazy list can scroll.
            .pointerInput(camera) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.type != PointerEventType.Scroll) continue
                        // Embedded maps must not trap ordinary page scrolling.
                        // Ctrl/Cmd + wheel zooms the map; buttons and pinch also work.
                        if (latestWheelZoomRequiresModifier &&
                            !event.keyboardModifiers.isCtrlPressed && !event.keyboardModifiers.isMetaPressed) continue
                        val change = event.changes.firstOrNull() ?: continue
                        val dy = change.scrollDelta.y
                        if (dy == 0f || change.isConsumed) continue
                        change.consume()
                        cancelActiveMotion()
                        if (camera.applyWheelScroll(dy, change.position)) {
                            emitInteractionFrame()
                            wheelSettleJob[0]?.cancel()
                            wheelSettleJob[0] = scope.launch {
                                delay(WHEEL_SETTLE_DEBOUNCE_MS)
                                emitSettleNow()
                            }
                        }
                    }
                }
            }
            // Drag, fling, pinch, and two-finger tap out
            .pointerInput(camera) {
                val touchSlop = viewConfiguration.touchSlop
                awaitEachGesture {
                    val firstDown = awaitFirstDown(requireUnconsumed = false)
                    cancelActiveMotion()
                    val velocityTracker = VelocityTracker()
                    velocityTracker.addPosition(firstDown.uptimeMillis, firstDown.position)

                    var maxPointerCount = 1
                    var twoFingerDownTime = 0L
                    var twoFingerCentroid = Offset.Zero
                    var totalPan = 0f
                    var totalZoomChange = 1f
                    var didMove = false

                    while (true) {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.size > maxPointerCount) {
                            maxPointerCount = pressed.size
                            if (pressed.size == 2) {
                                twoFingerDownTime = pressed.maxOf { it.uptimeMillis }
                                twoFingerCentroid = event.calculateCentroid(useCurrent = true)
                            }
                        }
                        if (pressed.isEmpty()) break

                        val zoomChange = event.calculateZoom()
                        val panChange = event.calculatePan()
                        val centroid = event.calculateCentroid(useCurrent = true)

                        totalPan += hypot(panChange.x, panChange.y)
                        totalZoomChange *= zoomChange

                        val pastSlop = totalPan > touchSlop || abs(totalZoomChange - 1f) > 0.03f
                        if (pastSlop) {
                            didMove = true
                            if (abs(zoomChange - 1f) > 1e-4f) {
                                camera.zoomBy(zoomChange.toDouble(), centroid)
                            }
                            if (panChange != Offset.Zero) {
                                camera.panBy(panChange)
                            }
                            emitInteractionFrame()
                            for (change in event.changes) {
                                if (change.positionChanged()) change.consume()
                            }
                        }

                        if (pressed.size == 1) {
                            val single = pressed[0]
                            velocityTracker.addPosition(single.uptimeMillis, single.position)
                        } else {
                            velocityTracker.resetTracking()
                        }
                    }

                    val gestureEndTime = currentEvent.changes.maxOfOrNull { it.uptimeMillis } ?: 0L
                    val isTwoFingerTap = maxPointerCount == 2 &&
                        !didMove &&
                        twoFingerDownTime > 0L &&
                        (gestureEndTime - twoFingerDownTime) <= TWO_FINGER_TAP_MAX_DURATION_MS

                    if (isTwoFingerTap) {
                        val targetZoom = MapCameraState.clampZoom(camera.zoom - 1.0)
                        val focal = twoFingerCentroid
                        activeMotionJob[0] = scope.launch {
                            camera.zoomTo(targetZoom, focal)
                            emitSettleNow()
                        }
                    } else if (didMove && maxPointerCount == 1) {
                        val velocity = velocityTracker.calculateVelocity()
                        val speed = hypot(velocity.x, velocity.y)
                        if (speed >= MIN_FLING_SPEED_PX_PER_SEC) {
                            activeMotionJob[0] = scope.launch {
                                val decay = exponentialDecay<Offset>(frictionMultiplier = 2.4f)
                                val anim = Animatable(Offset.Zero, Offset.VectorConverter)
                                var previous = Offset.Zero
                                anim.animateDecay(
                                    initialVelocity = Offset(velocity.x, velocity.y),
                                    animationSpec = decay,
                                ) {
                                    val delta = value - previous
                                    previous = value
                                    camera.panBy(delta)
                                }
                                emitSettleNow()
                            }
                        } else {
                            emitSettleNow()
                        }
                    } else if (didMove) {
                        emitSettleNow()
                    }
                }
            }
            // Single tap on nodes and double-tap zoom in
            .pointerInput(camera) {
                detectTapGestures(
                    onTap = { tap ->
                        val ordered = orderNodesByProminence(latestNodes, latestNodeMetadata)
                        val hit = hitTestMapNode(
                            tapOffset = tap,
                            orderedNodes = ordered,
                            camera = camera,
                            placeHitRadiusPx = placeHitRadiusPx,
                            clusterHitRadiusPx = clusterHitRadiusPx,
                            selectedId = latestSelectedId,
                            anchorLookup = latestAnchorLookup,
                        )
                        dispatchSingleMapTap(hit, onAuxiliaryTap = { latestOnAuxiliaryTap(tap) }, onTap = latestOnTap)
                    },
                    onDoubleTap = { tap ->
                        cancelActiveMotion()
                        val targetZoom = MapCameraState.clampZoom(camera.zoom + 1.0)
                        val anchor = camera.unproject(tap)
                        activeMotionJob[0] = scope.launch {
                            camera.animateTo(center = anchor, zoom = targetZoom)
                            emitSettleNow()
                        }
                    },
                )
            },
    ) {
        AtlasBasemap(
            camera = camera,
            visitedCountryKeys = visitedCountryKeys,
            territoryOptions = territoryOptions,
            modifier = Modifier.fillMaxSize(),
            showCountryLabels = showSinglePlaceLabel,
            mapControlsBounds = clusterBadgeObstruction,
            visitedPlaceIds = visitedPlaceIds,
            markers = { nodes.mapNotNull { node -> atlasMarker(node, anchorLookup)?.let(camera::project) } },
            labelAvoidPoints = if (showSinglePlaceLabel) nodes.filterIsInstance<MapNode.Place>()
                .mapNotNull { it.anchor ?: anchorLookup(it.id) } else emptyList(),
        )
        if (effectiveBasemap == Basemap.OSM && osmBasemapContent != null) {
            osmBasemapContent(camera, Modifier.fillMaxSize())
        }

        contextLayer?.invoke(camera, Modifier.fillMaxSize())

        MapNodeLayer(
            camera = camera,
            nodes = nodes,
            selectedId = selectedId,
            onTap = onTap,
            anchorLookup = anchorLookup,
            nodeMetadata = nodeMetadata,
            showSinglePlaceLabel = showSinglePlaceLabel,
            clusterBadgeObstruction = clusterBadgeObstruction,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

private fun atlasMarker(node: MapNode, anchorLookup: (String) -> GeoPoint?): GeoPoint? = when (node) {
    is MapNode.Place -> node.anchor ?: anchorLookup(node.id)
    is MapNode.Cluster -> GeoPoint(node.lat, node.lon)
}

/** An overlap must keep receiving taps to cycle members, even over a serial component. */
internal inline fun dispatchSingleMapTap(
    hit: MapNode?,
    onAuxiliaryTap: () -> Boolean,
    onTap: (MapNode) -> Unit,
) {
    if (hit is MapNode.Cluster && hit.isOverlap) {
        onTap(hit)
    } else if (!onAuxiliaryTap() && hit != null) {
        onTap(hit)
    }
}

internal fun hitsSerialComponent(
    tap: Offset,
    components: List<Pair<Int, GeoPoint>>,
    camera: MapCameraState,
    radiusPx: Float,
): Boolean = components.any { (_, point) -> (camera.project(point) - tap).getDistance() <= radiusPx }
