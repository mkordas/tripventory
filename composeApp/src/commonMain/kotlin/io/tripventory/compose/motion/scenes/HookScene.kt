package io.tripventory.compose.motion.scenes

import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.text.font.FontWeight
import io.tripventory.compose.motion.MotionCapability
import io.tripventory.compose.motion.MotionFrameInput
import io.tripventory.compose.motion.MotionSceneContribution
import io.tripventory.compose.motion.MotionSceneKind
import io.tripventory.shared.domain.motion.MotionScene

/** Opening headline. An unresolvable key draws the brand only, never the raw key. */
internal class HookScene(private val env: MotionSceneEnvironment) : MotionSceneContribution {
    override val kind = MotionSceneKind.HOOK
    override val capabilities: Set<MotionCapability> = MotionSceneRegistry.basicCapabilities
    override fun reject(scene: MotionScene) = MotionSceneRequirements.rejection(scene)

    override fun draw(scope: DrawScope, input: MotionFrameInput) {
        val scene = input.scene as MotionScene.Hook
        val p = MotionScenePainter(scope, env, input)
        p.background()
        val headline = env.text.resolve(scene.headlineKey, input.locale)
        val top = p.bounds.top + p.bounds.height * 0.32f
        p.text(MotionSceneStyle.BRAND.uppercase(), top - p.px(110f), 40f, 28f, FontWeight.Bold, p.accent, 1, spacing = 6f)
        if (headline != null) p.text(headline, top, 104f, 56f, FontWeight.ExtraBold, androidx.compose.ui.graphics.Color.White, 5, 0.65f + p.progress * 0.35f)
    }
}
