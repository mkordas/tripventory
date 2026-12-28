package io.tripventory.compose.motion.composition

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import io.tripventory.compose.map.WorldMapData
import io.tripventory.compose.map.WorldMapProjection
import io.tripventory.compose.motion.map.MotionMapAudience
import io.tripventory.compose.motion.map.MotionMapColors
import io.tripventory.compose.motion.map.MotionMapCountry
import io.tripventory.compose.motion.map.MotionMapFrame
import io.tripventory.compose.motion.map.MotionMapModel
import io.tripventory.compose.motion.map.MotionMapPin
import io.tripventory.compose.motion.map.MotionMapRoute
import io.tripventory.compose.motion.map.MotionMapSpec
import io.tripventory.compose.motion.map.MotionMapTrace
import io.tripventory.compose.motion.map.drawMotionMap
import io.tripventory.compose.motion.CollectorTextTokens
import io.tripventory.compose.motion.MotionSafeArea
import io.tripventory.compose.motion.scenes.MotionSceneEnvironment
import io.tripventory.compose.motion.scenes.MotionSceneStyle
import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.domain.motion.MotionBounds
import io.tripventory.shared.domain.motion.MotionColor
import io.tripventory.shared.domain.motion.MotionCompositionFrame
import io.tripventory.shared.domain.motion.MotionCounterValue
import io.tripventory.shared.domain.motion.MotionDocumentResult
import io.tripventory.shared.domain.motion.MotionGeoCoordinate
import io.tripventory.shared.domain.motion.MotionFrameNode
import io.tripventory.shared.domain.motion.MotionNodeContent
import io.tripventory.shared.domain.motion.MotionRankedRoute
import io.tripventory.shared.domain.motion.MotionSampledValue
import io.tripventory.shared.domain.motion.MotionTextStyle
import io.tripventory.shared.domain.motion.MotionTrackProperty
import kotlin.math.atan2
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal data class MotionTranscriptLine(val sceneId: String, val nodeId: String, val text: String)

/**
 * The same vector entry point serves a live Canvas and a raster target. A prepared instance belongs
 * to one drawing context. Its caches are bounded by the validated document, independent of frame order.
 */
internal class MotionCompositionRenderer(
    val document: MotionDocumentResult.Composition,
    private val env: MotionSceneEnvironment,
    private val content: Map<Pair<String, String>, CompositionContent>,
) {
    val format = document.script.format
    val totalFrames = document.timeline.totalFrames
    val needsWorldMap = document.script.scenes.any { scene ->
        scene.nodes.any { it.content is MotionNodeContent.MapBackground || it.content is MotionNodeContent.RankedRouteMap }
    }

    private val canvas = Rect(Offset.Zero, Size(format.width.toFloat(), format.height.toFloat()))
    private val safeArea = MotionSafeArea.REELS_V1.bounds(canvas.size)
    private val textLayouts = mutableMapOf<Pair<String, String>, MotionCompositionText>()
    private val worldMapHeight = canvas.width / WorldMapProjection.ASPECT_RATIO
    private val dynamicTextLayouts = mutableMapOf<Pair<String, String>, Pair<String, MotionCompositionText>>()
    private val mapBackgrounds = mutableMapOf<Pair<String, String>, MotionMapFrame>()
    private val rankedMaps = mutableMapOf<Pair<String, String>, RankedMapLayout>()
    private val shapes = mutableMapOf<Pair<String, String>, MotionCompositionGeometry>()

    fun transcriptAt(frame: Int, reducedMotion: Boolean = false): List<MotionTranscriptLine> = buildList {
        fun append(scene: MotionCompositionFrame, node: MotionFrameNode) {
            if (node.fraction(MotionTrackProperty.OPACITY) <= 0f || node.fraction(MotionTrackProperty.REVEAL) <= 0f) return
            val key = scene.sceneId to node.id
            val localFrame = scene.timing.localFrame
            val text = when (val value = node.content) {
                is MotionNodeContent.Counter -> formatMotionCount(value.value, localFrame, reducedMotion)
                is MotionNodeContent.Comparison -> comparisonText(key, value, localFrame, reducedMotion)
                else -> when (val item = content[key]) {
                    is CompositionContent.Text -> item.transcript
                    is CompositionContent.Progress -> item.transcript
                    is CompositionContent.FlagLabel -> item.spans.joinToString("") { it.text }
                    else -> null
                }
            }
            if (text != null) add(MotionTranscriptLine(scene.sceneId, node.id, text))
            node.children.forEach { append(scene, it) }
        }
        activeAt(frame, reducedMotion).forEach { scene ->
            scene.nodes.forEach { append(scene, it) }
        }
    }

    fun draw(scope: DrawScope, frame: Int, reducedMotion: Boolean = false) = with(scope) {
        val active = activeAt(frame, reducedMotion)
        val outputScale = minOf(size.width / canvas.width, size.height / canvas.height)
        if (active.isEmpty() || outputScale <= 0f) return@with
        val left = (size.width - canvas.width * outputScale) / 2f
        val top = (size.height - canvas.height * outputScale) / 2f
        withTransform({
            translate(left, top)
            scale(outputScale, outputScale, Offset.Zero)
        }) {
            clipRect(canvas.left, canvas.top, canvas.right, canvas.bottom) {
                if (active.size == 1) {
                    drawScene(active.single(), reducedMotion)
                } else {
                    // Flatten each scene first. The isolated sum weights the premultiplied colors
                    // once, including transparent backgrounds and overlapping children.
                    withLayer(canvas, 1f) {
                        for (scene in active) {
                            withLayer(canvas, scene.timing.opacityPermille / 1000f, BlendMode.Plus) { drawScene(scene, reducedMotion) }
                        }
                    }
                }
            }
        }
    }

    private fun activeAt(frame: Int, reduced: Boolean): List<MotionCompositionFrame> =
        document.timeline.renderedFramesAt(frame, reduced)

    private fun DrawScope.drawScene(scene: MotionCompositionFrame, reducedMotion: Boolean) {
        scene.background?.let { drawRect(it.resolve(), canvas.topLeft, canvas.size) }
        scene.nodes.forEach { drawNode(scene.sceneId, it, scene.timing.localFrame, canvas, emptyList(), reducedMotion) }
    }

    private fun DrawScope.drawNode(
        sceneId: String,
        node: MotionFrameNode,
        localFrame: Int,
        parent: Rect,
        ancestorTransforms: List<NodeTransform>,
        reducedMotion: Boolean,
    ) {
        val alpha = node.fraction(MotionTrackProperty.OPACITY)
        val reveal = node.fraction(MotionTrackProperty.REVEAL)
        val scale = node.fraction(MotionTrackProperty.SCALE)
        if (alpha <= 0f || reveal <= 0f || scale <= 0f) return

        val box = node.bounds.rect(canvas.size)
        val translation = (node.animation[MotionTrackProperty.TRANSLATION] as? MotionSampledValue.Translation)?.offset
        val transform = NodeTransform(
            pivot = box.center,
            translation = Offset(parent.width * (translation?.x ?: 0) / 1000f, parent.height * (translation?.y ?: 0) / 1000f),
            scale = scale,
            rotation = node.fraction(MotionTrackProperty.ROTATION, default = 0f),
        )
        val transforms = if (transform.isIdentity) ancestorTransforms else ancestorTransforms + transform
        withTransform({
            translate(transform.translation.x, transform.translation.y)
            rotate(transform.rotation, transform.pivot)
            scale(transform.scale, transform.scale, transform.pivot)
        }) {
            val clip = reveal < 1f || (node.content as? MotionNodeContent.Group)?.clip == true
            val paint: DrawScope.() -> Unit = {
                if (clip) {
                    clipRect(box.left, box.top, box.left + box.width * reveal, box.bottom) {
                        drawContent(sceneId, node, box, localFrame, transforms, reducedMotion)
                    }
                } else {
                        drawContent(sceneId, node, box, localFrame, transforms, reducedMotion)
                }
            }
            if (alpha < 1f) {
                val visibleCanvas = if (transforms.isEmpty()) canvas else canvas.inLocalSpace(transforms).getBounds()
                val layer = if (node.content is MotionNodeContent.Group && !clip) visibleCanvas else box.inflate(4f).intersect(visibleCanvas)
                if (!layer.isEmpty) withLayer(layer, alpha, draw = paint)
            } else {
                paint()
            }
        }
    }

    private fun DrawScope.drawContent(
        sceneId: String,
        node: MotionFrameNode,
        box: Rect,
        localFrame: Int,
        transforms: List<NodeTransform>,
        reducedMotion: Boolean,
    ) {
        val key = sceneId to node.id
        when (val value = node.content) {
            is MotionNodeContent.Group -> node.children.forEach { drawNode(sceneId, it, localFrame, box, transforms, reducedMotion) }
            is MotionNodeContent.Shape -> {
                val shape = shapes.getOrPut(key) { MotionCompositionGeometry(value.geometry, box) }
                val trace = if (MotionTrackProperty.PATH_TRACE in node.animation) node.fraction(MotionTrackProperty.PATH_TRACE) else null
                shape.draw(this, node.color(value.color), trace)
            }
            is MotionNodeContent.Asset -> clipRect(box.left, box.top, box.right, box.bottom) {
                (content.getValue(key) as CompositionContent.Asset).vector.draw(this, box)
            }
            is MotionNodeContent.Progress -> {
                val progress = (content.getValue(key) as CompositionContent.Progress).fraction
                if (progress != null) {
                    val radius = CornerRadius(box.minDimension / 2f)
                    drawRoundRect(MotionColor.NEUTRAL.resolve(), box.topLeft, box.size, radius)
                    val fill = progress * node.fraction(MotionTrackProperty.PROGRESS)
                    if (fill > 0f) drawRoundRect(node.color(value.color), box.topLeft, Size(box.width * fill, box.height), radius)
                }
            }
            is MotionNodeContent.Text -> {
                val layout = textLayouts.getOrPut(key) {
                    val resting = box.intersect(safeArea).takeUnless { it.isEmpty } ?: box
                    MotionCompositionText(
                        (content.getValue(key) as CompositionContent.Text).spans, resting, env,
                        MotionColor.INK.resolve(), MotionColor.ACCENT.resolve(),
                    )
                }
                clipRect(box.left, box.top, box.right, box.bottom) {
                    if (transforms.isEmpty()) {
                        clipRect(safeArea.left, safeArea.top, safeArea.right, safeArea.bottom) {
                            layout.draw(this, node.fraction(MotionTrackProperty.HIGHLIGHT))
                        }
                    } else {
                        clipPath(safeArea.inLocalSpace(transforms)) {
                            layout.draw(this, node.fraction(MotionTrackProperty.HIGHLIGHT))
                        }
                    }
                }
            }
            is MotionNodeContent.MapBackground -> drawMap(key, value, box)
            is MotionNodeContent.RankedRouteMap -> drawRouteMap(key, value, box, localFrame, reducedMotion)
            is MotionNodeContent.RankBadge -> drawBadge(sceneId, node.id, value, box)
            is MotionNodeContent.StatCard -> drawTextCard(sceneId, node.id, box)
            is MotionNodeContent.Counter -> drawCounter(sceneId, node.id, value, box, localFrame, reducedMotion)
            is MotionNodeContent.Comparison -> drawComparison(sceneId, node.id, value, box, localFrame, reducedMotion)
            is MotionNodeContent.FlagLabel -> drawFlagLabel(sceneId, node.id, value, box)
        }
    }

    private data class RankedMapLayout(
        val pinIds: List<String>,
        val frame: MotionMapFrame,
        val text: List<Pair<Rect, MotionCompositionText>>,
    )

    private fun DrawScope.drawMap(key: Pair<String, String>, value: MotionNodeContent.MapBackground, box: Rect) {
        val frame = mapBackgrounds.getOrPut(key) {
            mapFrame(MotionMapSpec(MotionMapAudience.PUBLIC_EDITORIAL, value.countries.map { MotionMapCountry(it) }, fitToCountries = false))
        }
        drawMapFrame(frame, box)
    }

    private fun DrawScope.drawRouteMap(
        key: Pair<String, String>,
        value: MotionNodeContent.RankedRouteMap,
        box: Rect,
        localFrame: Int,
        reducedMotion: Boolean,
    ) {
        // Pin visibility follows the route's own clock. Before the start it must not reveal
        // either endpoint; during the trace the destination is represented by the aircraft.
        val progress = value.routes.map { route -> routeProgress(route, localFrame, reducedMotion) }
        val priorities = value.routes.indices.sortedWith(compareByDescending<Int> { value.routes[it].startFrame }.thenBy { value.routes[it].rank })
        val pins = buildList {
            priorities.forEach { index ->
                val route = value.routes[index]
                if (progress[index] > 0) add(MotionMapPin("${route.id}:origin", route.origin.toCoordinate(), route.originLabel))
                if (progress[index] == 1000) {
                    add(MotionMapPin("${route.id}:destination", route.destination.toCoordinate(), route.destinationLabel))
                }
            }
        }
        val pinIds = pins.map { it.id }
        val layout = rankedMaps[key]?.takeIf { it.pinIds == pinIds } ?: run {
            val frame = mapFrame(MotionMapSpec(
                MotionMapAudience.PUBLIC_EDITORIAL, value.countries.map { MotionMapCountry(it) }, pins, fitToCountries = false,
            ), offsetPinLabels = true)
            RankedMapLayout(pinIds, frame, frame.labels.map { label ->
                val labelBox = Rect(label.x, label.y, label.x + label.width, label.y + label.height)
                labelBox to MotionCompositionText(
                    listOf(ResolvedMotionSpan(label.text, MotionTextStyle.EMPHASIS)), labelBox, env,
                    MotionColor.INK.resolve(), MotionColor.ACCENT.resolve(), fontHeightRatio = 0.68f,
                )
            }).also { rankedMaps[key] = it }
        }
        val traces = value.routes.mapIndexedNotNull { index, route ->
            progress[index].takeIf { it > 0 }?.let { it to MotionMapModel.trace(route.toRoute(), it) }
        }
        drawMapFrame(layout.frame.copy(traces = traces.map { it.second }), box) {
            layout.text.forEach { (bounds, text) ->
                drawRoundRect(MotionColor.SURFACE.resolve().copy(alpha = 0.94f), bounds.topLeft, bounds.size, CornerRadius(bounds.height * 0.22f))
                text.draw(this, 1f)
            }
            drawAircraft(layout.frame, traces.filter { it.first < 1000 }.map { it.second })
        }
    }

    private fun mapFrame(spec: MotionMapSpec, offsetPinLabels: Boolean = false): MotionMapFrame =
        MotionMapModel.frame(
            spec, WorldMapData.rings, 1000, canvas.width, worldMapHeight,
            labelPx = if (offsetPinLabels) 42f else 28f, offsetPinLabels = offsetPinLabels,
        )

    private fun DrawScope.drawMapFrame(frame: MotionMapFrame, box: Rect, extras: DrawScope.() -> Unit = {}) {
        clipRect(box.left, box.top, box.right, box.bottom) {
            val mapScale = minOf(box.width / canvas.width, box.height / worldMapHeight)
            translate(box.center.x - canvas.width * mapScale / 2f, box.center.y - worldMapHeight * mapScale / 2f) {
                scale(mapScale, mapScale, Offset.Zero) {
                    drawMotionMap(
                        frame,
                        WorldMapData.rings,
                        MotionMapColors(
                            MotionColor.NEUTRAL.resolve().copy(alpha = 0.45f),
                            MotionColor.ACCENT.resolve().copy(alpha = 0.25f),
                            MotionColor.ACCENT.resolve(),
                            MotionColor.INK.resolve(),
                        ),
                        viewportWidth = canvas.width,
                    )
                    extras()
                }
            }
        }
    }

    private fun DrawScope.drawAircraft(
        frame: MotionMapFrame,
        traces: List<MotionMapTrace>,
    ) {
        fun screen(x: Float, y: Float) = Offset(
            x * canvas.width * frame.viewport.zoom + frame.viewport.translateX,
            y * worldMapHeight * frame.viewport.zoom + frame.viewport.translateY,
        )
        for (trace in traces) {
            val points = trace.strokes.lastOrNull() ?: continue
            val endpoint = points.lastOrNull() ?: continue
            val preceding = (points.lastIndex - 1 downTo 0).firstNotNullOfOrNull { index ->
                points[index].takeIf { it != endpoint }
            } ?: continue
            val point = screen(endpoint.first, endpoint.second)
            val previous = screen(preceding.first, preceding.second)
            val angle = motionAircraftHeading(previous, point)
            val size = 12f
            withTransform({ rotate(angle, point) }) {
                drawPath(Path().apply {
                    moveTo(point.x + size, point.y)
                    lineTo(point.x - size * 0.7f, point.y - size * 0.55f)
                    lineTo(point.x - size * 0.35f, point.y)
                    lineTo(point.x - size * 0.7f, point.y + size * 0.55f)
                    close()
                }, MotionColor.INK.resolve())
            }
        }
    }

    private fun routeProgress(route: MotionRankedRoute, localFrame: Int, reducedMotion: Boolean): Int {
        if (route.durationFrames == 0) return if (localFrame >= route.startFrame) 1000 else 0
        if (reducedMotion) return 1000
        if (localFrame < route.startFrame) return 0
        return ((localFrame - route.startFrame) * 1000 / route.durationFrames).coerceAtMost(1000)
    }

    private fun DrawScope.drawBadge(sceneId: String, nodeId: String, value: MotionNodeContent.RankBadge, box: Rect) {
        drawCircle(MotionColor.ACCENT.resolve(), box.minDimension / 2f, box.center)
        drawResolvedText(sceneId, nodeId, box)
    }

    private fun DrawScope.drawTextCard(sceneId: String, nodeId: String, box: Rect) {
        drawRoundRect(MotionColor.SURFACE.resolve(), box.topLeft, box.size, CornerRadius(box.minDimension * 0.16f))
        drawResolvedText(sceneId, nodeId, box)
    }

    private fun DrawScope.drawCounter(
        sceneId: String,
        nodeId: String,
        value: MotionNodeContent.Counter,
        box: Rect,
        localFrame: Int,
        reducedMotion: Boolean,
    ) {
        val progress = counterProgress(value.value, localFrame, reducedMotion)
        drawRoundRect(MotionColor.NEUTRAL.resolve(), box.topLeft, box.size, CornerRadius(box.height / 2f))
        if (progress > 0f) {
            drawRoundRect(
                MotionColor.ACCENT.resolve(), box.topLeft,
                Size(box.width * progress, box.height), CornerRadius(box.height / 2f),
            )
        }
        drawAnimatedCounterText(
            sceneId, nodeId, box, formatMotionCount(value.value, localFrame, reducedMotion),
        )
    }

    private fun DrawScope.drawComparison(
        sceneId: String,
        nodeId: String,
        value: MotionNodeContent.Comparison,
        box: Rect,
        localFrame: Int,
        reducedMotion: Boolean,
    ) {
        drawRoundRect(MotionColor.SURFACE.resolve(), box.topLeft, box.size, CornerRadius(box.minDimension * 0.12f))
        if (value.left.unit == value.right.unit) {
            val barHeight = box.height * 0.16f
            val (leftScale, rightScale) = comparisonBarFractions(value, localFrame, reducedMotion)
            for ((scale, isLeft) in listOf(leftScale to true, rightScale to false)) {
                val bounds = if (isLeft) Rect(box.left, box.bottom - barHeight, box.center.x, box.bottom)
                else Rect(box.center.x, box.bottom - barHeight, box.right, box.bottom)
                drawRoundRect(MotionColor.NEUTRAL.resolve(), bounds.topLeft, bounds.size, CornerRadius(barHeight / 2f))
                if (scale > 0f) {
                    drawRoundRect(
                        MotionColor.ACCENT.resolve(), bounds.topLeft,
                        Size(bounds.width * scale, bounds.height), CornerRadius(barHeight / 2f),
                    )
                }
            }
        }
        drawAnimatedCounterText(sceneId, nodeId, box, comparisonText(sceneId to nodeId, value, localFrame, reducedMotion))
    }

    private fun comparisonText(
        key: Pair<String, String>,
        value: MotionNodeContent.Comparison,
        frame: Int,
        reduced: Boolean,
    ): String = formatMotionComparison(value, frame, reduced, (content.getValue(key) as CompositionContent.Comparison).equality)

    private fun DrawScope.drawAnimatedCounterText(sceneId: String, nodeId: String, box: Rect, text: String) {
        val key = sceneId to nodeId
        val cached = dynamicTextLayouts[key]
        val layout = if (cached != null && cached.first == text) cached.second else {
            MotionCompositionText(
                listOf(ResolvedMotionSpan(text, MotionTextStyle.EMPHASIS)),
                box, env, MotionColor.INK.resolve(), MotionColor.ACCENT.resolve(),
            ).also { dynamicTextLayouts[key] = text to it }
        }
        layout.draw(this, 1f)
    }

    private fun DrawScope.drawFlagLabel(
        sceneId: String,
        nodeId: String,
        value: MotionNodeContent.FlagLabel,
        box: Rect,
    ) {
        val resolved = content.getValue(sceneId to nodeId) as CompositionContent.FlagLabel
        drawRoundRect(MotionColor.SURFACE.resolve(), box.topLeft, box.size, CornerRadius(box.minDimension * 0.12f))
        val flagBox = Rect(box.left, box.top, box.left + minOf(box.height, box.width * 0.4f), box.bottom)
        clipRect(flagBox.left, flagBox.top, flagBox.right, flagBox.bottom) { resolved.vector.draw(this, flagBox) }
        val textBox = Rect(flagBox.right, box.top, box.right, box.bottom)
        val layout = textLayouts.getOrPut(sceneId to nodeId) {
            MotionCompositionText(resolved.spans, textBox, env, MotionColor.INK.resolve(), MotionColor.ACCENT.resolve())
        }
        layout.draw(this, 1f)
    }

    private fun DrawScope.drawResolvedText(sceneId: String, nodeId: String, box: Rect) {
        val layout = textLayouts.getOrPut(sceneId to nodeId) {
            val spans = (content.getValue(sceneId to nodeId) as CompositionContent.Text).spans
            MotionCompositionText(spans, box, env, MotionColor.INK.resolve(), MotionColor.ACCENT.resolve())
        }
        layout.draw(this, 1f)
    }
}

internal fun motionAircraftHeading(previous: Offset, point: Offset): Float =
    (atan2(point.y - previous.y, point.x - previous.x) * (180.0 / PI)).toFloat()

private fun MotionRankedRoute.toRoute() = MotionMapRoute(
    id,
    origin.toCoordinate(),
    destination.toCoordinate(),
)

private fun MotionGeoCoordinate.toCoordinate() = GeoCoordinate(
    latitudeMicroDegrees / 1_000_000.0,
    longitudeMicroDegrees / 1_000_000.0,
)

internal fun formatMotionCount(value: MotionCounterValue, localFrame: Int, reducedMotion: Boolean): String {
    val progressFrames = if (reducedMotion) value.durationFrames
        else (localFrame - value.startFrame).coerceIn(0, value.durationFrames)
    val amount = value.amount.toLong() * progressFrames / value.durationFrames
    return value.unit?.let { "$amount $it" } ?: amount.toString()
}

internal fun formatMotionComparison(value: MotionNodeContent.Comparison, frame: Int, reduced: Boolean, equality: String?): String = buildString {
    append(formatMotionCount(value.left, frame, reduced))
    append(" / ")
    append(formatMotionCount(value.right, frame, reduced))
    if (counterProgress(value.left, frame, reduced) == 1f && counterProgress(value.right, frame, reduced) == 1f) {
        equality?.let { append(" · ").append(it) }
    }
}

internal fun comparisonBarFractions(value: MotionNodeContent.Comparison, frame: Int, reduced: Boolean): Pair<Float, Float> {
    val maxAmount = maxOf(value.left.amount, value.right.amount, 1)
    return (value.left.amount.toFloat() / maxAmount * counterProgress(value.left, frame, reduced)) to
        (value.right.amount.toFloat() / maxAmount * counterProgress(value.right, frame, reduced))
}

private fun counterProgress(value: MotionCounterValue, localFrame: Int, reducedMotion: Boolean): Float {
    if (reducedMotion) return 1f
    if (localFrame < value.startFrame) return 0f
    return ((localFrame - value.startFrame).toFloat() / value.durationFrames).coerceAtMost(1f)
}

private data class NodeTransform(val pivot: Offset, val translation: Offset, val scale: Float, val rotation: Float) {
    val isIdentity get() = translation == Offset.Zero && scale == 1f && rotation == 0f
    private val radians = -rotation * (PI / 180)
    private val cosine = cos(radians).toFloat()
    private val sine = sin(radians).toFloat()

    fun inverse(point: Offset): Offset {
        val delta = (point - translation - pivot) / scale
        return pivot + Offset(delta.x * cosine - delta.y * sine, delta.x * sine + delta.y * cosine)
    }
}

private fun Rect.inLocalSpace(transforms: List<NodeTransform>): Path = Path().apply {
    fun local(point: Offset) = transforms.fold(point) { current, transform -> transform.inverse(current) }
    val start = local(topLeft)
    moveTo(start.x, start.y)
    for (corner in listOf(topRight, bottomRight, bottomLeft)) {
        val point = local(corner)
        lineTo(point.x, point.y)
    }
    close()
}

private fun MotionBounds.rect(size: Size) = Rect(
    left = size.width * x / 1000f,
    top = size.height * y / 1000f,
    right = size.width * (x + width) / 1000f,
    bottom = size.height * (y + height) / 1000f,
)

private fun MotionFrameNode.fraction(property: MotionTrackProperty, default: Float = 1f): Float =
    (animation[property] as? MotionSampledValue.Scalar)?.amount?.div(1000f) ?: default

private fun MotionFrameNode.color(default: MotionColor): Color {
    val track = animation[MotionTrackProperty.COLOR] as? MotionSampledValue.Color ?: return default.resolve()
    return lerp(track.from.resolve(), track.to.resolve(), track.fractionPermille / 1000f)
}

private fun MotionColor.resolve(): Color = when (this) {
    MotionColor.SURFACE -> MotionSceneStyle.palette.top
    MotionColor.INK -> Color.White
    MotionColor.ACCENT -> MotionSceneStyle.palette.accent
    MotionColor.CAUTION -> CollectorTextTokens.Closed
    MotionColor.SUCCESS -> Color(0xFF86EFAC)
    MotionColor.INFO -> Color(0xFF93C5FD)
    MotionColor.NEUTRAL -> CollectorTextTokens.Muted
}

private inline fun DrawScope.withLayer(bounds: Rect, opacity: Float, blend: BlendMode = BlendMode.SrcOver, draw: DrawScope.() -> Unit) {
    val target = drawContext.canvas
    target.saveLayer(bounds, Paint().apply {
        alpha = opacity
        blendMode = blend
    })
    try {
        draw()
    } finally {
        target.restore()
    }
}
