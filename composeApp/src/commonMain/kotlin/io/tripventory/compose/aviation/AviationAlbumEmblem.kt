package io.tripventory.compose.aviation

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.shared.flight.AviationAlbumId
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Original geometric collector emblem for each Aviation Album; restrained dark palette with completion seal. */
@Composable
internal fun AviationAlbumEmblem(
    albumId: AviationAlbumId,
    completed: Boolean,
    modifier: Modifier = Modifier,
) {
    val accent = when {
        completed -> TripventorySemanticColors.achievement
        albumId.isLegacy -> TripventorySemanticColors.achievement.copy(alpha = 0.72f)
        albumId == AviationAlbumId.POLAR_RUNWAYS -> TripventorySemanticColors.polar
        albumId == AviationAlbumId.EXTREME_APPROACHES_STOL -> TripventorySemanticColors.challengingApproach
        albumId == AviationAlbumId.MEGA_HUBS_30 -> TripventorySemanticColors.hub
        else -> MaterialTheme.colorScheme.primary
    }
    val bg = accent.copy(alpha = if (completed) 0.18f else 0.11f)
    Box(modifier.clip(CircleShape).background(bg)) {
        Canvas(Modifier.fillMaxSize().padding(7.dp)) {
            val s = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            val c = Offset(size.width / 2f, size.height / 2f)
            val r = minOf(size.width, size.height) * 0.44f
            if (completed) {
                drawCircle(accent.copy(alpha = 0.5f), radius = r * 1.12f, center = c, style = Stroke(1.dp.toPx()))
            }
            when (albumId) {
                AviationAlbumId.AVIATION_ESSENTIALS -> drawCompassWing(c, r, accent, s)
                AviationAlbumId.DREAMLINER_FAMILY -> drawFan(c, r, accent, s)
                AviationAlbumId.A350_FAMILY -> drawSickle(c, r, accent, s)
                AviationAlbumId.MODERN_WIDEBODIES -> drawArcJet(c, r, accent, s)
                AviationAlbumId.AIRBUS_FAMILIES -> drawAirfoil(c, r, accent, s)
                AviationAlbumId.BOEING_FAMILIES -> drawChevronWing(c, r, accent, s)
                AviationAlbumId.REGIONAL_JETS -> drawTwinArc(c, r, accent, s)
                AviationAlbumId.TURBOPROPS -> drawPropeller(c, r, accent, s)
                AviationAlbumId.JUMBO_JETS -> drawCrownWing(c, r, accent, s)
                AviationAlbumId.AVIATION_LEGENDS -> drawHeritageWings(c, r, accent, s)
                AviationAlbumId.VAULTED_LEGENDS -> drawLaurelSeal(c, r, accent, s)
                AviationAlbumId.MEGA_HUBS_30 -> drawHubStar(c, r, accent, s)
                AviationAlbumId.EXTREME_APPROACHES_STOL -> drawApproachSlope(c, r, accent, s)
                AviationAlbumId.HIGH_ALTITUDE_AIRPORTS -> drawPeaks(c, r, accent, s)
                AviationAlbumId.POLAR_RUNWAYS -> drawPolarStar(c, r, accent, s)
                AviationAlbumId.AIRPORT_COMPLETION_PL -> drawRunway(c, r, accent, s)
                AviationAlbumId.AIRPORT_COMPLETION_NL -> drawEditionPin(c, r, accent, s)
            }
        }
    }
}

private fun DrawScope.drawCompassWing(c: Offset, r: Float, color: Color, s: Stroke) {
    drawCircle(color.copy(alpha = 0.35f), r, c, style = Stroke(1.dp.toPx()))
    val p = Path().apply {
        moveTo(c.x - r * 0.85f, c.y + r * 0.1f)
        lineTo(c.x, c.y - r * 0.45f)
        lineTo(c.x + r * 0.85f, c.y + r * 0.1f)
        lineTo(c.x, c.y + r * 0.05f)
        close()
    }
    drawPath(p, color = color.copy(alpha = 0.30f))
    drawPath(p, color = color, style = s)
}

private fun DrawScope.drawArcJet(c: Offset, r: Float, color: Color, s: Stroke) {
    drawArc(color, startAngle = 200f, sweepAngle = 140f, useCenter = false, topLeft = Offset(c.x - r, c.y - r * 0.6f), size = Size(r * 2f, r * 1.4f), style = s)
    drawLine(color, Offset(c.x - r * 0.7f, c.y + r * 0.35f), Offset(c.x + r * 0.75f, c.y - r * 0.25f), s.width, StrokeCap.Round)
    drawCircle(color, radius = r * 0.16f, center = Offset(c.x + r * 0.75f, c.y - r * 0.25f))
}

private fun DrawScope.drawChevronWing(c: Offset, r: Float, color: Color, s: Stroke) {
    val p = Path().apply {
        moveTo(c.x - r * 0.8f, c.y + r * 0.35f)
        lineTo(c.x, c.y - r * 0.55f)
        lineTo(c.x + r * 0.8f, c.y + r * 0.35f)
    }
    drawPath(p, color = color, style = s)
    drawLine(color.copy(alpha = 0.65f), Offset(c.x - r * 0.45f, c.y + r * 0.55f), Offset(c.x, c.y + r * 0.05f), s.width, StrokeCap.Round)
    drawLine(color.copy(alpha = 0.65f), Offset(c.x + r * 0.45f, c.y + r * 0.55f), Offset(c.x, c.y + r * 0.05f), s.width, StrokeCap.Round)
}

private fun DrawScope.drawTwinArc(c: Offset, r: Float, color: Color, s: Stroke) {
    drawLine(color, Offset(c.x - r * 0.85f, c.y), Offset(c.x + r * 0.85f, c.y), s.width, StrokeCap.Round)
    drawCircle(color, r * 0.22f, Offset(c.x - r * 0.35f, c.y), style = s)
    drawCircle(color, r * 0.22f, Offset(c.x + r * 0.35f, c.y), style = s)
}

private fun DrawScope.drawPropeller(c: Offset, r: Float, color: Color, s: Stroke) {
    for (angle in listOf(0, 120, 240)) {
        val a = angle * PI / 180.0
        val tip = Offset(c.x + (cos(a) * r * 0.88f).toFloat(), c.y + (sin(a) * r * 0.88f).toFloat())
        drawLine(color, c, tip, s.width * 1.4f, StrokeCap.Round)
    }
    drawCircle(color, r * 0.22f, c)
}

private fun DrawScope.drawCrownWing(c: Offset, r: Float, color: Color, s: Stroke) {
    val p = Path().apply {
        moveTo(c.x - r * 0.8f, c.y + r * 0.45f)
        lineTo(c.x - r * 0.5f, c.y - r * 0.25f)
        lineTo(c.x, c.y + r * 0.05f)
        lineTo(c.x + r * 0.5f, c.y - r * 0.25f)
        lineTo(c.x + r * 0.8f, c.y + r * 0.45f)
        close()
    }
    drawPath(p, color.copy(alpha = 0.24f))
    drawPath(p, color, style = s)
}

private fun DrawScope.drawLaurelSeal(c: Offset, r: Float, color: Color, s: Stroke) {
    drawCircle(color, r * 0.72f, c, style = s)
    drawCircle(color.copy(alpha = 0.28f), r * 0.42f, c)
}

private fun DrawScope.drawHubStar(c: Offset, r: Float, color: Color, s: Stroke) {
    drawCircle(color, r * 0.26f, c)
    for (i in 0 until 6) {
        val a = i * PI / 3.0
        val end = Offset(c.x + (cos(a) * r * 0.88f).toFloat(), c.y + (sin(a) * r * 0.88f).toFloat())
        drawLine(color.copy(alpha = 0.75f), c, end, 1.3.dp.toPx(), StrokeCap.Round)
        drawCircle(color, r * 0.12f, end)
    }
}

private fun DrawScope.drawApproachSlope(c: Offset, r: Float, color: Color, s: Stroke) {
    drawLine(color, Offset(c.x - r * 0.85f, c.y + r * 0.55f), Offset(c.x + r * 0.85f, c.y + r * 0.55f), s.width, StrokeCap.Round)
    drawLine(color, Offset(c.x - r * 0.75f, c.y - r * 0.45f), Offset(c.x + r * 0.25f, c.y + r * 0.40f), s.width, StrokeCap.Round)
    drawCircle(color, r * 0.15f, Offset(c.x - r * 0.75f, c.y - r * 0.45f))
}

private fun DrawScope.drawPeaks(c: Offset, r: Float, color: Color, s: Stroke) {
    val p = Path().apply {
        moveTo(c.x - r * 0.85f, c.y + r * 0.55f)
        lineTo(c.x - r * 0.2f, c.y - r * 0.48f)
        lineTo(c.x + r * 0.22f, c.y + r * 0.12f)
        lineTo(c.x + r * 0.5f, c.y - r * 0.22f)
        lineTo(c.x + r * 0.85f, c.y + r * 0.55f)
    }
    drawPath(p, color = color, style = s)
}

private fun DrawScope.drawPolarStar(c: Offset, r: Float, color: Color, s: Stroke) {
    for (i in 0 until 8) {
        val a = i * PI / 4.0
        val len = if (i % 2 == 0) r * 0.92f else r * 0.52f
        val end = Offset(c.x + (cos(a) * len).toFloat(), c.y + (sin(a) * len).toFloat())
        drawLine(color, c, end, s.width, StrokeCap.Round)
    }
}

private fun DrawScope.drawEditionPin(c: Offset, r: Float, color: Color, s: Stroke) {
    drawCircle(color, r * 0.65f, Offset(c.x, c.y - r * 0.12f), style = s)
    drawCircle(color, r * 0.20f, Offset(c.x, c.y - r * 0.12f))
    drawLine(color, Offset(c.x - r * 0.55f, c.y + r * 0.72f), Offset(c.x + r * 0.55f, c.y + r * 0.72f), s.width, StrokeCap.Round)
}

private fun DrawScope.drawFan(c: Offset, r: Float, color: Color, s: Stroke) {
    drawCircle(color, .96f * r, c, style = s)
    drawCircle(color, .19f * r, c)
    for (i in 0..6) {
        val angle = 2 * PI * i / 7
        fun polar(d: Float, delta: Double) = c + Offset(cos(angle + delta).toFloat(), sin(angle + delta).toFloat()) * (r * d)
        val a = polar(.27f, .0)
        val b = polar(.74f, .6)
        val d = polar(.77f, 1.02)
        val blade = Path().apply {
            moveTo(a.x, a.y)
            quadraticTo(b.x, b.y, d.x, d.y)
            lineTo(b.x, b.y)
            close()
        }
        drawPath(blade, color, style = Stroke(s.width * .62f, cap = StrokeCap.Round))
    }
}

private fun DrawScope.drawSickle(c: Offset, r: Float, color: Color, s: Stroke) {
    for (sign in listOf(-1f, 1f)) {
        val wing = Path().apply {
            moveTo(c.x, c.y + r * .27f)
            quadraticTo(c.x + sign * .85f * r, c.y + .40f * r, c.x + sign * .97f * r, c.y - .58f * r)
            quadraticTo(c.x + sign * .72f * r, c.y, c.x, c.y - .15f * r)
            close()
        }
        drawPath(wing, color.copy(alpha = .35f))
        drawPath(wing, color, style = s)
    }
}

private fun DrawScope.drawAirfoil(c: Offset, r: Float, color: Color, s: Stroke) {
    val profile = Path().apply {
        moveTo(c.x - .83f * r, c.y)
        quadraticTo(c.x - .48f * r, c.y - .73f * r, c.x + .99f * r, c.y + .12f * r)
        quadraticTo(c.x - r, c.y + .56f * r, c.x - .83f * r, c.y)
    }
    drawPath(profile, color, style = s)
    drawLine(color, c + Offset(-.45f, .65f) * r, c + Offset(.44f, .65f) * r, s.width)
}

private fun DrawScope.drawHeritageWings(c: Offset, r: Float, color: Color, s: Stroke) {
    drawCircle(color, r * .32f, c, style = s)
    for (i in 0..2) for (sign in listOf(-1f, 1f)) {
        val y = c.y + r * (i - 1) * .28f
        drawLine(color, Offset(c.x + sign * r * .47f, y),
            Offset(c.x + sign * r * (1f - .16f * i), y - .12f * r), s.width * .78f, StrokeCap.Round)
    }
}

private fun DrawScope.drawRunway(c: Offset, r: Float, color: Color, s: Stroke) {
    for (sign in listOf(-1f, 1f)) {
        drawLine(color, c + Offset(.23f * sign, -.84f) * r, c + Offset(.77f * sign, .9f) * r, s.width)
    }
    for (i in 0..2) {
        val y = c.y + r * (.52f * i - .56f)
        drawLine(color, Offset(c.x, y), Offset(c.x, y + .24f * r), s.width * .76f)
    }
}
