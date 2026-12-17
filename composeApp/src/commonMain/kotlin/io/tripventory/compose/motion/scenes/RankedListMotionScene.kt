package io.tripventory.compose.motion.scenes

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.text.font.FontWeight
import io.tripventory.compose.motion.CollectorMotion
import io.tripventory.compose.motion.MotionCapability
import io.tripventory.compose.motion.MotionFrameInput
import io.tripventory.compose.motion.MotionSceneContribution
import io.tripventory.compose.motion.MotionSceneKind
import io.tripventory.shared.domain.motion.MotionLimits
import io.tripventory.shared.domain.motion.MotionScene

/**
 * Typed [MotionScene.RankedList] contribution for the assembled preview. Rows follow the fact list order
 * (ties keep it); at most eight. Distinct from [RankedListScene], which animates a Wrapped ranking card.
 */
internal class RankedListMotionScene(private val env: MotionSceneEnvironment) : MotionSceneContribution {
    override val kind = MotionSceneKind.RANKED_LIST
    override val capabilities: Set<MotionCapability> = MotionSceneRegistry.basicCapabilities

    override fun reject(scene: MotionScene): String? {
        if (scene !is MotionScene.RankedList) return MotionSceneIssue.NOT_A_BASIC_SCENE.message
        val refs = scene.factRefs.distinct().size
        return when {
            scene.frames < MIN_FRAMES -> MotionSceneIssue.TOO_SHORT.message
            scene.frames > MAX_FRAMES -> MotionSceneIssue.TOO_LONG.message
            refs < 1 || refs > MotionLimits.MAX_RANKED_ROWS -> "needs 1 to ${MotionLimits.MAX_RANKED_ROWS} facts"
            else -> null
        }
    }

    override fun draw(scope: DrawScope, input: MotionFrameInput) {
        val scene = input.scene as MotionScene.RankedList
        val p = MotionScenePainter(scope, env, input)
        p.background()
        val headline = env.text.resolve(scene.headlineKey, input.locale)
        var y = p.bounds.top
        if (headline != null) y = p.text(headline, y, 72f, 32f, FontWeight.Bold, p.accent, 3,
            floor = p.bounds.top + p.bounds.height * 0.24f)
        y += p.px(16f)
        // The local trip-mode ranking carries the original aggregate as its first fact.
        // Show it separately so the top three rows never look like an exhaustive total.
        val total = if (scene.headlineKey == "motion.story.tripModes")
            input.facts.firstOrNull { it.methodKey == "motion.method.completedTrips" } else null
        if (total != null) {
            val label = total.labelKey?.let { env.text.resolve(it, input.locale) }.orEmpty()
            val value = MotionNumberFormat.display(total, input.locale, 1000)
            y = p.text("$label: $value", y, 72f, 32f, FontWeight.ExtraBold, Color.White, 2,
                floor = p.bounds.top + p.bounds.height * 0.42f)
            y += p.px(16f)
        }
        val rows = input.facts.filter { it.id != total?.id }.take(MotionLimits.MAX_RANKED_ROWS)
        if (rows.isEmpty()) return
        val rowH = ((p.bounds.bottom - y) / rows.size).coerceAtLeast(p.px(48f))
        val animate = input.motion != CollectorMotion.REDUCED
        val stagger = 120
        rows.forEachIndexed { i, fact ->
            val reveal = if (!animate) 1f else {
                ((p.revealPermille - i * stagger) * 1000f / (1000 - (rows.size - 1).coerceAtLeast(0) * stagger)).coerceIn(0f, 1000f) / 1000f
            }
            val top = y + rowH * i
            val bottom = (top + rowH - p.px(10f)).coerceAtMost(p.bounds.bottom)
            if (bottom > top) {
                val rect = androidx.compose.ui.geometry.Rect(p.bounds.left, top, p.bounds.right, bottom)
                p.panel(rect, i == 0)
                val pad = p.px(20f)
                val label = fact.label ?: fact.labelKey?.let { env.text.resolve(it, input.locale) }
                if (label != null) p.text(label, top + (bottom - top) * 0.2f, 54f, 24f, FontWeight.Medium,
                    p.muted(), 2, left = rect.left + pad, width = rect.width * 0.60f - pad * 2,
                    align = androidx.compose.ui.text.style.TextAlign.Start, floor = bottom)
                p.text(MotionNumberFormat.display(fact, input.locale, 1000), top + (bottom - top) * 0.15f,
                    110f, 28f, FontWeight.ExtraBold, Color.White, 1, left = rect.left + rect.width * 0.60f,
                    width = rect.width * 0.40f - pad, align = androidx.compose.ui.text.style.TextAlign.End, floor = bottom)
                val barY = bottom - p.px(8f)
                with(scope) {
                    drawLine(p.accent.copy(alpha = 0.7f * reveal * input.opacityPermille / 1000f),
                        androidx.compose.ui.geometry.Offset(rect.left + pad, barY),
                        androidx.compose.ui.geometry.Offset(rect.left + pad + (rect.width - 2 * pad) * reveal, barY), p.px(3f))
                }
            }
        }
    }

    companion object {
        const val MIN_FRAMES = 60
        const val MAX_FRAMES = 300
    }
}
