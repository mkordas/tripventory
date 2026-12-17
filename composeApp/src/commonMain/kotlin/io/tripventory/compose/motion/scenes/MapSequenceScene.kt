package io.tripventory.compose.motion.scenes

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import io.tripventory.compose.map.WorldMapRing
import io.tripventory.compose.motion.CollectorMotion
import io.tripventory.compose.motion.MotionCapability
import io.tripventory.compose.motion.MotionFrameInput
import io.tripventory.compose.motion.MotionSceneContribution
import io.tripventory.compose.motion.MotionSceneKind
import io.tripventory.compose.motion.map.MotionMapAudience
import io.tripventory.compose.motion.map.MotionMapColors
import io.tripventory.compose.motion.map.MotionMapModel
import io.tripventory.compose.motion.map.MotionMapSpec
import io.tripventory.compose.motion.map.drawMotionMap
import io.tripventory.shared.domain.motion.MotionCamera
import io.tripventory.shared.domain.motion.MotionReveal
import io.tripventory.shared.domain.motion.MotionScene

/** Assembler-supplied map subjects. This scene never invents country keys, pins or routes. */
internal fun interface MotionMapSpecSource {
    fun spec(input: MotionFrameInput): MotionMapSpec?

    companion object {
        val None = MotionMapSpecSource {
            MotionMapSpec(MotionMapAudience.PERSONAL_AGGREGATE, emptyList(), redactNames = true, fitToCountries = false)
        }
    }
}

/**
 * Geographic sequence over the pinned atlas. Personal aggregate frames fill countries only; pins and traces
 * stay off unless the assembler supplied a public editorial spec.
 */
internal class MapSequenceScene(
    private val env: MotionSceneEnvironment,
    private val maps: MotionMapSpecSource = MotionMapSpecSource.None,
    private val rings: () -> List<WorldMapRing> = { emptyList() },
) : MotionSceneContribution {
    override val kind = MotionSceneKind.MAP_SEQUENCE
    override val capabilities: Set<MotionCapability> =
        MotionSceneRegistry.basicCapabilities + MotionCapability.WORLD_CAMERA

    override fun reject(scene: MotionScene): String? {
        if (scene !is MotionScene.MapSequence) return MotionSceneIssue.NOT_A_BASIC_SCENE.message
        val refs = scene.factRefs.distinct().size
        return when {
            scene.frames < MIN_FRAMES -> MotionSceneIssue.TOO_SHORT.message
            scene.frames > MAX_FRAMES -> MotionSceneIssue.TOO_LONG.message
            refs < 1 -> MotionSceneIssue.MISSING_FACT.message
            else -> null
        }
    }

    override fun draw(scope: DrawScope, input: MotionFrameInput) {
        val scene = input.scene as MotionScene.MapSequence
        val p = MotionScenePainter(scope, env, input)
        p.background()
        val base = maps.spec(input) ?: MotionMapSpecSource.None.spec(input)!!
        val fit = scene.camera == MotionCamera.FIT_TARGETS && base.countries.isNotEmpty()
        val spec = base.copy(fitToCountries = fit)
        val reduced = input.motion == CollectorMotion.REDUCED
        val progress = when {
            reduced || scene.reveal == MotionReveal.SIMULTANEOUS -> 1000
            else -> input.progressPermille
        }
        val atlas = rings()
        val personal = spec.audience == MotionMapAudience.PERSONAL_AGGREGATE && spec.countries.isNotEmpty()
        if (personal) {
            val fact = input.facts.firstOrNull()
            val heading = fact?.labelKey?.let { env.text.resolve(it, input.locale) }.orEmpty()
            val next = p.text(heading, p.bounds.top, 46f, 24f, FontWeight.Bold, Color.White, 2)
            p.text(spec.countries.size.toString(), next + p.px(16f), 104f, 48f, FontWeight.ExtraBold, p.accent, 1)
        }
        val colors = MotionMapColors(
            land = Color.White.copy(alpha = 0.12f * input.opacityPermille / 1000f),
            fill = p.accent.copy(alpha = 0.85f * input.opacityPermille / 1000f),
            route = p.accent,
            pin = Color.White,
        )
        if (personal) {
            with(scope) {
                val top = p.bounds.top + p.px(290f)
                val bottom = p.bounds.bottom
                if (bottom > top) inset(0f, top, 0f, size.height - bottom) {
                    val mapFrame = MotionMapModel.frame(spec, atlas, progress, size.width, size.height, p.px(14f))
                    drawMotionMap(mapFrame, atlas, colors)
                }
            }
            return
        }
        val frame = MotionMapModel.frame(spec, atlas, progress, scope.size.width, scope.size.height, p.px(14f))
        with(scope) { drawMotionMap(frame, atlas, colors) }
        frame.labels.forEach { label ->
            p.text(
                label.text, label.y, 16f, 10f, FontWeight.Medium, Color.White, 1, p.progress,
                left = label.x, width = label.width.coerceAtLeast(p.px(24f)), align = TextAlign.Start,
            )
        }
    }

    companion object {
        const val MIN_FRAMES = 60
        const val MAX_FRAMES = 300
    }
}
