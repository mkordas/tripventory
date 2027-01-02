package io.tripventory.compose.timelinefilm

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.withTransform
import io.tripventory.compose.map.WorldMapRing
import io.tripventory.compose.wrapped.YearMapPalette
import kotlin.math.PI
import kotlin.math.ln
import kotlin.math.tan

private fun up(lat: Double) = (ln(tan(PI / 4 + lat.coerceIn(-80.0, 83.5) * PI / 360)) * 180 / PI)

/** A small map in the colours of the film, for the person only. [span] is its width in degrees. */
@Composable
internal fun TimelineMiniMap(rings: List<WorldMapRing>, lit: Set<String>, lat: Double, lon: Double, span: Double, dot: Boolean, modifier: Modifier) {
    val lands = remember(rings) {
        rings.groupBy { it.countryKey }.mapValues { (_, all) -> Path().apply {
            fillType = PathFillType.EvenOdd
            for (ring in all) {
                val c = ring.coordinates
                for (i in 0 until c.size / 2) { val x = c[i * 2]; val y = -up(c[i * 2 + 1].toDouble()).toFloat(); if (i == 0) moveTo(x, y) else lineTo(x, y) }
                close()
            }
        } }
    }
    Canvas(modifier.clipToBounds().background(YearMapPalette.ocean)) {
        val k = (size.width / span).toFloat()
        withTransform({ translate(size.width / 2 - lon.toFloat() * k, size.height / 2 + up(lat).toFloat() * k); scale(k, k, Offset.Zero) }) {
            lands.forEach { (key, path) -> drawPath(path, if (key in lit) YearMapPalette.fresh else YearMapPalette.land) }
        }
        if (dot) {
            drawCircle(YearMapPalette.ocean, 7f * density, center)
            drawCircle(YearMapPalette.type, 4.5f * density, center)
        }
    }
}
