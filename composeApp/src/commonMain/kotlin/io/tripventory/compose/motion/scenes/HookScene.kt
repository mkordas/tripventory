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
        p.passportFrame()
        val h = p.bounds.height
        val studio = env.studioLayout && reportingYear == null
        val inset = if (studio) p.bounds.width * 0.045f else 0f
        val center = androidx.compose.ui.geometry.Offset(p.bounds.center.x, p.bounds.top + h * (if (studio) 0.32f else 0.29f))
        p.travelArt(MotionTravelArt.GLOBE, center, minOf(p.bounds.width * (if (studio) 0.31f else 0.29f), h * 0.18f))
        val headline = env.text.resolve(scene.headlineKey, input.locale)
        val brand = p.text(MotionSceneStyle.BRAND.uppercase(), p.bounds.top + h * 0.07f,
            46f, 30f, FontWeight.Bold, p.accent, 1, spacing = 6f)
        val top = maxOf(brand + p.px(16f), p.bounds.top + h * (if (studio) 0.535f else 0.49f))
        val headlineTop = reportingYear?.let { year ->
            p.text(year.toString(), top, 180f, 90f, FontWeight.ExtraBold, p.accent, 1,
                floor = p.bounds.top + h * 0.67f)
        }?.plus(p.px(16f)) ?: top
        if (headline != null) p.text(headline, headlineTop, 134f, 56f, FontWeight.ExtraBold,
            androidx.compose.ui.graphics.Color.White, 4,
            left = p.bounds.left + inset, width = p.bounds.width - 2f * inset,
            floor = p.bounds.bottom - p.px(56f))
        p.rule(p.bounds.bottom - p.px(30f))
    }
}
