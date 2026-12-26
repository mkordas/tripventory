package io.tripventory.compose.motion.scenes

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.text.font.FontWeight
import io.tripventory.compose.map.WorldMapRing
import io.tripventory.compose.motion.CollectorMotion
import io.tripventory.compose.motion.MotionCapability
import io.tripventory.compose.motion.MotionFrameInput
import io.tripventory.compose.motion.MotionSceneContribution
import io.tripventory.compose.motion.MotionSceneKind
import io.tripventory.compose.motion.map.MotionMapColors
import io.tripventory.compose.motion.map.MotionWorldPreviewPaths
import io.tripventory.shared.domain.motion.MotionCamera
import io.tripventory.shared.domain.motion.MotionFact
import io.tripventory.shared.domain.motion.MotionScene
import io.tripventory.shared.explore.ExploreState
import kotlinx.datetime.LocalDate

/** Only year labels and already permitted atlas keys survive the Time Machine projection. */
internal data class AtlasInkFrame(val year: Int?, val keys: List<String>)

internal class AtlasInkTimeline private constructor(
    private val dated: List<AtlasInkFrame>,
    val closing: AtlasInkFrame,
) {
    fun at(frame: Int, frames: Int, reduced: Boolean): AtlasInkFrame {
        require(frames >= 2 && frame in 0 until frames)
        // Eased progress can round to 1000 early. Only the exact last frame is all-time.
        if (reduced || frame == frames - 1) return closing
        if (dated.isEmpty()) return AtlasInkFrame(null, emptyList())
        return dated[(frame.toLong() * dated.size / (frames - 1)).toInt()]
    }

    companion object {
        /** The caller supplies permitted years and explicit sides, never a catalogue-wide country inference. */
        fun project(state: ExploreState, years: List<Int>, allowedKeys: Map<String, String>): AtlasInkTimeline {
            val current = allowedKeys.filterKeys { state.project(it).isBeen }
            val ink = linkedSetOf<String>()
            val dated = years.distinct().sorted().map { year ->
                val projection = state.projectAt(LocalDate(year, 12, 31)).state
                ink.addAll(current.filterKeys { projection.project(it).isBeen }.values.sorted())
                AtlasInkFrame(year, ink.toList())
            }
            ink.addAll(current.values.sorted())
            return AtlasInkTimeline(dated, AtlasInkFrame(null, ink.toList()))
        }
    }
}

/** MAP_SEQUENCE variant using the same offline world paths, masks and stamp silhouettes as Wrapped. */
internal class AtlasTimeLapseScene(
    private val env: MotionSceneEnvironment,
    private val fact: MotionFact,
    private val timeline: AtlasInkTimeline,
    private val rings: List<WorldMapRing>,
) : MotionSceneContribution {
    override val kind = MotionSceneKind.MAP_SEQUENCE
    override val capabilities = MotionSceneRegistry.basicCapabilities + MotionCapability.WORLD_CAMERA
    private var prepared: Pair<Size, MotionWorldPreviewPaths>? = null

    override fun reject(scene: MotionScene): String? =
        if (scene is MotionScene.MapSequence && scene.camera == MotionCamera.WORLD &&
            scene.factRefs == listOf(fact.id) && scene.frames in MapSequenceScene.MIN_FRAMES..MapSequenceScene.MAX_FRAMES
        ) null else "Expected a miniature atlas"

    override fun draw(scope: DrawScope, input: MotionFrameInput) {
        if (!input.publicNamesAllowed || input.facts.singleOrNull() != fact || reject(input.scene) != null) return
        val frame = timeline.at(input.localFrame, input.scene.frames, input.motion == CollectorMotion.REDUCED)
        val painter = MotionScenePainter(scope, env, input)
        painter.background()
        painter.passportFrame()
        painter.brand()
        val b = painter.bounds
        val h = b.height
        val headline = frame.year?.toString() ?: env.text.resolve("motion.mini.all", input.locale).orEmpty()
        painter.text(headline, b.top + h * 0.10f, 168f, 42f, FontWeight.ExtraBold, Color.White, 1,
            floor = b.top + h * 0.30f)
        val viewport = Size(b.width * 0.94f, h * 0.42f)
        val paths = prepared?.takeIf { it.first == viewport }?.second
            ?: MotionWorldPreviewPaths.build(rings, viewport, quietPolarBackdrop = true).also { prepared = viewport to it }
        val colors = MotionMapColors(Color.White.copy(alpha = 0.32f), painter.accent, painter.accent, Color.White)
        scope.translate(b.center.x - viewport.width / 2, b.top + h * 0.30f) {
            paths.draw(this, frame.keys, 1000, colors)
        }
        val stamps = frame.keys.takeLast(5)
        val step = minOf(b.width * 0.17f, h * 0.15f)
        stamps.forEachIndexed { index, key ->
            val x = b.center.x + (index - stamps.lastIndex / 2f) * step
            val center = Offset(x, b.top + h * 0.80f)
            paths.drawStamp(scope, key, Rect(center, step * 0.37f), painter.accent)
        }
        val caption = env.text.resolve(requireNotNull(fact.labelKey), input.locale).orEmpty()
        painter.text(caption, b.top + h * 0.90f, 48f, 26f, FontWeight.Bold, painter.accent, 1,
            floor = b.top + h * 0.98f)
    }
}
