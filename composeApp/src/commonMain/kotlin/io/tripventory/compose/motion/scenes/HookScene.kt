package io.tripventory.compose.motion.scenes

import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.text.font.FontWeight
import io.tripventory.compose.motion.MotionCapability
import io.tripventory.compose.motion.MotionFrameInput
import io.tripventory.compose.motion.MotionSceneContribution
import io.tripventory.compose.motion.MotionSceneKind
import io.tripventory.shared.domain.motion.MotionScene

/** Opening headline. An unresolvable key draws the brand only, never the raw key. */
internal class HookScene(private val env: MotionSceneEnvironment, private val reportingYear: Int? = null) : MotionSceneContribution {
    override val kind = MotionSceneKind.HOOK
    override val capabilities: Set<MotionCapability> = MotionSceneRegistry.basicCapabilities
    override fun reject(scene: MotionScene) = MotionSceneRequirements.rejection(scene)

    override fun draw(scope: DrawScope, input: MotionFrameInput) {
        val scene = input.scene as MotionScene.Hook
        val p = MotionScenePainter(scope, env, input)
        p.background()
        // An extended sparse opening has a slow, deterministic graphic movement rather
        // than a blank hold; reduced-motion renders the final state immediately.
        with(scope) {
            val center = androidx.compose.ui.geometry.Offset(p.bounds.center.x, p.bounds.center.y)
            val progress = p.progress
            val radius = minOf(p.bounds.width, p.bounds.height) * (0.25f + 0.18f * progress)
            drawCircle(p.accent.copy(alpha = 0.10f * input.opacityPermille / 1000f), radius, center,
                style = androidx.compose.ui.graphics.drawscope.Stroke(p.px(2f)))
        }
        val headline = env.text.resolve(scene.headlineKey, input.locale)
        val top = p.bounds.top + p.bounds.height * 0.32f
        p.text(MotionSceneStyle.BRAND.uppercase(), top - p.px(110f), 40f, 28f, FontWeight.Bold, p.accent, 1, spacing = 6f)
        val headlineTop = reportingYear?.let { year ->
            p.text(year.toString(), top, 160f, 100f, FontWeight.ExtraBold, p.accent, 1)
        }?.plus(p.px(36f)) ?: top
        if (headline != null) p.text(headline, headlineTop, 104f, 56f, FontWeight.ExtraBold, androidx.compose.ui.graphics.Color.White, 5, 0.65f + p.progress * 0.35f)
    }
}
