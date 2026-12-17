package io.tripventory.compose.motion.scenes

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import io.tripventory.compose.map.WorldMapProjection
import io.tripventory.compose.motion.map.MotionWorldPreviewPaths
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
    // Cache only public atlas geometry at one viewport size. No animation or user state is retained.
    private var preparedAtlas: List<WorldMapRing>? = null
    private var preparedSize: Size? = null
    private var preparedPaths: MotionWorldPreviewPaths? = null
    private var preparedCountries: List<io.tripventory.compose.motion.map.MotionMapCountry>? = null
    private var preparedKeys: List<String> = emptyList()
    private var preparedFocus: Rect? = null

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
        val personal = spec.audience == MotionMapAudience.PERSONAL_AGGREGATE && spec.countries.isNotEmpty() && scene.camera == MotionCamera.WORLD
        if (personal) {
            p.passportFrame()
            p.brand()
            val fact = input.facts.firstOrNull()
            val headingKey = if (fact?.scope?.year != null) "motion.story.year.recentCountries" else "motion.story.lifetime.selectedCountryList"
            val heading = env.text.resolve(headingKey, input.locale).orEmpty()
            val shown = fact?.let { MotionNumberFormat.display(it, input.locale, 1000) }
                ?: MotionNumberFormat.format(spec.countries.size.toLong(), input.locale)
            val h = p.bounds.height
            val y = p.text(shown, p.bounds.top + h * 0.10f, 208f, 60f, FontWeight.ExtraBold, Color.White, 1,
                floor = p.bounds.top + h * 0.29f)
            p.text(heading, y + p.px(12f), 68f, 32f, FontWeight.Bold, p.accent, 2,
                floor = p.bounds.top + h * 0.40f)
            // Map coverage and annual attribution remain in accessible scene details.
        }
        val colors = MotionMapColors(
            land = Color.White.copy(alpha = 0.30f * input.opacityPermille / 1000f),
            fill = p.accent.copy(alpha = input.opacityPermille / 1000f),
            route = p.accent,
            pin = Color.White,
        )
        if (personal) {
            with(scope) {
                val top = p.bounds.top + p.bounds.height * 0.42f
                val bottom = p.bounds.bottom - p.px(24f)
                if (bottom > top) {
                    val w = p.bounds.width - p.px(48f)
                    val h = bottom - top
                    val worldH = minOf(w / WorldMapProjection.ASPECT_RATIO, h * 0.82f)
                    val worldSize = Size(w, worldH)
                    if (preparedAtlas !== atlas || preparedSize != worldSize || preparedPaths == null) {
                        preparedAtlas = atlas
                        preparedSize = worldSize
                        preparedPaths = MotionWorldPreviewPaths.build(atlas, worldSize, quietPolarBackdrop = true)
                        preparedCountries = null
                    }
                    if (preparedCountries !== spec.countries) {
                        preparedCountries = spec.countries
                        preparedKeys = spec.countries.map { it.key }
                        preparedFocus = MotionWorldPreviewPaths.detailFocus(atlas, preparedKeys)
                    }
                    val reveal = if (reduced || scene.reveal == MotionReveal.SIMULTANEOUS) 1000 else p.revealPermille
                    val focus = preparedFocus
                    val rect = Rect(p.bounds.left + p.px(24f), top, p.bounds.right - p.px(24f), bottom)
                    val radius = CornerRadius(p.px(42f))
                    val mask = Path().apply { addRoundRect(RoundRect(rect, radius)) }
                    drawRoundRect(Color(0xFF102F3D).copy(alpha = input.opacityPermille / 1000f),
                        rect.topLeft, rect.size, radius)
                    clipPath(mask) {
                        inset(rect.left, rect.top, size.width - rect.right, size.height - rect.bottom) {
                            if (focus == null) {
                                val mapTop = (size.height - worldH) / 2f
                                inset(0f, mapTop, 0f, size.height - mapTop - worldH) {
                                    preparedPaths?.draw(this, preparedKeys, reveal, colors)
                                }
                            } else {
                                preparedPaths?.drawDetail(this, preparedKeys, reveal, colors,
                                    Rect(0f, 0f, size.width, size.height), focus)
                                // One coherent composition: a small inset preserves global context.
                                val margin = p.px(24f)
                                val miniW = size.width * 0.38f
                                val miniH = worldH * miniW / w
                                val mini = Rect(margin, size.height - miniH - margin, margin + miniW, size.height - margin)
                                val miniRadius = CornerRadius(p.px(16f))
                                drawRoundRect(Color(0xFF092330).copy(alpha = input.opacityPermille / 1000f), mini.topLeft, mini.size, miniRadius)
                                val miniMask = Path().apply { addRoundRect(RoundRect(mini, miniRadius)) }
                                clipPath(miniMask) {
                                    withTransform({
                                        translate(mini.left, mini.top)
                                        scale(miniW / w, miniW / w, androidx.compose.ui.geometry.Offset.Zero)
                                    }) {
                                        preparedPaths?.draw(this, preparedKeys, reveal, colors)
                                    }
                                }
                                drawRoundRect(p.accent.copy(alpha = 0.60f * input.opacityPermille / 1000f),
                                    mini.topLeft, mini.size, miniRadius, style = Stroke(p.px(2f)))
                            }
                        }
                    }
                    drawRoundRect(p.accent.copy(alpha = 0.35f * input.opacityPermille / 1000f), rect.topLeft,
                        rect.size, radius, style = Stroke(p.px(2f)))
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
