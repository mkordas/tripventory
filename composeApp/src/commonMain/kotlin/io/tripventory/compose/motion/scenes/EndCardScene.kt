package io.tripventory.compose.motion.scenes

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.text.font.FontWeight
import io.tripventory.compose.motion.MotionCapability
import io.tripventory.compose.motion.MotionFrameInput
import io.tripventory.compose.motion.MotionSceneContribution
import io.tripventory.compose.motion.MotionSceneKind
import io.tripventory.shared.domain.motion.MotionScene

/** Closing call to action with the brand credit. Only a resolved headline and the wordmark are shown. */
internal class EndCardScene(private val env: MotionSceneEnvironment) : MotionSceneContribution {
    override val kind = MotionSceneKind.END_CARD
    override val capabilities: Set<MotionCapability> = MotionSceneRegistry.basicCapabilities
    override fun reject(scene: MotionScene) = MotionSceneRequirements.rejection(scene)

    override fun draw(scope: DrawScope, input: MotionFrameInput) {
        val scene = input.scene as MotionScene.EndCard
        val p = MotionScenePainter(scope, env, input)
        p.background()
        val headline = env.text.resolve(scene.headlineKey, input.locale)
        val top = p.bounds.top + p.bounds.height * 0.34f
        // A quiet graphic finale, animated from frame progress, without inventing any facts.
        with(scope) {
            val center = androidx.compose.ui.geometry.Offset(p.bounds.center.x, p.bounds.center.y)
            val radius = minOf(p.bounds.width, p.bounds.height) * (0.22f + p.progress * 0.11f)
            drawCircle(p.accent.copy(alpha = 0.16f * input.opacityPermille / 1000f), radius, center,
                style = androidx.compose.ui.graphics.drawscope.Stroke(p.px(3f)))
            drawCircle(p.accent.copy(alpha = 0.08f * input.opacityPermille / 1000f), radius + p.px(38f), center,
                style = androidx.compose.ui.graphics.drawscope.Stroke(p.px(2f)))
        }
        val bottom = if (headline != null) p.text(headline, top, 88f, 48f, FontWeight.ExtraBold, Color.White, 4, p.progress) else top
        p.text(MotionSceneStyle.BRAND, bottom + p.px(56f), 64f, 36f, FontWeight.Bold, p.accent, 1, p.progress, spacing = 4f)
    }
}
