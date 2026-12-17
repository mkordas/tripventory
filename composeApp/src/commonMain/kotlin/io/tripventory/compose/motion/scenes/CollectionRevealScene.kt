package io.tripventory.compose.motion.scenes

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.font.FontWeight
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.compose.motion.CollectorMotion
import io.tripventory.compose.motion.MotionCapability
import io.tripventory.compose.motion.MotionFrameInput
import io.tripventory.compose.motion.MotionSceneContribution
import io.tripventory.compose.motion.MotionSceneKind
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.domain.motion.MotionFact
import io.tripventory.shared.domain.motion.MotionFactKind
import io.tripventory.shared.domain.motion.MotionFactPrecision
import io.tripventory.shared.domain.motion.MotionFactScopeKind
import io.tripventory.shared.domain.motion.MotionFactValue
import io.tripventory.shared.domain.motion.MotionScene

/**
 * Already-resolved presentation facts for one fact id, supplied by the assembler (TV-511) from existing rarity, emblem and
 * achievement state. This scene decides nothing about rarity, achievements or revocation: it only draws what it is told.
 */
internal class MotionRevealMeta(
    val tier: RarityTier? = null,
    val category: CollectibleCategory? = null,
    /** Historic/vaulted status. Drawn as a dashed track and a separate caption, independent of [tier]. */
    val vaulted: Boolean = false,
    /** A verified record shows the fact was earned inside its scope period (year); without it no "earned" claim is made. */
    val earnedEvidence: Boolean = false,
    /** A revoked achievement is skipped entirely. */
    val revoked: Boolean = false,
    /** Local catalogue family title, not a user-provided identity. */
    val title: String? = null,
)

internal fun interface MotionRevealMetaSource {
    fun meta(factId: String): MotionRevealMeta?

    companion object { val None = MotionRevealMetaSource { null } }
}

internal enum class RevealState { PROGRESS, COMPLETE, EARNED, RECORD }

internal class RevealItem(
    val fact: MotionFact, val state: RevealState, val tier: RarityTier?, val category: CollectibleCategory?, val vaulted: Boolean, val fraction: Float,
) {
    /** Only confirmed completions and evidenced earnings celebrate. */
    val celebrates: Boolean get() = state == RevealState.COMPLETE || state == RevealState.EARNED
}

/** Pure mapping from facts and presentation metadata to what may truthfully be shown. */
internal object RevealPlanner {
    const val MAX_ITEMS = 3

    fun plan(facts: List<MotionFact>, metaSource: MotionRevealMetaSource): List<RevealItem> = facts.mapNotNull { f ->
        val meta = metaSource.meta(f.id)
        if (meta?.revoked == true || f.value is MotionFactValue.Unknown) return@mapNotNull null
        val v = f.value
        val exact = f.precision == MotionFactPrecision.EXACT
        val n = (v as? MotionFactValue.Count)?.n
        val total = (v as? MotionFactValue.Count)?.of?.takeIf { it > 0 }
        if (n != null && total != null && n > total) return@mapNotNull null // inconsistent figures are not shown
        val isSet = f.kind == MotionFactKind.SET_PROGRESS && n != null && total != null
        val complete = exact && isSet && n == total
        val state = when {
            isSet && !complete -> RevealState.PROGRESS
            complete || (f.kind == MotionFactKind.MEMBERSHIP && v is MotionFactValue.Present && exact) ->
                if (meta?.earnedEvidence == true && f.scope.kind == MotionFactScopeKind.YEAR) RevealState.EARNED else RevealState.COMPLETE
            else -> RevealState.RECORD
        }
        val fraction = when {
            isSet && n != null && total != null -> (n.toFloat() / total).coerceIn(0f, 1f)
            state == RevealState.COMPLETE || state == RevealState.EARNED -> 1f
            else -> 0f
        }
        RevealItem(f, state, meta?.tier, meta?.category, meta?.vaulted == true, fraction)
    }
}

/**
 * Collection progress, completion and trophy reveal: up to [RevealPlanner.MAX_ITEMS] rows of badge, name, value and an
 * honest caption. Unknown and revoked items are skipped; items without presentation metadata draw in a neutral colour.
 */
internal class CollectionRevealScene(
    private val env: MotionSceneEnvironment,
    private val metaSource: MotionRevealMetaSource = MotionRevealMetaSource.None,
) : MotionSceneContribution {
    override val kind = MotionSceneKind.COLLECTION_REVEAL
    override val capabilities: Set<MotionCapability> = MotionSceneRegistry.basicCapabilities + MotionCapability.PARTICLES

    override fun reject(scene: MotionScene): String? {
        if (scene !is MotionScene.CollectionReveal) return MotionSceneIssue.NOT_A_BASIC_SCENE.message
        val refs = scene.factRefs.distinct().size
        return when {
            scene.frames < MIN_FRAMES -> MotionSceneIssue.TOO_SHORT.message
            scene.frames > MAX_FRAMES -> MotionSceneIssue.TOO_LONG.message
            refs < 1 || refs > RevealPlanner.MAX_ITEMS -> "needs 1 to ${RevealPlanner.MAX_ITEMS} facts"
            else -> null
        }
    }

    /** Completion line first, then the separate vaulted line; either may be absent. */
    private fun captions(item: RevealItem, locale: String): List<String> = listOfNotNull(
        when (item.state) {
            RevealState.EARNED -> "motion.reveal.earned"
            RevealState.COMPLETE -> "motion.reveal.complete"
            else -> null
        },
        "motion.reveal.vaulted".takeIf { item.vaulted },
    ).mapNotNull { env.text.resolve(it, locale) }

    override fun draw(scope: DrawScope, input: MotionFrameInput) {
        val scene = input.scene as MotionScene.CollectionReveal
        val p = MotionScenePainter(scope, env, input)
        p.background()
        val items = RevealPlanner.plan(input.facts, metaSource)
        if (items.isEmpty()) return
        // The enlarged badges' radial glows and celebration particles extend beyond their
        // nominal radius. Constrain the complete foreground, not just the text or emblem.
        scope.clipRect(p.bounds.left, p.bounds.top, p.bounds.right, p.bounds.bottom) {
            p.passportFrame()
            p.brand()
            val contentTop = p.bounds.top + p.bounds.height * 0.12f
            val gap = p.px(18f)
            val rowH = (p.bounds.bottom - contentTop - p.px(18f) - gap * (items.size - 1)) / items.size
            val unit = rowH / p.px(1f)
            val radius = minOf(rowH * 0.24f, p.bounds.width * 0.18f)
            val stagger = 150
            val alpha = input.opacityPermille / 1000f
            val animate = input.motion != CollectorMotion.REDUCED
            items.forEachIndexed { i, item ->
                val reveal = if (!animate) 1f else ((p.revealPermille - i * stagger) * 1000f / (1000 - (items.size - 1) * stagger)).coerceIn(0f, 1000f) / 1000f
                val top = contentTop + (rowH + gap) * i
                val bottom = top + rowH
                val rect = androidx.compose.ui.geometry.Rect(p.bounds.left, top, p.bounds.right, bottom)
                // Editorial spacing and a fine divider instead of a dashboard-style card.
                if (i > 0) p.rule(top - gap / 2f, 0.90f)
                val pad = p.px(28f)
                val center = Offset(rect.left + pad + radius, rect.center.y)
                // A collection seal is decorative; never depict incomplete progress as a trophy.
                if (item.fact.methodKey == "motion.method.currentWorldSet" && !item.celebrates && !item.vaulted) {
                    p.travelArt(MotionTravelArt.GLOBE, center, radius, 0.65f + reveal * 0.35f)
                } else {
                    AchievementRevealScene.drawBadge(scope, item, center, radius, reveal, alpha, input.sceneSeed, i, scene.particles, animate)
                }
                val left = center.x + radius + pad
                val width = rect.right - pad - left
                val name = metaSource.meta(item.fact.id)?.title ?: item.fact.label ?: item.fact.labelKey?.let { env.text.resolve(it, input.locale) }
                var y = top + rowH * 0.10f
                if (name != null) y = p.text(name, y, (unit * 0.14f).coerceIn(48f, 76f), 32f, FontWeight.Bold,
                    p.accent, 2, left = left, width = width, align = androidx.compose.ui.text.style.TextAlign.Start, floor = top + rowH * 0.45f)
                if (item.fact.value !is MotionFactValue.Present) {
                    val shown = MotionNumberFormat.display(item.fact, input.locale, 1000)
                    y = p.text(shown, y + p.px(6f), (unit * 0.27f).coerceIn(64f, 154f), 36f, FontWeight.ExtraBold,
                        Color.White, 1, left = left, width = width, align = androidx.compose.ui.text.style.TextAlign.Start, floor = bottom - pad)
                }
                captions(item, input.locale).forEach {
                    y = p.text(it, y, (unit * 0.10f).coerceIn(36f, 48f), 28f, FontWeight.Bold,
                        AchievementRevealScene.accentOf(item.tier), 2, left = left, width = width,
                        align = androidx.compose.ui.text.style.TextAlign.Start, floor = bottom - pad)
                }
            }
        }
    }

    companion object {
        const val MIN_FRAMES = 60
        const val MAX_FRAMES = 300
    }
}
