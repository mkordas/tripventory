package io.tripventory.compose.motion.composition

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import io.tripventory.compose.motion.CollectorTextTokens
import io.tripventory.compose.motion.MotionSafeArea
import io.tripventory.compose.motion.scenes.MotionSceneEnvironment
import io.tripventory.compose.motion.scenes.MotionSceneStyle
import io.tripventory.shared.domain.motion.MotionBounds
import io.tripventory.shared.domain.motion.MotionColor
import io.tripventory.shared.domain.motion.MotionCompositionBindings
import io.tripventory.shared.domain.motion.MotionCompositionFrame
import io.tripventory.shared.domain.motion.MotionFrameNode
import io.tripventory.shared.domain.motion.MotionNodeContent
import io.tripventory.shared.domain.motion.MotionOutputProfile
import io.tripventory.shared.domain.motion.MotionTextStyle
import io.tripventory.shared.domain.motion.doctor.MotionDoctorGlyphLayout
import io.tripventory.shared.domain.motion.doctor.MotionDoctorPreflight
import io.tripventory.shared.domain.motion.doctor.MotionDoctorPreflightReport
import io.tripventory.shared.domain.motion.doctor.MotionDoctorRenderCapabilities
import kotlin.math.max
import kotlin.math.pow

internal class MotionCompositionDoctor(
    private val ready: MotionCompositionPreparation.Ready,
    private val env: MotionSceneEnvironment,
) {
    private val renderer = ready.renderer
    private val format = renderer.format
    private val safeArea = MotionSafeArea.REELS_V1.bounds(Size(format.width.toFloat(), format.height.toFloat()))
    private val staticText = mutableMapOf<Pair<String, String>, MotionCompositionText>()
    private val dynamicText = mutableMapOf<Pair<String, String>, MotionCompositionText>()

    fun analyze(
        profile: MotionOutputProfile,
        assetVersions: Map<String, String>,
        capabilities: MotionDoctorRenderCapabilities,
        bindings: MotionCompositionBindings,
        shouldContinue: (frame: Int, checkedFrames: Int) -> Boolean,
    ): MotionDoctorPreflightReport = MotionDoctorPreflight.analyze(
        renderer.document, profile, assetVersions, capabilities, bindings, ::measure, shouldContinue,
    )

    private fun measure(
        scene: MotionCompositionFrame,
        node: MotionFrameNode,
        @Suppress("UNUSED_PARAMETER") reducedMotion: Boolean,
    ): MotionDoctorGlyphLayout? {
        val key = scene.sceneId to node.id
        val intersection = pixelBounds(node.bounds).intersect(safeArea)
        if (intersection.isEmpty) return MotionDoctorGlyphLayout(0, 0, false, null)
        val box = intersection
        val background = scene.background ?: MotionColor.SURFACE
        val layout = when (val content = node.content) {
            is MotionNodeContent.Text -> staticText.getOrPut(key) {
                val spans = (ready.content.getValue(key) as CompositionContent.Text).spans
                MotionCompositionText(spans, box, env, MotionColor.INK.resolve(), MotionColor.ACCENT.resolve())
            }
            is MotionNodeContent.RankBadge, is MotionNodeContent.StatCard -> staticText.getOrPut(key) {
                val spans = (ready.content.getValue(key) as CompositionContent.Text).spans
                MotionCompositionText(spans, box, env, MotionColor.INK.resolve(), MotionColor.ACCENT.resolve())
            }
            is MotionNodeContent.FlagLabel -> staticText.getOrPut(key) {
                val resolved = ready.content.getValue(key) as CompositionContent.FlagLabel
                val flagWidth = minOf(box.height, box.width * 0.4f)
                val textBox = Rect(box.left + flagWidth, box.top, box.right, box.bottom)
                MotionCompositionText(
                    resolved.spans, textBox, env, MotionColor.INK.resolve(), MotionColor.ACCENT.resolve(),
                )
            }
            is MotionNodeContent.Counter -> dynamicText.getOrPut(key) {
                val finalFrame = content.value.startFrame + content.value.durationFrames
                val text = formatMotionCount(content.value, finalFrame, true)
                MotionCompositionText(
                    listOf(ResolvedMotionSpan(text, MotionTextStyle.EMPHASIS)),
                    box, env, MotionColor.INK.resolve(), MotionColor.ACCENT.resolve(),
                )
            }
            is MotionNodeContent.Comparison -> dynamicText.getOrPut(key) {
                val finalFrame = maxOf(
                    content.left.startFrame + content.left.durationFrames,
                    content.right.startFrame + content.right.durationFrames,
                )
                val text = buildString {
                    append(formatMotionCount(content.left, finalFrame, true))
                    append(" / ")
                    append(formatMotionCount(content.right, finalFrame, true))
                    (ready.content.getValue(key) as CompositionContent.Comparison).equality?.let {
                        append(" · ").append(it)
                    }
                }
                MotionCompositionText(
                    listOf(ResolvedMotionSpan(text, MotionTextStyle.EMPHASIS)),
                    box, env, MotionColor.INK.resolve(), MotionColor.ACCENT.resolve(),
                )
            }
            else -> return null
        }
        return MotionDoctorGlyphLayout(
            layout.width, layout.height, layout.hasVisualOverflow, minContrastPermille(background),
        )
    }

    private fun pixelBounds(bounds: MotionBounds): Rect {
        val x = format.width * bounds.x / 1000f
        val y = format.height * bounds.y / 1000f
        return Rect(x, y, x + format.width * bounds.width / 1000f, y + format.height * bounds.height / 1000f)
    }

    private fun minContrastPermille(background: MotionColor): Int {
        val ink = contrast(MotionColor.INK.resolve(), background.resolve())
        val accent = contrast(MotionColor.ACCENT.resolve(), background.resolve())
        return (minOf(ink, accent) * 1000).toInt()
    }

    private fun contrast(foreground: Color, background: Color): Double {
        val first = relativeLuminance(foreground)
        val second = relativeLuminance(background)
        return (max(first, second) + 0.05) / (minOf(first, second) + 0.05)
    }

    private fun relativeLuminance(color: Color): Double {
        fun channel(value: Float): Double {
            val channel = value.toDouble()
            return if (channel <= 0.03928) channel / 12.92 else ((channel + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(color.red) + 0.7152 * channel(color.green) + 0.0722 * channel(color.blue)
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

    companion object {
        const val RENDERER_VERSION = "motion-composition-renderer-1"
    }
}
