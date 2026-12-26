package io.tripventory.compose.wrapped

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import io.tripventory.compose.globe.GlobePalette
import io.tripventory.shared.domain.wrapped.AtlasRing
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/** Stable star positions, in fractions of the viewport, so a paused frame stays still. */
private val stars = Random(351).let { random ->
    List(154) { Offset(random.nextFloat(), random.nextFloat()) }
}

internal fun DrawScope.drawWorldmarkSky(palette: GlobePalette, limb: Float, accent: Color) {
    val light = center - Offset(limb * 0.62f, limb * 0.76f)
    drawCircle(Brush.radialGradient(
        0f to Color.Transparent, 0.98f / 2.45f to Color.Transparent,
        1f / 2.45f to palette.oceanShelf.copy(alpha = 0.86f),
        0.48f to palette.oceanShelf.copy(alpha = 0.42f),
        0.68f to palette.brand.copy(alpha = 0.12f), 0.79f to Color.Transparent,
        center = center, radius = limb * 2.45f
    ), limb * 2.45f)
    stars.forEachIndexed { index, p ->
        val at = Offset(p.x * size.width, p.y * size.height)
        if ((at - center).getDistance() <= limb) return@forEachIndexed
        val strength = (index % 9 + 1) / 10f
        val tint = if (index % 5 == 0) accent else palette.star
        drawCircle(tint.copy(alpha = strength * 0.8f), (0.25f + strength * 0.65f).dp.toPx(), at)
        if (index % 23 == 0) {
            val ray = 3.dp.toPx()
            val glow = tint.copy(alpha = 0.52f)
            drawCircle(Brush.radialGradient(listOf(glow, Color.Transparent), at, ray * 2), ray * 2, at)
            drawLine(glow, at - Offset(ray, 0f), at + Offset(ray, 0f), 0.6.dp.toPx())
            drawLine(glow, at - Offset(0f, ray), at + Offset(0f, ray), 0.6.dp.toPx())
        }
    }
    drawCircle(Brush.linearGradient(listOf(palette.ink, palette.brand, palette.oceanDeep),
        light, center + Offset(limb, limb)), limb, style = Stroke(1.2.dp.toPx()))
    drawCircle(Brush.radialGradient(listOf(palette.ink.copy(alpha = 0.82f),
        palette.brand.copy(alpha = 0.28f), Color.Transparent), light, limb * 0.42f), limb * 0.42f, light)
}

/** The continuous rail and the progress inlay share a light source, but only the inlay is saturated. */
internal fun DrawScope.drawOrbit(
    ring: AtlasRing, radius: Float, band: Float, lift: Float, phase: Float, palette: GlobePalette
) {
    val ink = ring.domain.orbitColor()
    val light = lerp(ink, palette.ink, 0.72f)
    val dark = lerp(palette.space, ink, 0.58f)
    val width = band * (0.34f + lift * 0.22f)
    val topLeft = center - Offset(radius, radius)
    val box = Size(2 * radius, 2 * radius)
    val bezel = Brush.sweepGradient(
        0f to dark, 0.17f to ink, 0.34f to dark, 0.46f to palette.oceanDeep,
        0.62f to light, 0.73f to dark, 0.92f to ink, 1f to dark, center = center
    )
    drawCircle(palette.space, radius, center + Offset(0f, width * 0.26f), style = Stroke(width * 1.26f))
    drawCircle(bezel, radius, alpha = 0.70f + 0.25f * lift, style = Stroke(width * 1.16f))
    drawCircle(lerp(palette.space, ink, 0.15f), radius, style = Stroke(width * 0.86f))
    if (lift > 0f) {
        drawCircle(ink.copy(alpha = 0.10f * lift), radius, style = Stroke(width * 1.6f))
    }
    val sweep = ring.sweepDegrees
    if (sweep > 0f) {
        val metal = Brush.sweepGradient(
            0f to ink, 0.09f to light, 0.19f to ink, 0.30f to dark, 0.41f to ink,
            0.55f to light, 0.64f to ink, 0.76f to light, 0.90f to ink, 1f to ink, center = center
        )
        drawArc(ink.copy(alpha = 0.12f + lift * 0.12f), -90f, sweep, false, topLeft, box,
            style = Stroke(width * 1.7f, cap = StrokeCap.Round))
        drawArc(metal, -90f, sweep, false, topLeft, box, style = Stroke(width, cap = StrokeCap.Round))
        val rim = width * 0.36f
        drawArc(light.copy(alpha = 0.72f), -90f, sweep, false, topLeft - Offset(rim, rim),
            Size(box.width + 2 * rim, box.height + 2 * rim), style = Stroke(width * 0.12f))
    }
    if (ring.fraction != null) {
        val start = center - Offset(0f, radius)
        val tick = Offset(0f, band * 0.37f)
        drawLine(palette.space, start - tick, start + tick, 3.dp.toPx())
        drawLine(light, start - tick, start + tick, 1.dp.toPx())
    }
    if (sweep > 0f) {
        val angle = (sweep * PI / 180).toFloat()
        val end = center + Offset(radius * sin(angle), -radius * cos(angle))
        drawCircle(palette.space, width * 0.68f, end)
        drawCircle(ink, width * 0.46f, end)
        drawCircle(light, width * 0.22f, end)
    }
    if (lift <= 0f) return
    // A short taper follows the moving bead, separate from the fixed progress marker.
    val degrees = phase * (180 / PI).toFloat()
    for (i in 1..12) {
        val strength = i / 12f
        drawArc(palette.ink.copy(alpha = lift * strength * 0.76f), degrees - (13 - i) * 1.8f, 1.9f,
            false, topLeft, box, style = Stroke(width * strength * 0.52f))
    }
    val point = center + Offset(radius * cos(phase), radius * sin(phase))
    drawCircle(Brush.radialGradient(listOf(light, ink.copy(alpha = 0.48f), Color.Transparent),
        point, band * 1.22f), band * 1.22f, point, alpha = lift)
    drawCircle(palette.ink, band * 0.29f, point, alpha = lift)
    val ray = Offset(band * 0.86f, 0f)
    drawLine(palette.ink.copy(alpha = lift * 0.84f), point - ray, point + ray, 1.dp.toPx())
}
