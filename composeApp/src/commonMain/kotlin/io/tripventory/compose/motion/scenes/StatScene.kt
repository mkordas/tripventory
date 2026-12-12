package io.tripventory.compose.motion.scenes

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.text.font.FontWeight
import io.tripventory.compose.motion.MotionCapability
import io.tripventory.compose.motion.MotionFrameInput
import io.tripventory.compose.motion.MotionSceneContribution
import io.tripventory.compose.motion.MotionSceneKind
import io.tripventory.shared.domain.motion.MotionFact
import io.tripventory.shared.domain.motion.MotionScene

/**
 * Headline plus one count-up scalar, or two scalars side by side as a comparison. Labels come from a
 * catalogue key, or the literal label that the privacy-checked snapshot allows. Unknown shows a dash.
 */
internal class StatScene(private val env: MotionSceneEnvironment) : MotionSceneContribution {
    override val kind = MotionSceneKind.STAT
    override val capabilities: Set<MotionCapability> = MotionSceneRegistry.basicCapabilities
    override fun reject(scene: MotionScene) = MotionSceneRequirements.rejection(scene)

    private fun label(f: MotionFact, locale: String): String? = f.label ?: f.labelKey?.let { env.text.resolve(it, locale) }

    override fun draw(scope: DrawScope, input: MotionFrameInput) {
        val scene = input.scene as MotionScene.Stat
        val p = MotionScenePainter(scope, env, input)
        p.background()
        val headline = env.text.resolve(scene.headlineKey, input.locale)
        var y = p.bounds.top + p.bounds.height * 0.12f
        if (headline != null) y = p.text(headline, y, 60f, 36f, FontWeight.Bold, p.muted(), 3, p.progress)
        y += p.px(70f)
        val facts = input.facts.take(2)
        // Two facts share the width as stacked rows so long numbers keep full width in both formats.
        facts.forEach { f ->
            y = p.text(MotionNumberFormat.display(f, input.locale, input.progressPermille), y, if (facts.size == 1) 220f else 150f, 72f, FontWeight.ExtraBold, Color.White, 1)
            label(f, input.locale)?.let { y = p.text(it, y + p.px(8f), 52f, 30f, FontWeight.Medium, p.accent, 2, p.progress) }
            y += p.px(64f)
        }
    }
}
