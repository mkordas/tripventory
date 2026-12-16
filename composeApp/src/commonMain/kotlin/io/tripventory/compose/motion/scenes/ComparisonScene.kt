package io.tripventory.compose.motion.scenes

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.text.font.FontWeight
import io.tripventory.compose.motion.CollectorMotion
import io.tripventory.compose.motion.MotionCapability
import io.tripventory.compose.motion.MotionFrameInput
import io.tripventory.compose.motion.MotionSceneContribution
import io.tripventory.compose.motion.MotionSceneKind
import io.tripventory.shared.domain.motion.MotionFact
import io.tripventory.shared.domain.motion.MotionFactValue
import io.tripventory.shared.domain.motion.MotionScene

internal enum class ComparisonEligibility { COMPARABLE, INCOMPARABLE, MISSING }

internal class ComparisonSide(val fact: MotionFact?, val start: Int, val duration: Int)

internal class ComparisonPlan(
    val left: ComparisonSide,
    val right: ComparisonSide,
    val eligibility: ComparisonEligibility,
    val equalityAllowed: Boolean,
) {
    fun permille(side: ComparisonSide, localFrame: Int, sceneFrames: Int, reduced: Boolean): Int =
        ComparisonPlanner.permille(localFrame, side.start, side.duration, sceneFrames, reduced)

    fun showTie(leftPermille: Int, rightPermille: Int): Boolean {
        if (!equalityAllowed || eligibility != ComparisonEligibility.COMPARABLE) return false
        if (leftPermille < 1000 || rightPermille < 1000) return false
        val a = ComparisonPlanner.amount(left.fact) ?: return false
        val b = ComparisonPlanner.amount(right.fact) ?: return false
        return a == b
    }
}

/** Pure comparison rules: unknown is never zero, a tie only when the method allows it and both sides are known and like-for-like. */
internal object ComparisonPlanner {
    const val EQUALITY_METHOD = "motion.compare.equality"
    const val TIE_KEY = "motion.compare.tie"
    const val MIN_FRAMES = 60
    const val MAX_FRAMES = 300

    fun unit(fact: MotionFact): String? = when (val v = fact.value) {
        is MotionFactValue.Count -> "count"
        is MotionFactValue.Measure -> v.unit
        MotionFactValue.Unknown, MotionFactValue.Present -> null
    }

    fun amount(fact: MotionFact?): Long? = when (val v = fact?.value) {
        is MotionFactValue.Count -> v.n
        is MotionFactValue.Measure -> v.amount
        else -> null
    }

    fun permille(localFrame: Int, start: Int, duration: Int, sceneFrames: Int, reduced: Boolean): Int {
        if (reduced) return 1000
        val s = start.coerceIn(0, (sceneFrames - 1).coerceAtLeast(0))
        val d = if (duration > 0) duration else (sceneFrames * 3 / 5).coerceAtLeast(1)
        return when {
            localFrame <= s -> 0
            localFrame >= s + d -> 1000
            else -> ((localFrame - s) * 1000) / d
        }
    }

    fun plan(
        left: MotionFact?,
        right: MotionFact?,
        methodKey: String,
        leftStart: Int,
        leftDuration: Int,
        rightStart: Int,
        rightDuration: Int,
    ): ComparisonPlan {
        val eligibility = when {
            left == null || right == null -> ComparisonEligibility.MISSING
            unit(left) == null || unit(right) == null -> ComparisonEligibility.MISSING
            unit(left) != unit(right) || left.methodKey != right.methodKey -> ComparisonEligibility.INCOMPARABLE
            else -> ComparisonEligibility.COMPARABLE
        }
        return ComparisonPlan(
            ComparisonSide(left, leftStart, leftDuration),
            ComparisonSide(right, rightStart, rightDuration),
            eligibility,
            equalityAllowed = methodKey == EQUALITY_METHOD && eligibility == ComparisonEligibility.COMPARABLE,
        )
    }
}

/**
 * Two equally prominent values on a shared timeline, each driven from its own start and duration. No winner is
 * inferred from missing or unlike data; a tie label appears only when the approved method allows equality.
 */
internal class ComparisonScene(private val env: MotionSceneEnvironment) : MotionSceneContribution {
    override val kind = MotionSceneKind.COMPARISON
    override val capabilities: Set<MotionCapability> = MotionSceneRegistry.basicCapabilities

    override fun reject(scene: MotionScene): String? {
        if (scene !is MotionScene.Comparison) return MotionSceneIssue.NOT_A_BASIC_SCENE.message
        val refs = scene.factRefs.distinct().size
        return when {
            scene.frames < ComparisonPlanner.MIN_FRAMES -> MotionSceneIssue.TOO_SHORT.message
            scene.frames > ComparisonPlanner.MAX_FRAMES -> MotionSceneIssue.TOO_LONG.message
            refs != 2 -> "needs exactly two facts"
            scene.leftStart < 0 || scene.rightStart < 0 -> "route start is negative"
            scene.leftDuration < 0 || scene.rightDuration < 0 -> "route duration is negative"
            else -> null
        }
    }

    override fun draw(scope: DrawScope, input: MotionFrameInput) {
        val scene = input.scene as MotionScene.Comparison
        val p = MotionScenePainter(scope, env, input)
        p.background()
        val leftFact = input.facts.getOrNull(0)
        val rightFact = input.facts.getOrNull(1)
        val plan = ComparisonPlanner.plan(
            leftFact, rightFact, scene.methodKey, scene.leftStart, scene.leftDuration, scene.rightStart, scene.rightDuration,
        )
        val reduced = input.motion == CollectorMotion.REDUCED
        val lp = plan.permille(plan.left, input.localFrame, scene.frames, reduced)
        val rp = plan.permille(plan.right, input.localFrame, scene.frames, reduced)
        val headline = scene.headlineKey?.let { env.text.resolve(it, input.locale) }
        var y = p.bounds.top
        if (headline != null) y = p.text(headline, y, 44f, 24f, FontWeight.Bold, p.muted(), 2, p.progress)
        y += p.px(16f)
        val stacked = p.bounds.width / p.bounds.height < 0.7f
        val gap = p.px(24f)
        val creditH = p.px(72f)
        val bodyBottom = p.bounds.bottom - creditH
        if (stacked) {
            val h = ((bodyBottom - y) - gap) / 2f
            card(scope, p, input, plan.left, lp, Rect(p.bounds.left, y, p.bounds.right, y + h))
            card(scope, p, input, plan.right, rp, Rect(p.bounds.left, y + h + gap, p.bounds.right, bodyBottom))
        } else {
            val mid = p.bounds.left + (p.bounds.width - gap) / 2f
            card(scope, p, input, plan.left, lp, Rect(p.bounds.left, y, mid, bodyBottom))
            card(scope, p, input, plan.right, rp, Rect(mid + gap, y, p.bounds.right, bodyBottom))
        }
        val method = env.text.resolve(scene.methodKey, input.locale)
        val tie = env.text.resolve(ComparisonPlanner.TIE_KEY, input.locale).takeIf { plan.showTie(lp, rp) }
        val credit = listOfNotNull(method, tie).joinToString(" · ")
        if (credit.isNotEmpty()) {
            p.text(credit, p.bounds.bottom - creditH + p.px(8f), 28f, 16f, FontWeight.Medium, p.muted(), 2, p.progress)
        }
    }

    private fun card(scope: DrawScope, p: MotionScenePainter, input: MotionFrameInput, side: ComparisonSide, permille: Int, rect: Rect) {
        val radius = p.px(20f)
        val reveal = (permille / 1000f).coerceIn(0f, 1f).let { if (it == 0f && side.fact != null) 0.35f else it.coerceAtLeast(0.35f) }
        with(scope) {
            drawRoundRect(
                Color.White.copy(alpha = 0.08f * input.opacityPermille / 1000f),
                Offset(rect.left, rect.top), Size(rect.width, rect.height), CornerRadius(radius, radius),
            )
        }
        val pad = p.px(16f)
        val fact = side.fact
        val shown = if (fact == null) MotionSceneStyle.UNKNOWN else MotionNumberFormat.display(fact, input.locale, permille)
        var y = rect.top + pad
        y = p.text(shown, y, 88f, 36f, FontWeight.ExtraBold, Color.White, 1, reveal, left = rect.left + pad, width = rect.width - pad * 2, floor = rect.bottom)
        val label = fact?.label ?: fact?.labelKey?.let { env.text.resolve(it, input.locale) }
        if (label != null) {
            p.text(label, y + p.px(8f), 32f, 18f, FontWeight.Medium, p.accent, 2, reveal, left = rect.left + pad, width = rect.width - pad * 2, floor = rect.bottom)
        }
        val unit = fact?.let { ComparisonPlanner.unit(it) }?.takeIf { it != "count" }
        if (unit != null && fact.value !is MotionFactValue.Unknown) {
            p.text(unit, rect.bottom - p.px(40f), 22f, 14f, FontWeight.Bold, p.muted(), 1, reveal, left = rect.left + pad, width = rect.width - pad * 2, floor = rect.bottom)
        }
    }
}
