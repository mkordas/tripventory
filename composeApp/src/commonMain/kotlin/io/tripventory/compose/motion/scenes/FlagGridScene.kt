package io.tripventory.compose.motion.scenes

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.drawscope.Stroke
import io.tripventory.compose.map.WorldMapRing
import io.tripventory.compose.motion.map.MotionWorldPreviewPaths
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
    /** Local Wrapped uses country stamps rather than platform-dependent flag emoji. */
    private val stampAtlas: (() -> List<WorldMapRing>)? = null,
) : MotionSceneContribution {
    private var preparedAtlas: List<WorldMapRing>? = null
    private var stampPaths: MotionWorldPreviewPaths? = null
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
        if (stampAtlas != null) {
            drawStamps(scope, p, input, tiles, stampAtlas.invoke())
            return
        }
        val credit = scene.creditKey?.let { env.text.resolve(it, input.locale) }
        val headingBottom = if (credit != null) p.text(credit, p.bounds.top, 76f, 38f,
            FontWeight.Bold, p.accent, 2, floor = p.bounds.top + p.bounds.height * 0.24f) else p.bounds.top
        val grid = Rect(p.bounds.left, headingBottom + p.px(22f), p.bounds.right, p.bounds.bottom)
        val n = tiles.size
        val cols = FlagGridPlanner.columns(n)
        val rows = (n + cols - 1) / cols
        val gap = p.px(20f)
        val tileW = (grid.width - gap * (cols - 1)) / cols
        val tileH = minOf((grid.height - gap * (rows - 1)) / rows, tileW * if (n == 1) 1.0f else 1.15f)
        val gridTop = grid.top + (grid.height - tileH * rows - gap * (rows - 1)) / 2f
        val flagH = minOf(tileW * 0.52f, tileH * 0.57f)
        val flagW = minOf(tileW * 0.86f, flagH / 0.62f)
        val animate = input.motion != CollectorMotion.REDUCED
        val alpha = input.opacityPermille / 1000f
        tiles.forEachIndexed { i, tile ->
            val col = i % cols
            val row = i / cols
            val reveal = if (!animate) 1f else {
                val t = ((p.revealPermille - i * FlagGridPlanner.STAGGER) * 1000f / (1000 - (n - 1).coerceAtLeast(0) * FlagGridPlanner.STAGGER)).coerceIn(0f, 1000f)
                t / 1000f
            }
            val rowCount = minOf(cols, n - row * cols)
            val cellLeft = grid.left + (grid.width - rowCount * tileW - (rowCount - 1) * gap) / 2f + col * (tileW + gap)
            val cellTop = gridTop + row * (tileH + gap)
            val cell = Rect(cellLeft, cellTop, cellLeft + tileW, cellTop + tileH)
            val flagLeft = cellLeft + (tileW - flagW) / 2f
            val flagTop = cellTop + tileH * 0.10f
            val flagRect = Rect(flagLeft, flagTop, flagLeft + flagW, flagTop + flagH)
            drawTile(scope, p, tile, flagRect, cell, reveal, alpha)
        }
     }

    private fun drawStamps(
        scope: DrawScope, p: MotionScenePainter, input: MotionFrameInput, tiles: List<FlagTile>, atlas: List<WorldMapRing>,
    ) {
        if (preparedAtlas !== atlas) {
            preparedAtlas = atlas
            stampPaths = MotionWorldPreviewPaths.build(atlas, Size(1080f, 548f))
        }
        p.passportFrame()
        p.brand()
        val h = p.bounds.height
        val heading = env.text.resolve("motion.geo.stamps", input.locale)
        val top = if (heading != null) p.text(heading, p.bounds.top + h * 0.105f, 76f, 36f,
            FontWeight.Bold, p.accent, 2, floor = p.bounds.top + h * 0.21f) else p.bounds.top
        val grid = Rect(p.bounds.left + p.px(24f), top + p.px(16f), p.bounds.right - p.px(24f), p.bounds.bottom - p.px(24f))
        val n = tiles.size
        val columns = FlagGridPlanner.columns(n)
        val rows = (n + columns - 1) / columns
        val gap = p.px(22f)
        val w = (grid.width - (columns - 1) * gap) / columns
        val rowH = minOf((grid.height - (rows - 1) * gap) / rows, w * 1.16f)
        val start = grid.center.y - (rows * rowH + (rows - 1) * gap) / 2f
        val alpha = input.opacityPermille / 1000f
        tiles.forEachIndexed { index, tile ->
            val row = index / columns
            val count = minOf(columns, n - row * columns)
            val left = grid.center.x - (count * w + (count - 1) * gap) / 2f + index % columns * (w + gap)
            val y = start + row * (rowH + gap)
            val cell = Rect(left, y, left + w, y + rowH)
            val center = Offset(cell.center.x, cell.top + rowH * 0.38f)
            val radius = minOf(w * 0.39f, rowH * 0.30f)
            val reveal = if (input.motion == CollectorMotion.REDUCED) 1f else
                ((p.revealPermille - index * FlagGridPlanner.STAGGER).toFloat() /
                    (1000 - (n - 1) * FlagGridPlanner.STAGGER)).coerceIn(0f, 1f)
            val key = flags.meta(tile.fact.id)?.takeUnless { it.redacted }?.mapKey
            val hasArt = key != null && stampPaths?.hasStamp(key) == true
            if (hasArt) with(scope) {
                drawCircle(p.accent.copy(alpha = alpha * 0.07f), radius, center)
                drawCircle(p.accent.copy(alpha = alpha * 0.75f), radius, center, style = Stroke(p.px(5f),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(p.px(14f), p.px(5f)))))
                drawCircle(p.accent.copy(alpha = alpha * 0.40f), radius * 0.88f, center, style = Stroke(p.px(2f)))
                // Stable engraved ink marks around the edge, never a fake date or passport number.
                repeat(24) { mark ->
                    val theta = mark * 2f * kotlin.math.PI.toFloat() / 24f
                    val direction = Offset(kotlin.math.cos(theta), kotlin.math.sin(theta))
                    drawLine(p.accent.copy(alpha = alpha * 0.32f), center + direction * (radius * 0.78f),
                        center + direction * (radius * 0.84f), p.px(2f))
                }
                if (key != null) {
                    val art = radius * 0.66f
                    stampPaths?.drawStamp(this, key, Rect(center.x - art, center.y - art, center.x + art, center.y + art),
                        p.accent.copy(alpha = alpha * (0.50f + reveal * 0.50f)))
                }
                drawLine(p.accent.copy(alpha = alpha * 0.7f), Offset(center.x - radius * 0.42f, center.y + radius * 0.73f),
                    Offset(center.x + radius * 0.42f, center.y + radius * 0.73f), p.px(3f))
            }
            tile.name?.let { name ->
                p.text(name, cell.top + rowH * if (hasArt) 0.72f else 0.30f, if (n == 1) 118f else 60f, 24f,
                    FontWeight.ExtraBold, Color.White, 2, left = cell.left + p.px(12f),
                    width = cell.width - p.px(24f), floor = cell.bottom)
            }
        }
    }

    private fun drawTile(
        scope: DrawScope, p: MotionScenePainter, tile: FlagTile, flagRect: Rect, cell: Rect, reveal: Float, alpha: Float,
    ) {
        p.panel(cell, emphasis = true)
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
                tile.emoji, flagRect.top, p.design(flagRect.height * 0.83f), 18f, FontWeight.Medium, Color.White, 1, reveal,
                left = flagRect.left, width = flagRect.width, floor = flagRect.bottom,
            )
        }
        val name = tile.name
        if (name != null) {
            p.text(
                name, flagRect.bottom + p.px(8f), if (cell.width > p.bounds.width * 0.7f) 96f else 62f, 26f,
                FontWeight.Bold, Color.White, 2, reveal,
                left = cell.left + p.px(8f), width = cell.width - p.px(16f), floor = cell.bottom - p.px(8f),
            )
        }
    }
}
