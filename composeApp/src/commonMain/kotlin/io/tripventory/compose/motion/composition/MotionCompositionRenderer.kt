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
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import io.tripventory.compose.motion.CollectorTextTokens
import io.tripventory.compose.motion.MotionSafeArea
import io.tripventory.compose.motion.scenes.MotionSceneEnvironment
import io.tripventory.compose.motion.scenes.MotionSceneStyle
import io.tripventory.shared.domain.motion.MotionBounds
import io.tripventory.shared.domain.motion.MotionColor
import io.tripventory.shared.domain.motion.MotionCompositionFrame
import io.tripventory.shared.domain.motion.MotionDocumentResult
import io.tripventory.shared.domain.motion.MotionFrameNode
import io.tripventory.shared.domain.motion.MotionNodeContent
import io.tripventory.shared.domain.motion.MotionSampledValue
import io.tripventory.shared.domain.motion.MotionTrackProperty
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal data class MotionTranscriptLine(val sceneId: String, val nodeId: String, val text: String)

/**
 * The same vector entry point serves a live Canvas and a raster target. A prepared instance belongs
 * to one drawing context. Its caches are bounded by the validated document, independent of frame order.
 */
internal class MotionCompositionRenderer(
    private val document: MotionDocumentResult.Composition,
    private val env: MotionSceneEnvironment,
    private val content: Map<Pair<String, String>, CompositionContent>,
) {
    val format = document.script.format
    val totalFrames = document.timeline.totalFrames

    private val canvas = Rect(Offset.Zero, Size(format.width.toFloat(), format.height.toFloat()))
    private val safeArea = MotionSafeArea.REELS_V1.bounds(canvas.size)
    private val textLayouts = mutableMapOf<Pair<String, String>, MotionCompositionText>()
    private val shapes = mutableMapOf<Pair<String, String>, MotionCompositionGeometry>()

    fun transcriptAt(frame: Int, reducedMotion: Boolean = false): List<MotionTranscriptLine> = buildList {
        fun append(sceneId: String, node: MotionFrameNode) {
            val text = when (val item = content[sceneId to node.id]) {
                is CompositionContent.Text -> item.transcript
                is CompositionContent.Progress -> item.transcript
                else -> null
            }
            if (text != null) add(MotionTranscriptLine(sceneId, node.id, text))
            node.children.forEach { append(sceneId, it) }
        }
        activeAt(frame, reducedMotion).forEach { scene ->
            scene.nodes.forEach { append(scene.sceneId, it) }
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
                    drawScene(active.single())
                } else {
                    // Flatten each scene first. The isolated sum weights the premultiplied colors
                    // once, including transparent backgrounds and overlapping children.
                    withLayer(canvas, 1f) {
                        for (scene in active) {
                            withLayer(canvas, scene.timing.opacityPermille / 1000f, BlendMode.Plus) { drawScene(scene) }
                        }
                    }
                }
            }
        }
    }

    private fun activeAt(frame: Int, reduced: Boolean): List<MotionCompositionFrame> {
        val active = document.timeline.frameStateAt(frame, reduced)
        if (!reduced || active.size <= 1) return active
        return listOf(active.last { it.timing.opacityPermille >= 500 })
    }

    private fun DrawScope.drawScene(scene: MotionCompositionFrame) {
        scene.background?.let { drawRect(it.resolve(), canvas.topLeft, canvas.size) }
        scene.nodes.forEach { drawNode(scene.sceneId, it, canvas, emptyList()) }
    }

    private fun DrawScope.drawNode(
        sceneId: String,
        node: MotionFrameNode,
        parent: Rect,
        ancestorTransforms: List<NodeTransform>,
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
                        drawContent(sceneId, node, box, transforms)
                    }
                } else {
                    drawContent(sceneId, node, box, transforms)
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

    private fun DrawScope.drawContent(sceneId: String, node: MotionFrameNode, box: Rect, transforms: List<NodeTransform>) {
        val key = sceneId to node.id
        when (val value = node.content) {
            is MotionNodeContent.Group -> node.children.forEach { drawNode(sceneId, it, box, transforms) }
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
        }
    }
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
