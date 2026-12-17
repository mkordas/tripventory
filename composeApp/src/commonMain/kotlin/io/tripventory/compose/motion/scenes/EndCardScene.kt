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
        p.passportFrame()
        val h = p.bounds.height
        p.travelArt(MotionTravelArt.COMPASS, androidx.compose.ui.geometry.Offset(p.bounds.center.x, p.bounds.top + h * 0.30f),
            minOf(p.bounds.width * 0.30f, h * 0.22f))
        val headline = env.text.resolve(scene.headlineKey, input.locale)
        val top = p.bounds.top + h * 0.52f
        if (headline != null) p.text(headline, top, 112f, 48f, FontWeight.ExtraBold, Color.White, 4,
            floor = p.bounds.top + h * 0.82f)
        p.rule(p.bounds.top + h * 0.86f)
        p.text(MotionSceneStyle.BRAND.uppercase(), p.bounds.top + h * 0.90f, 48f, 28f,
            FontWeight.Bold, p.accent, 1, spacing = 4f)
    }
}
