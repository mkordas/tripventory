package io.tripventory.compose.explore.map

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.testTag
import io.tripventory.compose.art.LocalPlaceArtStore
import io.tripventory.compose.art.InkState as ArtInkState
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.compose.icons.CollectibleEmblems
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.VectorPainter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.explore.InkState
import io.tripventory.shared.explore.MapNode
import kotlin.math.roundToInt

/** Optional display & ordering metadata supplied by callers for a [MapNode]. */
data class MapNodeMetadata(
    val name: String? = null,
    val prominence: Int = Int.MAX_VALUE,
    val inkState: InkState? = null,
    val contentDescription: String? = null,
    val artKey: String? = null,
    val categoryCode: String? = null,
)

/** A visible [MapNode] projected to viewport pixel coordinates. */
internal data class PositionedMapNode(
    val node: MapNode,
    val position: Offset,
    val metadata: MapNodeMetadata?,
    val description: String,
    val isSelected: Boolean,
)

internal fun stableNodeKey(node: MapNode): String = when (node) {
    is MapNode.Place -> "p:${node.id}"
    is MapNode.Cluster -> "c:${node.key}"
}

internal fun isNodeSelected(node: MapNode, selectedId: String?): Boolean {
    if (selectedId == null) return false
    return when (node) {
        is MapNode.Place -> node.id == selectedId
        is MapNode.Cluster -> node.key == selectedId || node.topPlaceId == selectedId
    }
}

/** Resolves the geographic anchor point of [node]. */
internal fun resolveNodeAnchor(
    node: MapNode,
    anchorLookup: (String) -> GeoPoint? = { null },
): GeoPoint? = when (node) {
    is MapNode.Place -> node.anchor ?: anchorLookup(node.id)
    is MapNode.Cluster -> GeoPoint(node.lat, node.lon)
}

/**
 * Orders [nodes] in prominence order (lower prominence first, preserving input order on ties)
 * for focus traversal and deterministic draw layering.
 */
internal fun orderNodesByProminence(
    nodes: List<MapNode>,
    metadata: (MapNode) -> MapNodeMetadata? = { null },
): List<MapNode> {
    if (nodes.size <= 1) return nodes
    var hasAnyProminence = false
    val keys = IntArray(nodes.size)
    for (i in nodes.indices) {
        val p = metadata(nodes[i])?.prominence ?: Int.MAX_VALUE
        keys[i] = p
        if (p != Int.MAX_VALUE) hasAnyProminence = true
    }
    if (!hasAnyProminence) return nodes
    return nodes.indices
        .sortedWith(compareBy<Int> { keys[it] }.thenBy { it })
        .map { nodes[it] }
}

/**
 * Produces a non-empty accessibility content description for every [MapNode].
 */
internal fun mapNodeContentDescription(
    node: MapNode,
    metadata: MapNodeMetadata? = null,
    isSelected: Boolean = false,
): String {
    val custom = metadata?.contentDescription?.trim()
    if (!custom.isNullOrEmpty()) return custom
    val base = when (node) {
        is MapNode.Place -> {
            val label = metadata?.name?.trim()?.takeIf { it.isNotEmpty() } ?: "Place ${node.id}"
            val stateSuffix = when (metadata?.inkState) {
                InkState.INKED -> ", visited"
                InkState.WANT -> ", wanted"
                InkState.GO_AGAIN -> ", visited and wanted again"
                InkState.GHOST, null -> ""
            }
            "$label$stateSuffix"
        }
        is MapNode.Cluster -> {
            val topLabel = metadata?.name?.trim()?.takeIf { it.isNotEmpty() }
            val prefix = if (topLabel != null) {
                "Cluster of ${node.total} places including $topLabel"
            } else {
                "Cluster of ${node.total} places"
            }
            "$prefix, ${node.been} visited, ${node.want} wanted"
        }
    }
    return if (isSelected) "$base, selected" else base
}

/**
 * Projects and filters [orderedNodes] to those intersecting the viewport (with margin),
 * preserving prominence order.
 */
internal fun visiblePositionedNodes(
    orderedNodes: List<MapNode>,
    camera: MapCameraState,
    viewportWidthPx: Float,
    viewportHeightPx: Float,
    selectedId: String?,
    anchorLookup: (String) -> GeoPoint? = { null },
    nodeMetadata: (MapNode) -> MapNodeMetadata? = { null },
    marginPx: Float = 48f,
): List<PositionedMapNode> {
    if (orderedNodes.isEmpty() || viewportWidthPx <= 0f || viewportHeightPx <= 0f) return emptyList()
    val out = ArrayList<PositionedMapNode>(minOf(orderedNodes.size, 256))
    val project = camera.projector()
    for (node in orderedNodes) {
        val anchor = resolveNodeAnchor(node, anchorLookup) ?: continue
        val pos = project(anchor)
        if (pos.x < -marginPx || pos.x > viewportWidthPx + marginPx ||
            pos.y < -marginPx || pos.y > viewportHeightPx + marginPx
        ) {
            continue
        }
        val meta = nodeMetadata(node)
        val selected = isNodeSelected(node, selectedId)
        out.add(
            PositionedMapNode(
                node = node,
                position = pos,
                metadata = meta,
                description = mapNodeContentDescription(node, meta, selected),
                isSelected = selected,
            )
        )
    }
    return out
}

/**
 * Hit-tests [tapOffset] against [orderedNodes] (ordered most-prominent first).
 * Returns the nearest hit node within the node's touch radius, preferring higher-prominence
 * and selected nodes on ties.
 */
internal fun hitTestMapNode(
    tapOffset: Offset,
    orderedNodes: List<MapNode>,
    camera: MapCameraState,
    placeHitRadiusPx: Float,
    clusterHitRadiusPx: Float,
    selectedId: String? = null,
    anchorLookup: (String) -> GeoPoint? = { null },
): MapNode? {
    var bestNode: MapNode? = null
    var bestDistSq = Float.POSITIVE_INFINITY
    if (orderedNodes.isEmpty()) return null
    var bestSelected = false
    val project = camera.projector()
    for (node in orderedNodes) {
        val anchor = resolveNodeAnchor(node, anchorLookup) ?: continue
        val pos = project(anchor)
        val dx = tapOffset.x - pos.x
        val dy = tapOffset.y - pos.y
        val distSq = dx * dx + dy * dy
        val hitRadius = when (node) {
            is MapNode.Place -> placeHitRadiusPx
            is MapNode.Cluster -> clusterHitRadiusPx
        }
        if (distSq <= hitRadius * hitRadius) {
            val selected = isNodeSelected(node, selectedId)
            val beatsBest = bestNode == null ||
                (selected && !bestSelected) ||
                (selected == bestSelected && distSq < bestDistSq)
            if (beatsBest) {
                bestNode = node
                bestDistSq = distSq
                bestSelected = selected
            }
        }
    }
    return bestNode
}

internal data class MapNodePalette(
    val placeFill: Color,
    val placeInkedFill: Color,
    val placeWantFill: Color,
    val placeRing: Color,
    val selectedFill: Color,
    val selectedHalo: Color,
    val clusterFill: Color,
    val clusterTrack: Color,
    val clusterBeenArc: Color,
    val clusterWantDot: Color,
    val clusterText: Color,
    val clusterCasing: Color = Color.Unspecified,
)

internal fun mapNodePaletteFor(darkTheme: Boolean): MapNodePalette = if (darkTheme) {
    MapNodePalette(
        placeFill = Color(0xFF94A3B8),
        placeInkedFill = Color(0xFF34D399),
        placeWantFill = Color(0xFFF59E0B),
        placeRing = Color(0xFF0F172A),
        selectedFill = Color(0xFFFBBF24),
        selectedHalo = Color(0x55FBBF24),
        clusterFill = Color(0xFF1E293B),
        clusterTrack = Color(0xFF8293AA),
        clusterCasing = Color(0xFF1E293B),
        clusterBeenArc = Color(0xFF34D399),
        clusterWantDot = Color(0xFFF59E0B),
        clusterText = Color(0xFFF8FAFC),
    )
} else {
    MapNodePalette(
        placeFill = Color(0xFF475569),
        placeInkedFill = Color(0xFF1F8A61),
        placeWantFill = Color(0xFFD97706),
        placeRing = Color(0xFFFFFFFF),
        selectedFill = Color(0xFFF59E0B),
        selectedHalo = Color(0x44F59E0B),
        clusterFill = Color(0xFFFFFFFF),
        clusterTrack = Color(0xFFCBD5E1),
        clusterBeenArc = Color(0xFF1F8A61),
        clusterWantDot = Color(0xFFD97706),
        clusterText = Color(0xFF0F172A),
    )
}

private const val MAX_FOCUSABLE_OVERLAY_NODES = 120

internal data class MarkerArtRequest(val key: String, val state: InkState, val sizePx: Int)

internal fun markerArtRequest(
    node: MapNode,
    metadata: MapNodeMetadata?,
    placeSizePx: Int,
    clusterSizePx: Int
): MarkerArtRequest? {
    val key = metadata?.artKey?.takeIf { it.isNotBlank() } ?: return null
    val state = metadata.inkState ?: InkState.GHOST
    val sizePx = if (node is MapNode.Cluster) clusterSizePx else placeSizePx
    return MarkerArtRequest(key, state, sizePx)
}

internal fun markerFallbackCategory(metadata: MapNodeMetadata?): CollectibleCategory? =
    metadata?.categoryCode?.let(CollectibleCategory::fromPlaceCode)

/**
 * Shared Compose marker layer drawn above the basemap (`EXPLORE_ARCHITECTURE.md#map-surface`).
 *
 * Uses signature glyphs when bundled art is available, otherwise dot/ring markers.
 * Clusters retain their counting/progress rings. Draws all visible nodes in a single Canvas pass for smooth 2,000-node
 * panning, and exposes focusable semantic targets in prominence order.
 */
@Composable
fun MapNodeLayer(
    camera: MapCameraState,
    nodes: List<MapNode>,
    selectedId: String?,
    onTap: (MapNode) -> Unit,
    modifier: Modifier = Modifier,
    anchorLookup: (String) -> GeoPoint? = { null },
    nodeMetadata: (MapNode) -> MapNodeMetadata? = { null },
    showSinglePlaceLabel: Boolean = false,
    clusterBadgeObstruction: Rect? = null,
) {
    val darkTheme = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val palette = remember(darkTheme) { mapNodePaletteFor(darkTheme) }
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current

    val orderedNodes = remember(nodes, nodeMetadata) {
        orderNodesByProminence(nodes, nodeMetadata)
    }

    val viewportWidthPx = camera.viewportSize.width.toFloat()
    val viewportHeightPx = camera.viewportSize.height.toFloat()

    // Reading camera.center and camera.zoom inside the DrawScope keeps Canvas redraws fast,
    // while semantic focus targets project from current camera state for visible nodes.
    val visibleNodes = visiblePositionedNodes(
        orderedNodes = orderedNodes,
        camera = camera,
        viewportWidthPx = viewportWidthPx,
        viewportHeightPx = viewportHeightPx,
        selectedId = selectedId,
        anchorLookup = anchorLookup,
        nodeMetadata = nodeMetadata,
    )

    val store = LocalPlaceArtStore.current
    val emblems = CollectibleCategory.entries.map { category ->
        category to rememberVectorPainter(CollectibleEmblems.of(category))
    }.toMap()
    val placeGlyphSizePx = with(density) { 24.dp.roundToPx() }.coerceAtLeast(1)
    val clusterGlyphSizePx = with(density) { 22.dp.roundToPx() }.coerceAtLeast(1)
    // Individual markers and cluster top members request art at their actual layout size; stable request keys avoid reloading
    // or rasterizing on every camera frame. The accessibility/bitmap budget is bounded.
    val requests = visibleNodes.asSequence().filter { it.node is MapNode.Place || it.node is MapNode.Cluster }
        .mapNotNull { item -> markerArtRequest(item.node, item.metadata, placeGlyphSizePx, clusterGlyphSizePx) }
        .distinct().take(MAX_FOCUSABLE_OVERLAY_NODES).toSet()
    var glyphs by remember(store, darkTheme, placeGlyphSizePx, clusterGlyphSizePx) {
        mutableStateOf<Map<MarkerArtRequest, ImageBitmap?>>(emptyMap())
    }
    LaunchedEffect(store, requests, darkTheme, placeGlyphSizePx, clusterGlyphSizePx) {
        val retained = glyphs.filter { (key, bitmap) -> key in requests && bitmap != null }.toMutableMap()
        for (request in requests) {
            if (request in retained) continue
            retained[request] = store.mapGlyph(request.key, ArtInkState.valueOf(request.state.name), request.sizePx, darkTheme)
        }
        glyphs = retained.toMap()
    }

    Box(modifier = modifier) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawMapNodes(
                visibleNodes = visibleNodes,
                palette = palette,
                textMeasurer = textMeasurer,
                glyphs = glyphs,
                emblems = emblems,
                placeGlyphSizePx = placeGlyphSizePx,
                clusterGlyphSizePx = clusterGlyphSizePx,
                clusterBadgeObstruction = clusterBadgeObstruction,
            )
            if (showSinglePlaceLabel) {
                visibleNodes.singleOrNull { it.node is MapNode.Place }?.let { item ->
                    val name = item.metadata?.name?.takeIf { it.isNotBlank() } ?: return@let
                    val measured = textMeasurer.measure(name, style = TextStyle(color = palette.clusterText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold))
                    val horizontal = 8.dp.toPx()
                    val vertical = 4.dp.toPx()
                    val labelWidth = measured.size.width + horizontal * 2
                    val labelHeight = measured.size.height + vertical * 2
                    if (labelWidth <= size.width - 12.dp.toPx()) {
                        val x = (item.position.x - labelWidth / 2f).coerceIn(6.dp.toPx(), size.width - labelWidth - 6.dp.toPx())
                        val below = item.position.y + 26.dp.toPx()
                        val y = if (below + labelHeight <= size.height) below else item.position.y - 26.dp.toPx() - labelHeight
                        if (y >= 0f) {
                            drawRoundRect(palette.clusterFill, Offset(x, y), Size(labelWidth, labelHeight), CornerRadius(8.dp.toPx()))
                            drawText(measured, topLeft = Offset(x + horizontal, y + vertical))
                        }
                    }
                }
            }
        }

        // Focusable accessibility overlay in prominence order (bounded for stress-test smoothness).
        val focusTargets = if (visibleNodes.size <= MAX_FOCUSABLE_OVERLAY_NODES) {
            visibleNodes
        } else {
            visibleNodes.subList(0, MAX_FOCUSABLE_OVERLAY_NODES)
        }
        val focusTargetSizeDp = 44.dp
        val halfTargetPx = with(density) { (focusTargetSizeDp / 2).toPx() }
        for (item in focusTargets) {
            val offsetX = (item.position.x - halfTargetPx).roundToInt()
            val offsetY = (item.position.y - halfTargetPx).roundToInt()
            val artRequest = markerArtRequest(item.node, item.metadata, placeGlyphSizePx, clusterGlyphSizePx)
            val artTag = if (artRequest != null && glyphs[artRequest] != null) {
                when (val node = item.node) {
                    is MapNode.Place -> "explore-map-art-${artRequest.key}"
                    is MapNode.Cluster -> if (node.isOverlap) {
                        "explore-map-overlap-art-${node.key}:${artRequest.key}"
                    } else {
                        "explore-map-cluster-art-${node.key}:${artRequest.key}"
                    }
                }
            } else {
                "explore-map-node-${stableNodeKey(item.node)}"
            }
            Box(
                modifier = Modifier
                    .testTag(artTag)
                    .offset { IntOffset(offsetX, offsetY) }
                    .size(focusTargetSizeDp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Button,
                        onClick = { onTap(item.node) },
                    )
                    .semantics {
                        contentDescription = item.description
                        selected = item.isSelected
                    },
            )
        }
    }
}

private fun DrawScope.drawMapNodes(
    visibleNodes: List<PositionedMapNode>,
    palette: MapNodePalette,
    textMeasurer: TextMeasurer,
    glyphs: Map<MarkerArtRequest, ImageBitmap?>,
    emblems: Map<CollectibleCategory, VectorPainter>,
    placeGlyphSizePx: Int,
    clusterGlyphSizePx: Int,
    clusterBadgeObstruction: Rect?,
) {
    val placeRadius = 6.dp.toPx()
    val selectedPlaceRadius = 8.5.dp.toPx()
    val haloRadius = 24.dp.toPx()
    val ringStroke = Stroke(width = 2.dp.toPx())
    val clusterRadius = 16.dp.toPx()
    val clusterRingWidth = 3.dp.toPx()
    val clusterStroke = Stroke(width = clusterRingWidth, cap = StrokeCap.Round)
    val clusterTextStyle = TextStyle(
        color = palette.clusterText,
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
    )

    val badges = mutableListOf<DeferredClusterCountBadge>()
    fun deferBadge(center: Offset, radius: Float, label: String) {
        if (center.x + radius < 0f || center.x - radius > size.width ||
            center.y + radius < 0f || center.y - radius > size.height
        ) return
        val measured = textMeasurer.measure(label, style = clusterTextStyle.copy(fontSize = 9.sp))
        val height = maxOf(18.dp.toPx(), measured.size.height + 2.dp.toPx())
        val width = maxOf(height, measured.size.width + 6.dp.toPx())
        badges += DeferredClusterCountBadge(ClusterCountBadge(center, radius, Size(width, height)), measured)
    }

    // Draw in reverse prominence order so the most prominent nodes render on top;
    // draw selected node last so it is never occluded.
    var selectedItem: PositionedMapNode? = null
    for (i in visibleNodes.lastIndex downTo 0) {
        val item = visibleNodes[i]
        if (item.isSelected) {
            selectedItem = item
            continue
        }
        drawSingleNode(
            item = item,
            palette = palette,
            placeRadius = placeRadius,
            selectedPlaceRadius = selectedPlaceRadius,
            haloRadius = haloRadius,
            ringStroke = ringStroke,
            clusterRadius = clusterRadius,
            clusterStroke = clusterStroke,
            textMeasurer = textMeasurer,
            clusterTextStyle = clusterTextStyle,
            glyphs = glyphs,
            emblems = emblems,
            placeGlyphSizePx = placeGlyphSizePx,
            clusterGlyphSizePx = clusterGlyphSizePx,
            deferClusterCountBadge = ::deferBadge,
        )
    }
    if (selectedItem != null) {
        drawSingleNode(
            item = selectedItem,
            palette = palette,
            placeRadius = placeRadius,
            selectedPlaceRadius = selectedPlaceRadius,
            haloRadius = haloRadius,
            ringStroke = ringStroke,
            clusterRadius = clusterRadius,
            clusterStroke = clusterStroke,
            textMeasurer = textMeasurer,
            clusterTextStyle = clusterTextStyle,
            glyphs = glyphs,
            emblems = emblems,
            placeGlyphSizePx = placeGlyphSizePx,
            clusterGlyphSizePx = clusterGlyphSizePx,
            deferClusterCountBadge = ::deferBadge,
        )
    }
    if (badges.isNotEmpty()) {
        // Selected and prominent badges choose space first. Draw them last, after all marker bodies.
        val priorityOrder = badges.asReversed()
        val nearbyCenters = visibleNodes.asSequence()
            .filter { it.node is MapNode.Cluster }
            .take(MAX_FOCUSABLE_OVERLAY_NODES)
            .map { it.position }
            .toList()
        val positions = layoutClusterCountBadges(
            priorityOrder.map { it.layout }, nearbyCenters, size, clusterBadgeObstruction,
            inset = 1.dp.toPx(), markerCoreHalfSize = 8.dp.toPx()
        )
        for (i in priorityOrder.lastIndex downTo 0) {
            drawClusterCountBadge(priorityOrder[i].text, positions[i], palette)
        }
    }
}

private data class DeferredClusterCountBadge(val layout: ClusterCountBadge, val text: TextLayoutResult)

private fun DrawScope.drawSingleNode(
    item: PositionedMapNode,
    palette: MapNodePalette,
    placeRadius: Float,
    selectedPlaceRadius: Float,
    haloRadius: Float,
    ringStroke: Stroke,
    clusterRadius: Float,
    clusterStroke: Stroke,
    textMeasurer: TextMeasurer,
    clusterTextStyle: TextStyle,
    glyphs: Map<MarkerArtRequest, ImageBitmap?>,
    emblems: Map<CollectibleCategory, VectorPainter>,
    placeGlyphSizePx: Int,
    clusterGlyphSizePx: Int,
    deferClusterCountBadge: (Offset, Float, String) -> Unit,
) {
    val center = item.position
    when (val node = item.node) {
        is MapNode.Place -> {
            if (item.isSelected) {
                drawCircle(color = palette.selectedHalo, radius = haloRadius, center = center)
            }
            val fill = when {
                item.isSelected -> palette.selectedFill
                item.metadata?.inkState == InkState.INKED ||
                    item.metadata?.inkState == InkState.GO_AGAIN -> palette.placeInkedFill
                item.metadata?.inkState == InkState.WANT -> palette.placeWantFill
                else -> palette.placeFill
            }
            val request = markerArtRequest(item.node, item.metadata, placeGlyphSizePx, clusterGlyphSizePx)
            val glyph = request?.let { glyphs[it] }
            if (glyph != null) {
                val radius = 18.dp.toPx()
                drawCircle(palette.clusterFill, radius, center)
                drawCircle(fill, radius, center, style = Stroke(width = 1.5.dp.toPx()))
                drawImage(glyph, topLeft = Offset(center.x - glyph.width / 2f, center.y - glyph.height / 2f))
            } else {
                val emblem = markerFallbackCategory(item.metadata)?.let { emblems[it] }
                if (emblem != null) {
                    val side = 24.dp.toPx()
                    val topLeft = Offset(center.x - side * 0.5f, center.y - side * 0.5f)
                    drawRoundRect(
                        color = palette.clusterFill,
                        topLeft = topLeft,
                        size = Size(side, side),
                        cornerRadius = CornerRadius(8.dp.toPx())
                    )
                    val emblemSide = side * 0.7f
                    translate(left = center.x - emblemSide * 0.5f, top = center.y - emblemSide * 0.5f) {
                        with(emblem) {
                            draw(size = Size(emblemSide, emblemSide), colorFilter = ColorFilter.tint(fill))
                        }
                    }
                } else {
                    val radius = if (item.isSelected) selectedPlaceRadius else placeRadius
                    drawCircle(color = fill, radius = radius, center = center)
                    drawCircle(color = palette.placeRing, radius = radius, center = center, style = ringStroke)
                }
            }
        }
        is MapNode.Cluster -> {
            val radius = if (item.isSelected) clusterRadius + 2.dp.toPx() else clusterRadius
            if (item.isSelected) {
                drawCircle(color = palette.selectedHalo, radius = radius + 6.dp.toPx(), center = center)
            }
            val casing = palette.clusterCasing
            if (casing != Color.Unspecified) {
                // Both ring inks need a stable dark edge over the bright visited Atlas fill.
                drawCircle(casing, radius + clusterStroke.width / 2f + 1.dp.toPx(), center)
            }
            drawCircle(color = palette.clusterFill, radius = radius, center = center)
            drawCircle(color = palette.clusterTrack, radius = radius, center = center, style = clusterStroke)
            if (node.total > 0 && node.been > 0) {
                val sweep = (node.been.toFloat() / node.total.toFloat()).coerceIn(0f, 1f) * 360f
                val arcTopLeft = Offset(center.x - radius, center.y - radius)
                val arcSize = Size(radius * 2f, radius * 2f)
                // A dark endpoint/keyline separates a partial green sweep from the grey track.
                if (casing != Color.Unspecified && node.been < node.total) {
                    drawArc(
                        color = casing,
                        startAngle = -90f,
                        sweepAngle = sweep,
                        useCenter = false,
                        topLeft = arcTopLeft,
                        size = arcSize,
                        style = Stroke(width = clusterStroke.width + 2.dp.toPx(), cap = StrokeCap.Round),
                    )
                }
                drawArc(
                    color = palette.clusterBeenArc,
                    startAngle = -90f,
                    sweepAngle = sweep,
                    useCenter = false,
                    topLeft = arcTopLeft,
                    size = arcSize,
                    style = clusterStroke,
                )
            }
            if (node.want > 0) {
                val dotRadius = 3.5.dp.toPx()
                val dotCenter = Offset(center.x + radius * 0.72f, center.y - radius * 0.72f)
                drawCircle(color = palette.clusterWantDot, radius = dotRadius, center = dotCenter)
                drawCircle(color = palette.placeRing, radius = dotRadius, center = dotCenter, style = Stroke(width = 1.dp.toPx()))
            }
            val label = if (node.total > 999) "999+" else node.total.toString()
            val request = markerArtRequest(item.node, item.metadata, placeGlyphSizePx, clusterGlyphSizePx)
            val glyph = request?.let { glyphs[it] }
            if (glyph != null) {
                val artSide = clusterGlyphSizePx.toFloat()
                drawImage(
                    image = glyph,
                    dstOffset = IntOffset(
                        (center.x - artSide * 0.5f).roundToInt(),
                        (center.y - artSide * 0.5f).roundToInt()
                    ),
                    dstSize = IntSize(artSide.roundToInt(), artSide.roundToInt())
                )
                deferClusterCountBadge(center, radius, label)
            } else {
                val emblem = markerFallbackCategory(item.metadata)?.let { emblems[it] }
                if (emblem != null) {
                    val artSide = 22.dp.toPx()
                    translate(
                        left = center.x - artSide * 0.5f,
                        top = center.y - artSide * 0.5f
                    ) {
                        with(emblem) {
                            draw(size = Size(artSide, artSide), colorFilter = ColorFilter.tint(palette.clusterText))
                        }
                    }
                    deferClusterCountBadge(center, radius, label)
                } else {
                    drawClusterCount(center, label, clusterTextStyle, textMeasurer)
                }
            }
        }
    }
}

private fun DrawScope.drawClusterCount(
    center: Offset,
    label: String,
    clusterTextStyle: TextStyle,
    textMeasurer: TextMeasurer
) {
    val measured = textMeasurer.measure(label, style = clusterTextStyle)
    drawText(
        textLayoutResult = measured,
        topLeft = Offset(
            x = center.x - measured.size.width * 0.5f,
            y = center.y - measured.size.height * 0.5f,
        ),
    )
}

internal data class ClusterCountBadge(val markerCenter: Offset, val markerRadius: Float, val size: Size)

private fun paddedOverlap(a: Rect, b: Rect, inset: Float): Float =
    (minOf(a.right, b.right + inset) - maxOf(a.left, b.left - inset)).coerceAtLeast(0f) *
        (minOf(a.bottom, b.bottom + inset) - maxOf(a.top, b.top - inset)).coerceAtLeast(0f)

/** Lay out every badge but bound neighbor checks to the existing visible marker budget. */
internal fun layoutClusterCountBadges(
    priorityOrder: List<ClusterCountBadge>,
    clusterCenters: List<Offset>,
    viewport: Size,
    controls: Rect?,
    inset: Float,
    markerCoreHalfSize: Float,
): List<Rect> {
    val reserved = ArrayList<Rect>(minOf(priorityOrder.size, MAX_FOCUSABLE_OVERLAY_NODES))
    val markerCores = clusterCenters.take(MAX_FOCUSABLE_OVERLAY_NODES).map { offset ->
        offset to Rect(
            offset.x - markerCoreHalfSize, offset.y - markerCoreHalfSize,
            offset.x + markerCoreHalfSize, offset.y + markerCoreHalfSize
        )
    }
    return priorityOrder.map { badge ->
        val bounds = clusterCountBadgeBounds(
            badge.markerCenter, badge.markerRadius, badge.size, viewport, controls, inset,
            badgeOverlap = { candidate ->
                var overlap = 0f
                for (other in reserved) overlap += paddedOverlap(candidate, other, inset)
                overlap
            },
            markerOverlap = { candidate ->
                var overlap = 0f
                for ((center, core) in markerCores) {
                    if (center != badge.markerCenter) overlap += paddedOverlap(candidate, core, inset)
                }
                overlap
            },
        )
        if (reserved.size < MAX_FOCUSABLE_OVERLAY_NODES) reserved += bounds
        bounds
    }
}

/** Position the label without moving the geographic marker or its accessibility hit target. */
internal fun clusterCountBadgeBounds(
    center: Offset,
    markerRadius: Float,
    badgeSize: Size,
    viewport: Size,
    obstruction: Rect?,
    inset: Float,
    badgeOverlap: (Rect) -> Float = { 0f },
    markerOverlap: (Rect) -> Float = { 0f },
): Rect {
    val dx = markerRadius * 0.76f
    val halfWidth = badgeSize.width / 2f
    val halfHeight = badgeSize.height / 2f
    fun clamp(value: Float, half: Float, length: Float): Float =
        if (length < 2f * (half + inset)) length / 2f else value.coerceIn(half + inset, length - half - inset)

    var best: Rect? = null
    var bestControlOverlap = Float.POSITIVE_INFINITY
    var bestBadgeOverlap = Float.POSITIVE_INFINITY
    var bestMarkerOverlap = Float.POSITIVE_INFINITY
    var bestShift = Float.POSITIVE_INFINITY
    // Prefer the usual lower-right placement, after controls and other nearby map content.
    for (quadrant in 0..3) {
        val x = center.x + if (quadrant % 2 == 0) dx else -dx
        val y = center.y + if (quadrant < 2) dx else -dx
        val px = clamp(x, halfWidth, viewport.width)
        val py = clamp(y, halfHeight, viewport.height)
        val rect = Rect(px - halfWidth, py - halfHeight, px + halfWidth, py + halfHeight)
        val control = obstruction?.let { paddedOverlap(rect, it, inset) } ?: 0f
        if (control > bestControlOverlap) continue
        val badge = badgeOverlap(rect)
        if (control == bestControlOverlap && badge > bestBadgeOverlap) continue
        val marker = markerOverlap(rect)
        val shift = (px - x) * (px - x) + (py - y) * (py - y)
        if (control < bestControlOverlap || badge < bestBadgeOverlap || marker < bestMarkerOverlap ||
            (marker == bestMarkerOverlap && shift < bestShift)
        ) {
            best = rect
            bestControlOverlap = control
            bestBadgeOverlap = badge
            bestMarkerOverlap = marker
            bestShift = shift
        }
    }
    return checkNotNull(best)
}

private fun DrawScope.drawClusterCountBadge(
    measured: TextLayoutResult,
    bounds: Rect,
    palette: MapNodePalette,
) {
    val rounding = CornerRadius(bounds.height / 2f)
    drawRoundRect(palette.clusterFill, bounds.topLeft, bounds.size, rounding)
    drawRoundRect(palette.clusterTrack, bounds.topLeft, bounds.size, rounding, style = Stroke(width = 1.dp.toPx()))
    drawText(
        textLayoutResult = measured,
        topLeft = Offset(
            x = bounds.center.x - measured.size.width * 0.5f,
            y = bounds.center.y - measured.size.height * 0.5f,
        ),
    )
}
