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
 * Headline plus one count-up scalar (`n` or `n / of` for a comparison against a total). Labels come from a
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
        p.passportFrame()
        val fact = input.facts.firstOrNull() ?: return
        val h = p.bounds.height
        val headline = env.text.resolve(scene.headlineKey, input.locale)
        val caption = label(fact, input.locale)
        // Keep the factual target and context readable even on the first paused frame.
        // Animation belongs to the decorative orbit, not an ambiguous intermediate count.
        p.orbit(androidx.compose.ui.geometry.Offset(p.bounds.center.x, p.bounds.top + h * 0.52f),
            minOf(p.bounds.width * 0.43f, h * 0.34f))
        if (headline != null) p.text(headline, p.bounds.top + h * 0.12f, 82f, 42f,
            FontWeight.Bold, p.accent, 3, floor = p.bounds.top + h * 0.36f)
        p.text(MotionNumberFormat.display(fact, input.locale, 1000), p.bounds.top + h * 0.38f,
            280f, 60f, FontWeight.ExtraBold, Color.White, 2, floor = p.bounds.top + h * 0.70f)
        if (caption != null && caption != headline) p.text(caption, p.bounds.top + h * 0.73f,
            64f, 32f, FontWeight.Medium, p.muted(), 3, floor = p.bounds.bottom - p.px(48f))
        p.rule(p.bounds.bottom - p.px(28f))
    }
}
