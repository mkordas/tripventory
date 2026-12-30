package io.tripventory.compose.art

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorNode
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.graphics.vector.toPath
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.tripventory.compose.accent
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.compose.icons.CollectibleEmblems
import io.tripventory.shared.art.PlaceArtAccentHue
import io.tripventory.shared.art.PlaceArtCommand
import io.tripventory.shared.art.PlaceArtDrawing
import io.tripventory.shared.art.PlaceArtFillRule
import io.tripventory.shared.art.PlaceArtLayerId
import io.tripventory.shared.art.PlaceArtLineCap
import io.tripventory.shared.art.PlaceArtLineJoin
import io.tripventory.shared.art.PlaceArtShape
import io.tripventory.shared.art.PlaceArtSvgSubset
import io.tripventory.shared.art.PlaceArtToken
import io.tripventory.shared.domain.RarityTier

/** Pinned LOD breakpoints (`EXPLORE_ARCHITECTURE.md#renderer`): <= 28 dp, 29-72 dp, > 72 dp. */
enum class ArtLod {
    GLYPH,
    ICON,
    PLATE;

    companion object {
        fun forSize(size: Dp): ArtLod = when {
            size <= 28.dp -> GLYPH
            size <= 72.dp -> ICON
            else -> PLATE
        }

        fun forSizePx(sizePx: Int, density: Float = 1f): ArtLod {
            val dp = sizePx / density.coerceAtLeast(0.5f)
            return when {
                dp <= 28f -> GLYPH
                dp <= 72f -> ICON
                else -> PLATE
            }
        }
    }
}

/** Pinned ink states (`EXPLORE_ARCHITECTURE.md#renderer`). */
enum class InkState {
    GHOST,
    WANT,
    INKED,
    GO_AGAIN
}

/** Optional dated postmark stamp rendered outside the artwork. */
data class Postmark(
    val label: String,
    val dateLabel: String? = null
)

/** Theme-resolved token colours for [PlaceArt]. */
internal data class PlaceArtPalette(
    val ink: Color,
    val shade: Color,
    val mid: Color,
    val light: Color,
    val paper: Color,
    val accent1: Color,
    val accent2: Color,
    val foliage: Color,
    val brick: Color,
    val pencil: Color,
    val ribbon: Color,
    val ribbonBorder: Color,
    val postmark: Color,
    val placeholderFrame: Color
) {
    fun resolve(token: PlaceArtToken): Color = when (token) {
        PlaceArtToken.INK -> ink
        PlaceArtToken.SHADE -> shade
        PlaceArtToken.MID -> mid
        PlaceArtToken.LIGHT -> light
        PlaceArtToken.PAPER -> paper
        PlaceArtToken.ACCENT_1 -> accent1
        PlaceArtToken.ACCENT_2 -> accent2
        PlaceArtToken.FOLIAGE -> foliage
        PlaceArtToken.BRICK -> brick
    }

    companion object {
        fun forTheme(darkTheme: Boolean, accent1: PlaceArtAccentHue, accent2: PlaceArtAccentHue): PlaceArtPalette =
            if (darkTheme) {
                PlaceArtPalette(
                    ink = Color(0xFFF0EDE6),
                    shade = Color(0xFFB8C0CC),
                    mid = Color(0xFF7B8796),
                    light = Color(0xFF3E4856),
                    paper = Color(0xFF1C2128),
                    accent1 = Color(accent1.darkArgb),
                    accent2 = Color(accent2.darkArgb),
                    foliage = Color(0xFF78985C),
                    brick = Color(0xFF94503F),
                    pencil = Color(0xFF9AA4B2),
                    ribbon = Color(0xFFF59E0B),
                    ribbonBorder = Color(0xFF1C2128),
                    postmark = Color(0xFFFB7185),
                    placeholderFrame = Color(0xFF6B7686)
                )
            } else {
                PlaceArtPalette(
                    ink = Color(0xFF1F242B),
                    shade = Color(0xFF4B5563),
                    mid = Color(0xFF8A94A3),
                    light = Color(0xFFD5DCE4),
                    paper = Color(0xFFF7F4EC),
                    accent1 = Color(accent1.lightArgb),
                    accent2 = Color(accent2.lightArgb),
                    foliage = Color(0xFF587743),
                    brick = Color(0xFF783F30),
                    pencil = Color(0xFF6B7280),
                    ribbon = Color(0xFFD97706),
                    ribbonBorder = Color(0xFFF7F4EC),
                    postmark = Color(0xFF9F1239),
                    placeholderFrame = Color(0xFF94A3B8)
                )
            }
    }
}

/**
 * Shared signature-art composable (`EXPLORE_ARCHITECTURE.md#renderer`).
 * Renders the canonical miniature at [ArtLod] derived from [size], in one of the four [InkState]s,
 * with optional [rarity] frame, [postmark], and stroke-by-stroke [progress] ink-in.
 * Falls back to the TV-207 [CollectibleCategory] emblem in a quiet, rounded category tile when art is missing.
 */
@Composable
fun PlaceArt(
    artKey: String?,
    category: CollectibleCategory?,
    state: InkState,
    size: Dp,
    rarity: RarityTier? = null,
    postmark: Postmark? = null,
    progress: Float = 1f,
    modifier: Modifier = Modifier,
    darkTheme: Boolean = true,
    reducedMotion: Boolean = false,
    contentDescription: String? = null,
    readyTestTag: String? = null,
    plateBackground: Boolean = true,
    onArtReady: ((Boolean) -> Unit)? = null,
    missingArt: (@Composable () -> Unit)? = null,
    showMissingArt: Boolean = true,
) {
    val store = LocalPlaceArtStore.current
    var drawing by remember(store, artKey) { mutableStateOf(store.getSyncOrNull(artKey)) }
    LaunchedEffect(store, artKey) {
        if (drawing == null && !artKey.isNullOrBlank()) {
            drawing = store.get(artKey)
        }
    }
    if (onArtReady != null) {
        val readyCallback by androidx.compose.runtime.rememberUpdatedState(onArtReady)
        LaunchedEffect(drawing, artKey) { readyCallback(drawing != null) }
    }
    val lod = ArtLod.forSize(size)
    val effectiveProgress = if (reducedMotion) 1f else progress.coerceIn(0f, 1f)
    val semanticsModifier = if (contentDescription != null) {
        modifier.semantics { this.contentDescription = contentDescription }
    } else {
        modifier
    }

    if (drawing == null && missingArt != null) {
        Box(modifier = semanticsModifier, contentAlignment = Alignment.Center) { missingArt() }
        return
    }
    if (drawing == null && !showMissingArt) return

    val readyModifier = if (drawing != null && readyTestTag != null) {
        semanticsModifier.testTag("$readyTestTag-${state.name.lowercase()}")
    } else semanticsModifier
    Canvas(modifier = readyModifier.size(size)) {
        drawPlaceArt(
            drawing = drawing,
            category = category,
            state = state,
            lod = lod,
            darkTheme = darkTheme,
            rarity = rarity,
            postmark = postmark,
            progress = effectiveProgress,
            plateBackground = plateBackground,
        )
    }
}

/**
 * Single shared DrawScope renderer backing [PlaceArt], [PlaceArtRasterizer], Studio and Motion.
 */
internal fun DrawScope.drawPlaceArt(
    drawing: PlaceArtDrawing?,
    category: CollectibleCategory?,
    state: InkState,
    lod: ArtLod,
    darkTheme: Boolean,
    rarity: RarityTier? = null,
    postmark: Postmark? = null,
    progress: Float = 1f,
    plateBackground: Boolean = true,
    mapOutline: Boolean = false,
) {
    val clampedProgress = progress.coerceIn(0f, 1f)
    val palette = PlaceArtPalette.forTheme(
        darkTheme = darkTheme,
        accent1 = drawing?.accent1 ?: PlaceArtAccentHue.TERRACOTTA,
        accent2 = drawing?.accent2 ?: PlaceArtAccentHue.COBALT
    )
    val side = size.minDimension
    if (side <= 0f) return
    val originX = (size.width - side) / 2f
    val originY = (size.height - side) / 2f

    // 1. Plate/card backdrop surface (outside artwork).
    if (lod == ArtLod.PLATE && plateBackground) {
        val corner = side * 0.10f
        val bgAlpha = if (state == InkState.GHOST || state == InkState.WANT) 0.55f else 0.55f + 0.45f * clampedProgress
        drawRoundRect(
            color = palette.paper.copy(alpha = bgAlpha),
            topLeft = Offset(originX, originY),
            size = Size(side, side),
            cornerRadius = CornerRadius(corner, corner)
        )
    }

    // 2. Artwork or missing-art placeholder inside the inset artwork box.
    val inset = when (lod) {
        ArtLod.GLYPH -> side * 0.04f
        ArtLod.ICON -> side * 0.07f
        ArtLod.PLATE -> side * 0.09f
    }
    val artSide = (side - inset * 2f).coerceAtLeast(1f)
    val scale = artSide / PlaceArtSvgSubset.VIEWBOX_SIZE

    if (drawing != null) {
        withTransform({
            translate(left = originX + inset, top = originY + inset)
            scale(scaleX = scale, scaleY = scale, pivot = Offset.Zero)
        }) {
            if (mapOutline) drawMapOutline(drawing, state)
            drawPlaceArtLayers(drawing, state, lod, palette, clampedProgress)
        }
    } else {
        drawMissingArtPlaceholder(
            category = category ?: CollectibleCategory.LANDMARK,
            state = state,
            lod = lod,
            palette = palette,
            rarity = rarity,
            originX = originX + inset,
            originY = originY + inset,
            artSide = artSide
        )
    }

    // 3. Outside-artwork overlays: rarity frame, bookmark ribbon (WANT / GO_AGAIN), and postmark.
    if (rarity != null) {
        drawRarityFrame(rarity, lod, originX, originY, side)
    }
    if (state == InkState.WANT || state == InkState.GO_AGAIN) {
        drawWantRibbon(palette, lod, originX, originY, side)
    }
    if (postmark != null && (state == InkState.INKED || state == InkState.GO_AGAIN)) {
        drawPostmarkStamp(palette, lod, originX, originY, side)
    }
}

// Paint once into the cached marker bitmap, in the same 96-unit coordinates as the SVG.
// The dark outside edge separates pale stone and snow from both land and ocean.
private fun DrawScope.drawMapOutline(drawing: PlaceArtDrawing, state: InkState) {
    val shapes = drawing.layers.filter { it.id != PlaceArtLayerId.BACKDROP }
        .flatMap { it.shapes }.map { it.toComposePath() to (it.strokeWidth?.units ?: 0f) }
    fun contour(color: Color, width: Float) {
        for ((path, stroke) in shapes) {
            drawPath(path, color, style = Stroke(width + stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
    val edge = when (state) {
        InkState.INKED, InkState.GO_AGAIN -> Color(0xFFD1FBE8)
        InkState.WANT -> Color(0xFFFFD488)
        InkState.GHOST -> Color(0xFFD6DFEC)
    }
    contour(Color(0xFF0B1C2F), 10f)
    contour(edge, 5f)
}

private fun DrawScope.drawPlaceArtLayers(
    drawing: PlaceArtDrawing,
    state: InkState,
    lod: ArtLod,
    palette: PlaceArtPalette,
    progress: Float
) {
    val isGhost = state == InkState.GHOST || state == InkState.WANT
    val visibleLayerIds = when (lod) {
        ArtLod.GLYPH -> listOf(PlaceArtLayerId.SUBJECT, PlaceArtLayerId.ACCENT)
        ArtLod.ICON -> listOf(PlaceArtLayerId.SUBJECT, PlaceArtLayerId.DETAIL, PlaceArtLayerId.ACCENT)
        ArtLod.PLATE -> listOf(PlaceArtLayerId.BACKDROP, PlaceArtLayerId.SUBJECT, PlaceArtLayerId.DETAIL, PlaceArtLayerId.ACCENT)
    }

    val activeShapes = buildList {
        for (id in visibleLayerIds) {
            drawing.layer(id)?.shapes?.forEach { add(it) }
        }
    }
    if (activeShapes.isEmpty()) return

    // Unvisited art preserves the same geometry and detail in a muted pencil palette.
    // The full-colour inked state and the existing bookmark remain distinct.
    fun artColor(token: PlaceArtToken, ghost: Boolean = isGhost): Color {
        val color = palette.resolve(token)
        if (!ghost) return color
        val grey = color.red * 0.2126f + color.green * 0.7152f + color.blue * 0.0722f
        return Color(
            red = grey * 0.80f + palette.paper.red * 0.20f,
            green = grey * 0.80f + palette.paper.green * 0.20f,
            blue = grey * 0.80f + palette.paper.blue * 0.20f
        )
    }

    // Start ink-in at exactly the muted artwork; fade its underlay as coloured
    // strokes and fills are applied. No sudden switch back to an outline.
    if (!isGhost && progress < 1f) {
        val alpha = 1f - progress
        for (shape in activeShapes) {
            val path = shape.toComposePath()
            shape.fill?.let { token ->
                drawPath(path, artColor(token, ghost = true).copy(alpha = alpha))
            }
            val strokeWidth = shape.strokeWidth
            shape.stroke?.let { token ->
                if (strokeWidth != null) {
                    drawPath(path, artColor(token, ghost = true).copy(alpha = alpha), style = Stroke(
                        width = strokeWidth.units, cap = shape.lineCap.toCompose(), join = shape.lineJoin.toCompose(),
                    ))
                }
            }
        }
    }

    val total = activeShapes.size
    for ((index, shape) in activeShapes.withIndex()) {
        val shapeStart = index.toFloat() / total
        val shapeEnd = (index + 1).toFloat() / total
        val localProgress = when {
            isGhost || progress >= 1f -> 1f
            progress <= shapeStart -> 0f
            progress >= shapeEnd -> 1f
            else -> (progress - shapeStart) / (shapeEnd - shapeStart)
        }
        if (localProgress <= 0f) continue

        val path = shape.toComposePath()
        val fillToken = shape.fill
        val strokeToken = shape.stroke
        val strokeWidth = shape.strokeWidth
        if (fillToken != null) {
            val fillColor = artColor(fillToken)
            val fillAlpha = if (localProgress >= 1f) 1f else ((localProgress - 0.35f) / 0.65f).coerceIn(0f, 1f)
            if (fillAlpha > 0f) {
                drawPath(path = path, color = fillColor.copy(alpha = fillColor.alpha * fillAlpha))
            }
        }
        if (strokeToken != null && strokeWidth != null) {
            val strokeColor = artColor(strokeToken)
            val strokeStyle = Stroke(
                width = strokeWidth.units,
                cap = shape.lineCap.toCompose(),
                join = shape.lineJoin.toCompose()
            )
            if (localProgress >= 1f) {
                drawPath(path = path, color = strokeColor, style = strokeStyle)
            } else {
                drawPartialStroke(path, localProgress, strokeColor, strokeStyle)
            }
        } else if (fillToken != null && localProgress < 1f) {
            // Outline trace while a fill-only shape inks in.
            val outlineColor = palette.resolve(fillToken)
            val outlineStyle = Stroke(width = 1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            drawPartialStroke(path, localProgress, outlineColor, outlineStyle)
        }
    }
}

private fun DrawScope.drawPartialStroke(path: Path, fraction: Float, color: Color, stroke: Stroke) {
    val measure = PathMeasure()
    measure.setPath(path, forceClosed = false)
    val len = measure.length
    if (len <= 0f) return
    val segment = Path()
    if (measure.getSegment(0f, len * fraction.coerceIn(0f, 1f), segment, startWithMoveTo = true)) {
        drawPath(path = segment, color = color, style = stroke)
    }
}

private fun DrawScope.drawMissingArtPlaceholder(
    category: CollectibleCategory,
    state: InkState,
    lod: ArtLod,
    palette: PlaceArtPalette,
    rarity: RarityTier?,
    originX: Float,
    originY: Float,
    artSide: Float
) {
    val corner = artSide * 0.20f
    drawRoundRect(
        color = palette.placeholderFrame.copy(alpha = 0.12f),
        topLeft = Offset(originX, originY),
        size = Size(artSide, artSide),
        cornerRadius = CornerRadius(corner, corner),
    )
    if (rarity == null && lod != ArtLod.GLYPH) {
        drawRoundRect(
            color = palette.placeholderFrame.copy(alpha = 0.24f),
            topLeft = Offset(originX, originY),
            size = Size(artSide, artSide),
            cornerRadius = CornerRadius(corner, corner),
            style = Stroke(width = (artSide * 0.018f).coerceIn(0.8f, 1.4f)),
        )
    }

    val vector: ImageVector = CollectibleEmblems.of(category)
    val emblemSide = artSide * if (lod == ArtLod.GLYPH) 0.76f else 0.68f
    val emblemOffset = (artSide - emblemSide) / 2f
    val tint = when (state) {
        InkState.GHOST, InkState.WANT -> palette.pencil.copy(alpha = 0.90f)
        InkState.INKED, InkState.GO_AGAIN -> rarity?.accent() ?: palette.shade
    }
    val sx = emblemSide / vector.viewportWidth
    val sy = emblemSide / vector.viewportHeight
    withTransform({
        translate(left = originX + emblemOffset, top = originY + emblemOffset)
        scale(scaleX = sx, scaleY = sy, pivot = Offset.Zero)
    }) {
        drawVectorGroup(vector.root, tint)
    }
}

private fun DrawScope.drawVectorGroup(group: VectorGroup, tint: Color) {
    for (i in 0 until group.size) {
        when (val node: VectorNode = group[i]) {
            is VectorPath -> {
                val path = node.pathData.toPath().apply { fillType = node.pathFillType }
                drawPath(path = path, color = tint)
            }
            is VectorGroup -> drawVectorGroup(node, tint)
        }
    }
}

private fun DrawScope.drawRarityFrame(
    rarity: RarityTier,
    lod: ArtLod,
    originX: Float,
    originY: Float,
    side: Float
) {
    val strokeWidth = when (lod) {
        ArtLod.GLYPH -> (side * 0.065f).coerceIn(1.2f, 2.5f)
        ArtLod.ICON -> (side * 0.045f).coerceIn(1.5f, 3.2f)
        ArtLod.PLATE -> (side * 0.030f).coerceIn(2.0f, 4.5f)
    }
    val half = strokeWidth / 2f
    val corner = side * 0.10f
    drawRoundRect(
        color = rarity.accent(),
        topLeft = Offset(originX + half, originY + half),
        size = Size(side - strokeWidth, side - strokeWidth),
        cornerRadius = CornerRadius(corner, corner),
        style = Stroke(width = strokeWidth)
    )
}

private fun DrawScope.drawWantRibbon(
    palette: PlaceArtPalette,
    lod: ArtLod,
    originX: Float,
    originY: Float,
    side: Float
) {
    val w = side * when (lod) {
        ArtLod.GLYPH -> 0.24f
        ArtLod.ICON -> 0.20f
        ArtLod.PLATE -> 0.16f
    }
    val h = w * 1.35f
    val right = originX + side - side * 0.08f
    val left = right - w
    val top = originY + side * 0.02f
    val notchY = top + h * 0.74f
    val path = Path().apply {
        moveTo(left, top)
        lineTo(right, top)
        lineTo(right, top + h)
        lineTo(left + w / 2f, notchY)
        lineTo(left, top + h)
        close()
    }
    drawPath(path = path, color = palette.ribbon)
    drawPath(
        path = path,
        color = palette.ribbonBorder,
        style = Stroke(width = (side * 0.018f).coerceIn(0.8f, 2f), join = StrokeJoin.Round)
    )
}

private fun DrawScope.drawPostmarkStamp(
    palette: PlaceArtPalette,
    lod: ArtLod,
    originX: Float,
    originY: Float,
    side: Float
) {
    if (lod == ArtLod.GLYPH) return
    val radius = side * if (lod == ArtLod.PLATE) 0.15f else 0.13f
    val center = Offset(originX + side - radius * 1.15f, originY + side - radius * 1.15f)
    val ringStroke = (radius * 0.13f).coerceIn(1f, 2.5f)
    val stampColor = palette.postmark.copy(alpha = 0.82f)
    drawCircle(color = stampColor, radius = radius, center = center, style = Stroke(width = ringStroke))
    drawCircle(color = stampColor, radius = radius * 0.72f, center = center, style = Stroke(width = ringStroke * 0.7f))
    // Three short cancellation lines across the stamp centre.
    val waveSpan = radius * 0.56f
    val spacing = radius * 0.24f
    for (dy in listOf(-spacing, 0f, spacing)) {
        drawLine(
            color = stampColor,
            start = Offset(center.x - waveSpan, center.y + dy),
            end = Offset(center.x + waveSpan, center.y + dy),
            strokeWidth = ringStroke * 0.75f,
            cap = StrokeCap.Round
        )
    }
}

internal fun PlaceArtShape.toComposePath(): Path = Path().apply {
    fillType = when (fillRule) {
        PlaceArtFillRule.NON_ZERO -> PathFillType.NonZero
        PlaceArtFillRule.EVEN_ODD -> PathFillType.EvenOdd
    }
    for (cmd in commands) {
        when (cmd) {
            is PlaceArtCommand.MoveTo -> moveTo(cmd.x, cmd.y)
            is PlaceArtCommand.LineTo -> lineTo(cmd.x, cmd.y)
            is PlaceArtCommand.QuadTo -> quadraticTo(cmd.cx, cmd.cy, cmd.x, cmd.y)
            is PlaceArtCommand.CubicTo -> cubicTo(cmd.c1x, cmd.c1y, cmd.c2x, cmd.c2y, cmd.x, cmd.y)
            PlaceArtCommand.Close -> close()
        }
    }
}

private fun PlaceArtLineCap.toCompose(): StrokeCap = when (this) {
    PlaceArtLineCap.ROUND -> StrokeCap.Round
    PlaceArtLineCap.BUTT -> StrokeCap.Butt
    PlaceArtLineCap.SQUARE -> StrokeCap.Square
}

private fun PlaceArtLineJoin.toCompose(): StrokeJoin = when (this) {
    PlaceArtLineJoin.ROUND -> StrokeJoin.Round
    PlaceArtLineJoin.MITER -> StrokeJoin.Miter
    PlaceArtLineJoin.BEVEL -> StrokeJoin.Bevel
}
