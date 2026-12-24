package io.tripventory.compose.explore

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.motion.rememberMotionAppLifecycle
import io.tripventory.shared.api.SightScore
import io.tripventory.shared.api.SightScoreDimension
import kotlin.math.sqrt

/** Restore the original five data-visualization accents, calibrated for either theme. */
@Composable
internal fun scoreAxisAccents(): List<Color> {
    val onSurface = MaterialTheme.colorScheme.onSurface
    val contrast = if (MaterialTheme.colorScheme.surface.luminance() > 0.5f) 0.40f else 0.08f
    return remember(onSurface, contrast) {
        listOf(
            Color(0xFFE5B65F), Color(0xFFB29BE5), Color(0xFF82AFDD), Color(0xFFDE91B6), Color(0xFF75C9AF),
        ).map { lerp(it, onSurface, contrast) }
    }
}

/** Below this radius facets turn to noise and gestures have no room, so the flat chart is used instead. */
private val MIN_SCULPTED_RADIUS = 36.dp

internal fun RadarViewport.supportsSculpture(density: Density): Boolean =
    radius >= with(density) { MIN_SCULPTED_RADIUS.toPx() }

/**
 * Five-axis score radar. Axes follow the order of the adjacent labelled rows, clockwise from the top.
 *
 * Drag turns it, pinch or Ctrl/Cmd + wheel magnifies it and a double tap restores the resting pose, all
 * inside the same bounds. The rows next to the chart carry the accessible names and exact values.
 */
@Composable
internal fun ScoreRadar(
    score: SightScore,
    accents: List<Color>,
    modifier: Modifier,
    height: Dp,
    camera: RadarCamera = remember(score) { RadarCamera() },
    allowSculpture: Boolean = true,
    gestureHint: String? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val measurer = rememberTextMeasurer()
    val axisStyle = MaterialTheme.typography.labelSmall.copy(color = scheme.onSurface, fontWeight = FontWeight.Bold)
    val density = LocalDensity.current
    val labels = remember(measurer, axisStyle, density) {
        SightScoreDimension.entries.map { measurer.measure((it.ordinal + 1).toString(), axisStyle) }
    }
    val labelRadius = remember(labels, density) {
        labels.maxOf { maxOf(it.size.width, it.size.height) } / 2f + with(density) { 4.dp.toPx() }
    }
    val values = remember(score) {
        FloatArray(SightScoreDimension.entries.size) { score.criterion(SightScoreDimension.entries[it]) / 1000f }
    }
    val brand = scheme.primary
    val ink = scheme.onSurface
    val gridInk = scheme.onSurfaceVariant
    val ground = scheme.surfaceContainerLowest
    var measured by remember { mutableStateOf(IntSize.Zero) }
    val interactive = remember(allowSculpture, measured, labelRadius, density.density) {
        allowSculpture && RadarViewport(
            measured.width.toFloat(), measured.height.toFloat(), labelRadius, density.density,
        ).supportsSculpture(density)
    }
    val interaction = if (interactive) {
        val foreground = rememberMotionAppLifecycle()
        val keyboard = remember { FocusRequester() }
        val title = LocalUiStrings.current.text(UiTextWorld.SIGHT_SCORE_TITLE)
        val description = if (gestureHint == null) title else "$title. $gestureHint"
        Modifier.semantics { contentDescription = description }
            .scoreRadarGestures(camera, labelRadius, foreground, keyboard)
            .focusRequester(keyboard)
            .onFocusChanged { camera.focused = it.isFocused }
            .focusable()
    } else Modifier
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(
            Modifier.fillMaxWidth().height(height).testTag("sight-score-radar")
                .then(if (allowSculpture) Modifier.onSizeChanged { measured = it } else Modifier)
                .then(interaction)
                // An ordinary layer (no offscreen buffer): camera frames re-record this chart only.
                // The flat fallback needs neither a layer nor camera-related invalidation.
                .then(if (interactive) Modifier.graphicsLayer() else Modifier)
                .drawWithCache {
                    val viewport = RadarViewport(size.width, size.height, labelRadius, this.density)
                    if (allowSculpture && viewport.supportsSculpture(this)) {
                        val painter = RadarPainter(values, viewport, this, accents, labels, brand, ink, gridInk, ground)
                        val focusStroke = Stroke(1.dp.toPx())
                        val focusInset = 2.dp.toPx()
                        val focusRadius = 12.dp.toPx()
                        onDrawBehind {
                            painter.draw(this, camera)
                            if (camera.focused) drawRoundRect(
                                brand.copy(alpha = 0.8f),
                                topLeft = Offset(focusInset, focusInset),
                                size = Size(size.width - 2 * focusInset, size.height - 2 * focusInset),
                                cornerRadius = CornerRadius(focusRadius), style = focusStroke,
                            )
                        }
                    } else {
                        onDrawBehind { drawFlatRadar(values, accents, labels, brand, ink, gridInk) }
                    }
                },
        )
        if (interactive && gestureHint != null) {
            Text(
                gestureHint,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp).testTag("sight-score-radar-hint"),
                style = MaterialTheme.typography.labelSmall,
                color = scheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** Cached, data- and theme-dependent drawing state of one chart size. [draw] reuses all of it for every pose. */
private class RadarPainter(
    values: FloatArray,
    private val viewport: RadarViewport,
    density: Density,
    private val accents: List<Color>,
    private val labels: List<TextLayoutResult>,
    brand: Color,
    private val ink: Color,
    gridInk: Color,
    ground: Color,
) {
    private val mesh = RadarMesh(values)
    private val path = Path()
    private val dp = density.density
    private val center = Offset(viewport.centerX, viewport.centerY)

    private val gridLine = gridInk.copy(alpha = 0.26f)
    private val gridThroughGlass = ink.copy(alpha = 0.10f)
    private val gridHalf = gridInk.copy(alpha = 0.42f)
    private val rimLine = gridInk.copy(alpha = 0.62f)
    private val rimSide = lerp(ground, brand, 0.42f).copy(alpha = 0.85f)
    private val rimSideLit = lerp(ground, brand, 0.75f).copy(alpha = 0.95f)
    private val shadowInk = ground.copy(alpha = 0.50f)
    private val hairline = 0.8f * dp
    private val rimStroke = Stroke(1.4f * dp, join = StrokeJoin.Round)
    private val tableShade = lerpChannels(ground, brand, 0.55f, 1f)
    private val tableLight = lerpChannels(brand, ink, 0.50f, 1f)
    private val tableEdge = ink.copy(alpha = 0.46f)
    private val ridgeInk = lerp(brand, ink, 0.75f)
    private val labelStroke = Stroke(0.8f * dp)
    private val plate = Brush.radialGradient(
        listOf(brand.copy(alpha = 0.05f), brand.copy(alpha = 0.17f)), center, viewport.radius,
    )

    /** One fixed reflection in screen space. The brush keeps its shader because it never depends on the pose. */
    private val sheen = Brush.radialGradient(
        listOf(ink.copy(alpha = 0.26f), ink.copy(alpha = 0.05f), Color.Transparent),
        center + Offset(-0.38f, -0.52f) * viewport.radius,
        viewport.radius * 1.15f,
    )

    // Facet colors in full light and in shade: the axis accent, cooled towards the brand in the shadows.
    private val body = Array(accents.size) { lerpChannels(accents[it], brand, 0.06f, 1f) }
    private val deep = Array(accents.size) { lerpChannels(ground, lerpChannels(accents[it], brand, 0.30f, 1f), 0.42f, 1f) }
    private val labelFill = accents.map { it.copy(alpha = 0.19f) }
    private val labelRing = accents.map { it.copy(alpha = 0.65f) }
    private val beadCore = accents.map { lerp(it, ink, 0.80f) }
    private val beadHalo = accents.map { it.copy(alpha = 0.22f) }

    /** Outline colors between neighbouring axes, precomputed so a gradient edge needs no shader. */
    private val outline = Array(accents.size * EDGE_STEPS) {
        val axis = it / EDGE_STEPS
        val along = (it % EDGE_STEPS + 0.5f) / EDGE_STEPS
        lerp(lerp(accents[axis], accents[(axis + 1) % accents.size], along), ink, 0.18f)
    }

    private var originX = 0f
    private var originY = 0f
    private var scale = 1f

    private fun sx(point: Int) = originX + mesh.x[point] * scale
    private fun sy(point: Int) = originY + mesh.y[point] * scale
    private fun at(point: Int) = Offset(sx(point), sy(point))

    private fun loop(first: Int, count: Int) {
        path.rewind()
        path.moveTo(sx(first), sy(first))
        for (i in 1 until count) path.lineTo(sx(first + i), sy(first + i))
        path.close()
    }

    /**
     * A closed hairline as plain butt-capped lines. Skia batches those as quads; stroked paths and round
     * caps take its path renderer, which costs several times more on every frame that shows the chart.
     */
    private fun DrawScope.wire(first: Int, count: Int, color: Color) {
        for (i in 0 until count) drawLine(color, at(first + i), at(first + (i + 1) % count), hairline)
    }

    private fun face(a: Int, b: Int, c: Int, d: Int) {
        path.rewind()
        path.moveTo(sx(a), sy(a))
        path.lineTo(sx(b), sy(b))
        path.lineTo(sx(c), sy(c))
        path.lineTo(sx(d), sy(d))
        path.close()
    }

    fun draw(scope: DrawScope, camera: RadarCamera) {
        mesh.project(camera.yaw, camera.pitch)
        scale = viewport.scale(mesh, camera.zoom)
        originX = viewport.originX(mesh, scale)
        originY = viewport.originY(mesh, scale)
        scope.drawGrid()
        scope.drawCrystal()
        scope.drawOverlay()
    }

    private fun DrawScope.drawGrid() {
        val axes = mesh.axes
        for (i in 0 until axes) {
            if (!mesh.rimVisible(i)) continue
            val next = (i + 1) % axes
            face(mesh.rim + i, mesh.rim + next, mesh.rimBase + next, mesh.rimBase + i)
            drawPath(path, lerpChannels(rimSide, rimSideLit, mesh.diffuse[mesh.rimFace + i], rimSide.alpha))
        }
        loop(mesh.rim, axes)
        drawPath(path, plate)
        drawPath(path, rimLine, style = rimStroke)
        drawScale(gridLine)
        wire(mesh.rings + HALF_RING * axes, axes, gridHalf)
    }

    private fun DrawScope.drawScale(color: Color) {
        val axes = mesh.axes
        for (ring in 0 until RadarMesh.INNER_RINGS) if (ring != HALF_RING) wire(mesh.rings + ring * axes, axes, color)
        for (i in 0 until axes) drawLine(color, Offset(originX, originY), at(mesh.rim + i), hairline)
    }

    private fun DrawScope.drawCrystal() {
        val sectors = mesh.sectors
        loop(mesh.shadow, mesh.axes)
        drawPath(path, shadowInk)
        for (slot in 0 until sectors) {
            val k = mesh.order[slot]
            val next = (k + 1) % sectors
            val axis = (next / 2) % mesh.axes
            if (mesh.bevelVisible(k)) {
                face(mesh.girdle + k, mesh.girdle + next, mesh.shoulder + next, mesh.shoulder + k)
                drawPath(path, lit(axis, k, BEVEL_ALPHA))
            }
            if (mesh.crownVisible(k)) {
                face(mesh.shoulder + k, mesh.shoulder + next, mesh.table + next, mesh.table + k)
                drawPath(path, lit(axis, sectors + k, CROWN_ALPHA))
            }
        }
        loop(mesh.table, sectors)
        drawPath(path, lerpChannels(tableShade, tableLight, mesh.specular[mesh.tableFace], TABLE_ALPHA))
        wire(mesh.table, sectors, tableEdge)
        loop(mesh.girdle, sectors)
        drawPath(path, sheen)
        // The scale stays readable through the glass.
        drawScale(gridThroughGlass)
        // Fine edge light. Ridges over the spokes are brighter than the seams between two axes.
        for (k in 0 until sectors) {
            val next = (k + 1) % sectors
            val glint = 0.16f + 0.60f * mesh.specular[sectors + k]
            if (mesh.crownVisible(k)) {
                drawLine(ridgeInk.copy(alpha = glint), at(mesh.shoulder + k), at(mesh.shoulder + next), 0.9f * dp)
                if (k % 2 == 0) {
                    drawLine(ridgeInk.copy(alpha = 0.34f), at(mesh.shoulder + k), at(mesh.table + k), 0.9f * dp)
                    drawLine(ridgeInk.copy(alpha = 0.34f), at(mesh.girdle + k), at(mesh.shoulder + k), 0.9f * dp)
                }
            }
        }
    }

    private fun DrawScope.drawOverlay() {
        val axes = mesh.axes
        // The exact profile, always complete and on top.
        for (i in 0 until axes) {
            val a = mesh.girdle + i * 2
            val b = mesh.girdle + (i * 2 + 2) % mesh.sectors
            val fromX = sx(a)
            val fromY = sy(a)
            val stepX = (sx(b) - fromX) / EDGE_STEPS
            val stepY = (sy(b) - fromY) / EDGE_STEPS
            for (s in 0 until EDGE_STEPS) {
                drawLine(
                    outline[i * EDGE_STEPS + s],
                    Offset(fromX + stepX * s, fromY + stepY * s),
                    Offset(fromX + stepX * (s + 1.08f), fromY + stepY * (s + 1.08f)),
                    1.8f * dp,
                )
            }
        }
        for (i in 0 until axes) {
            val point = at(mesh.girdle + i * 2)
            drawCircle(beadHalo[i], RADAR_VERTEX_HALO_DP * dp, point)
            drawCircle(accents[i], 4.2f * dp, point)
            drawCircle(beadCore[i], 1.9f * dp, Offset(point.x - 0.8f * dp, point.y - 0.8f * dp))
        }
        for (i in 0 until axes) {
            val anchor = labelAnchor(viewport, i, sx(mesh.rim + i), sy(mesh.rim + i), originX, originY, size.width, size.height)
            val label = labels[i]
            drawCircle(labelFill[i], viewport.labelRadius, anchor)
            drawCircle(labelRing[i], viewport.labelRadius, anchor, style = labelStroke)
            drawText(label, topLeft = Offset(anchor.x - label.size.width / 2f, anchor.y - label.size.height / 2f))
        }
    }

    private fun lit(axis: Int, face: Int, alpha: Float): Color {
        // Stretch the narrow range of a shallow crystal so facets separate without extra height.
        val shade = ((mesh.diffuse[face] - 0.18f) * 1.35f).coerceIn(0f, 1f)
        val base = lerpChannels(deep[axis], body[axis], shade, alpha)
        return lerpChannels(base, ink, mesh.specular[face] * 0.42f, alpha + (1f - alpha) * mesh.specular[face] * 0.5f)
    }

    private companion object {
        const val EDGE_STEPS = 6
        const val HALF_RING = 1
        const val BEVEL_ALPHA = 0.88f
        const val CROWN_ALPHA = 0.76f
        const val TABLE_ALPHA = 0.50f
    }
}

/** Plain sRGB mix for per-frame shading; the framework `lerp` converts through Oklab. */
private fun lerpChannels(from: Color, to: Color, amount: Float, alpha: Float): Color = Color(
    red = from.red + (to.red - from.red) * amount,
    green = from.green + (to.green - from.green) * amount,
    blue = from.blue + (to.blue - from.blue) * amount,
    alpha = alpha,
)

/**
 * Screen-space position of an axis badge: outside its spoke, at a constant distance. When a magnified
 * spoke reaches the canvas edge the badge slides around the tip, so it neither leaves nor covers it.
 */
internal fun labelAnchor(
    viewport: RadarViewport,
    axis: Int,
    tipX: Float,
    tipY: Float,
    originX: Float,
    originY: Float,
    width: Float,
    height: Float,
): Offset {
    val dx = tipX - originX
    val dy = tipY - originY
    val length = sqrt(dx * dx + dy * dy).coerceAtLeast(0.001f)
    val reach = viewport.labelDistance
    val near = viewport.labelRadius + 1f
    val x = tipX + dx / length * reach
    val y = tipY + dy / length * reach
    if (y < near || y > height - near) {
        val edgeY = y.coerceIn(near, (height - near).coerceAtLeast(near))
        val slide = slideAlongEdge(reach, edgeY - tipY) * if (axis <= 2) 1f else -1f
        val outside = tipX + slide
        return Offset((if (outside in near..width - near) outside else tipX - slide)
            .coerceIn(near, (width - near).coerceAtLeast(near)), edgeY)
    }
    if (x < near || x > width - near) {
        val edgeX = x.coerceIn(near, (width - near).coerceAtLeast(near))
        val slide = slideAlongEdge(reach, edgeX - tipX) * if (dy <= 0f) -1f else 1f
        val outside = tipY + slide
        return Offset(edgeX, (if (outside in near..height - near) outside else tipY - slide)
            .coerceIn(near, (height - near).coerceAtLeast(near)))
    }
    return Offset(x, y)
}

/** The remaining leg of a right triangle: keeps the badge [reach] away from its tip along the canvas edge. */
private fun slideAlongEdge(reach: Float, offset: Float): Float =
    sqrt((reach * reach - offset * offset).coerceAtLeast(0f))

/** The original flat chart, kept as the lightweight fallback for very small or heavily scaled layouts. */
private fun DrawScope.drawFlatRadar(
    values: FloatArray,
    accents: List<Color>,
    labels: List<TextLayoutResult>,
    brand: Color,
    ink: Color,
    gridInk: Color,
) {
    val grid = gridInk.copy(alpha = 0.24f)
    val labelRadius = labels.maxOf { maxOf(it.size.width, it.size.height) } / 2f + 4.dp.toPx()
    val radius = (size.minDimension / 2f - labelRadius * 2f - 10.dp.toPx()).coerceAtLeast(1f)
    fun vertex(index: Int, ratio: Float): Offset {
        val theta = index * 2 * kotlin.math.PI / values.size
        return center + Offset(kotlin.math.sin(theta).toFloat(), -kotlin.math.cos(theta).toFloat()) * (radius * ratio)
    }
    fun polygon(scale: (Int) -> Float) = Path().apply {
        values.indices.forEach { index ->
            val pt = vertex(index, scale(index))
            if (index == 0) moveTo(pt.x, pt.y) else lineTo(pt.x, pt.y)
        }
        close()
    }

    // Quiet atmospheric field and a precise four-ring calibration grid.
    drawPath(polygon { 1f }, Brush.radialGradient(
        listOf(brand.copy(alpha = 0.04f), brand.copy(alpha = 0.12f)), center, radius,
    ))
    for (ring in 1..4) {
        drawPath(polygon { ring / 4f }, grid, style = Stroke(if (ring == 4) 1.4.dp.toPx() else 0.8.dp.toPx()))
    }
    values.indices.forEach { drawLine(grid, center, vertex(it, 1f), 0.8.dp.toPx()) }

    drawPath(polygon { values[it] }, Brush.radialGradient(
        listOf(brand.copy(alpha = 0.07f), brand.copy(alpha = 0.28f)), center, radius,
    ))
    // Facets and luminous edges retain the exact radii; no smoothing or score inflation.
    values.indices.forEach { index ->
        val next = (index + 1) % values.size
        val start = vertex(index, values[index])
        val end = vertex(next, values[next])
        val facet = Path().apply {
            moveTo(center.x, center.y)
            lineTo(start.x, start.y)
            lineTo(end.x, end.y)
            close()
        }
        drawPath(facet, Brush.radialGradient(
            listOf(Color.Transparent, accents[index].copy(alpha = 0.23f)), center, radius,
        ))
        if ((start - end).getDistance() > 0.5f) {
            val edge = Brush.linearGradient(listOf(accents[index], accents[next]), start, end)
            drawLine(brand.copy(alpha = 0.17f), start, end, 7.dp.toPx(), cap = StrokeCap.Round)
            drawLine(edge, start, end, 2.4.dp.toPx(), cap = StrokeCap.Round)
        }
    }
    values.forEachIndexed { index, value ->
        val point = vertex(index, value)
        val accent = accents[index]
        val glow = 11.dp.toPx()
        drawCircle(Brush.radialGradient(listOf(accent.copy(alpha = 0.50f), Color.Transparent), point, glow),
            radius = glow, center = point)
        drawCircle(accent, 4.8.dp.toPx(), point)
        drawCircle(lerp(accent, ink, 0.70f), 2.2.dp.toPx(), point)
    }
    labels.forEachIndexed { index, label ->
        val anchor = vertex(index, 1f + (labelRadius + 6.dp.toPx()) / radius)
        drawCircle(accents[index].copy(alpha = 0.19f), labelRadius, anchor)
        drawCircle(accents[index].copy(alpha = 0.65f), labelRadius, anchor, style = Stroke(0.8.dp.toPx()))
        drawText(label, topLeft = anchor - Offset(label.size.width / 2f, label.size.height / 2f))
    }
}
