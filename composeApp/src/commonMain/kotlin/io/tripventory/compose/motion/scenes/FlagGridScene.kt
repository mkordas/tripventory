package io.tripventory.compose.motion.scenes

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.text.font.FontWeight
import io.tripventory.compose.CUSTOM_FLAGS
import io.tripventory.compose.countryFlagArtworkKey
import io.tripventory.compose.drawCustomFlag
import io.tripventory.compose.motion.CollectorMotion
import io.tripventory.compose.motion.MotionCapability
import io.tripventory.compose.motion.MotionFrameInput
import io.tripventory.compose.motion.MotionSceneContribution
import io.tripventory.compose.motion.MotionSceneKind
import io.tripventory.shared.domain.motion.MotionFact
import io.tripventory.shared.domain.motion.MotionLimits
import io.tripventory.shared.domain.motion.MotionScene

/** Assembler-supplied flag artwork for one fact id. This scene never fetches flags or invents a territory. */
internal class MotionFlagMeta(
    val mapKey: String? = null,
    val flagAssetKey: String? = null,
    val flagEmoji: String? = null,
    /** When true the artwork is identifying and must be dropped; the localized name key remains. */
    val redacted: Boolean = false,
    val name: String? = null,
)

internal fun interface MotionFlagMetaSource {
    fun meta(factId: String): MotionFlagMeta?

    companion object { val None = MotionFlagMetaSource { null } }
}

internal class FlagTile(
    val fact: MotionFact,
    val name: String?,
    val customKey: String?,
    val emoji: String?,
    val showFlag: Boolean,
)

internal object FlagGridPlanner {
    const val MIN_FRAMES = MotionLimits.FLAG_GRID_MIN_FRAMES
    const val MAX_FRAMES = MotionLimits.FLAG_GRID_MAX_FRAMES
    const val STAGGER = 80

    fun columns(n: Int): Int = when {
        n <= 1 -> 1
        n <= 4 -> 2
        n <= 6 -> 2
        n <= 9 -> 3
        else -> 4
    }

    fun plan(facts: List<MotionFact>, metaSource: MotionFlagMetaSource, nameOf: (MotionFact) -> String?): List<FlagTile> =
        facts.take(MotionLimits.MAX_FLAG_GRID).map { fact ->
            val meta = metaSource.meta(fact.id)
            val redacted = meta?.redacted == true
            val key = countryFlagArtworkKey(meta?.mapKey, meta?.flagAssetKey)
            val custom = key?.takeIf { it in CUSTOM_FLAGS }
            val emoji = meta?.flagEmoji?.takeIf { custom == null }
            FlagTile(
                fact = fact,
                name = if (redacted) nameOf(fact) else meta?.name ?: nameOf(fact),
                customKey = custom.takeUnless { redacted },
                emoji = emoji.takeUnless { redacted },
                showFlag = !redacted && (custom != null || !emoji.isNullOrEmpty()),
            )
        }
}

/**
 * Bounded staggered flag grid (1–12). Missing artwork falls back to the localized name; redacted names never
 * keep identifying flag geometry. Source/credit stays in the safe area.
 */
internal class FlagGridScene(
    private val env: MotionSceneEnvironment,
    private val flags: MotionFlagMetaSource = MotionFlagMetaSource.None,
) : MotionSceneContribution {
    override val kind = MotionSceneKind.FLAG_GRID
    override val capabilities: Set<MotionCapability> = MotionSceneRegistry.basicCapabilities

    override fun reject(scene: MotionScene): String? {
        if (scene !is MotionScene.FlagGrid) return MotionSceneIssue.NOT_A_BASIC_SCENE.message
        val refs = scene.factRefs.distinct().size
        return when {
            scene.frames < FlagGridPlanner.MIN_FRAMES -> MotionSceneIssue.TOO_SHORT.message
            scene.frames > FlagGridPlanner.MAX_FRAMES -> MotionSceneIssue.TOO_LONG.message
            refs < 1 || refs > MotionLimits.MAX_FLAG_GRID -> "needs 1 to ${MotionLimits.MAX_FLAG_GRID} facts"
            else -> null
        }
    }

    override fun draw(scope: DrawScope, input: MotionFrameInput) {
        val scene = input.scene as MotionScene.FlagGrid
        val p = MotionScenePainter(scope, env, input)
        p.background()
        val tiles = FlagGridPlanner.plan(input.facts, flags) { fact ->
            fact.label ?: fact.labelKey?.let { env.text.resolve(it, input.locale) }
        }
        if (tiles.isEmpty()) return
        val credit = scene.creditKey?.let { env.text.resolve(it, input.locale) }
        val creditH = if (credit != null) p.px(110f) else 0f
        val grid = Rect(p.bounds.left, p.bounds.top, p.bounds.right, p.bounds.bottom - creditH)
        val n = tiles.size
        val cols = FlagGridPlanner.columns(n)
        val rows = (n + cols - 1) / cols
        val gap = p.px(12f)
        val tileW = (grid.width - gap * (cols - 1)) / cols
        val tileH = (grid.height - gap * (rows - 1)) / rows
        // Reserve two lines of readable country text before allocating artwork.
        val flagH = minOf(tileW * 0.62f, (tileH - p.px(160f)).coerceAtLeast(p.px(32f)), tileH * 0.62f)
        val flagW = minOf(tileW, flagH / 0.62f)
        val animate = input.motion != CollectorMotion.REDUCED
        val alpha = input.opacityPermille / 1000f
        tiles.forEachIndexed { i, tile ->
            val col = i % cols
            val row = i / cols
            val reveal = if (!animate) 1f else {
                val t = ((p.revealPermille - i * FlagGridPlanner.STAGGER) * 1000f / (1000 - (n - 1).coerceAtLeast(0) * FlagGridPlanner.STAGGER)).coerceIn(0f, 1000f)
                t / 1000f
            }
            val cellLeft = grid.left + col * (tileW + gap)
            val cellTop = grid.top + row * (tileH + gap)
            val cell = Rect(cellLeft, cellTop, cellLeft + tileW, cellTop + tileH)
            val flagLeft = cellLeft + (tileW - flagW) / 2f
            val flagRect = Rect(flagLeft, cellTop, flagLeft + flagW, cellTop + flagH)
            drawTile(scope, p, tile, flagRect, cell, reveal, alpha)
        }
        if (credit != null) {
            p.text(credit, p.bounds.bottom - creditH + p.px(8f), 48f, 38f, FontWeight.Medium, p.muted(), 2, if (animate) p.progress else 1f)
        }
    }

    private fun drawTile(
        scope: DrawScope, p: MotionScenePainter, tile: FlagTile, flagRect: Rect, cell: Rect, reveal: Float, alpha: Float,
    ) {
        val radius = p.px(8f)
        with(scope) {
            drawRoundRect(
                Color.White.copy(alpha = 0.1f * alpha * reveal),
                Offset(flagRect.left, flagRect.top), Size(flagRect.width, flagRect.height), CornerRadius(radius, radius),
            )
        }
        val fade = (reveal * alpha).coerceIn(0f, 1f)
        if (tile.showFlag && tile.customKey != null && flagRect.width > 2f && flagRect.height > 2f && fade > 0f) {
            with(scope) {
                inset(flagRect.left, flagRect.top, size.width - flagRect.right, size.height - flagRect.bottom) {
                    if (fade >= 0.999f) drawCustomFlag(tile.customKey) else drawIntoCanvas { canvas ->
                        canvas.saveLayer(Rect(0f, 0f, size.width, size.height), Paint().apply { this.alpha = fade })
                        drawCustomFlag(tile.customKey)
                        canvas.restore()
                    }
                }
            }
        } else if (tile.showFlag && tile.emoji != null) {
            p.text(
                tile.emoji, flagRect.top + flagRect.height * 0.12f, p.design(flagRect.height * 0.55f), 18f, FontWeight.Medium, Color.White, 1, reveal,
                left = flagRect.left, width = flagRect.width, floor = flagRect.bottom,
            )
        }
        val name = tile.name
        if (name != null) {
            p.text(
                name, flagRect.bottom + p.px(10f), 68f, 56f, FontWeight.Medium, p.muted(), 2, reveal,
                left = cell.left, width = cell.width, floor = cell.bottom,
            )
        }
    }
}
