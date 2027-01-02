package io.tripventory.compose.timelinefilm

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorPath
import io.tripventory.compose.globe.GlobeTravellerKind
import io.tripventory.compose.globe.GlobeVehicleShape
import io.tripventory.compose.icon
import io.tripventory.compose.wrapped.YearMapPalette
import io.tripventory.shared.domain.TravelMode
import io.tripventory.shared.domain.timeline.TimelineMode

/**
 * The twelve ways of moving. Modes the app already has keep its pictograms and the silhouettes of the globe; the metro, the
 * tram, skis and the runner are drawn here in the same weight. One painter owns one instance, so no path is shared by threads.
 */
internal class TimelineIcons {
    private val paths = HashMap<TimelineMode, List<Path>>()

    private fun pictogram(mode: TimelineMode): List<Path> = paths.getOrPut(mode) {
        OWN[mode]?.let { return@getOrPut listOf(PathParser().parsePathString(it).toPath().apply { fillType = androidx.compose.ui.graphics.PathFillType.EvenOdd }) }
        val vector = when (mode) {
            TimelineMode.CAR -> TravelMode.CAR
            TimelineMode.WALK -> TravelMode.WALKING
            TimelineMode.BIKE -> TravelMode.BICYCLE
            TimelineMode.BUS -> TravelMode.BUS
            TimelineMode.TRAIN -> TravelMode.TRAIN
            TimelineMode.MOTORCYCLE -> TravelMode.MOTORCYCLE
            else -> TravelMode.FERRY
        }.icon()
        buildList { fun walk(group: VectorGroup) { for (n in group) when (n) { is VectorPath -> add(PathParser().addPathNodes(n.pathData).toPath().also { it.fillType = n.pathFillType }); is VectorGroup -> walk(n) } }; walk(vector.root) }
    }

    /** An upright pictogram of [size], centred. */
    fun DrawScope.drawPictogram(mode: TimelineMode, at: Offset, size: Float, color: Color) {
        translate(at.x - size / 2, at.y - size / 2) { scale(size / 24f, size / 24f, Offset.Zero) { for (p in pictogram(mode)) drawPath(p, color) } }
    }

    /** A pictogram in a round badge, as the stops of the map. */
    fun DrawScope.drawBadge(mode: TimelineMode, at: Offset, radius: Float, alpha: Float, lit: Float = 1f) {
        drawCircle(P.ink.copy(alpha = .78f * alpha), radius + 4f, at)
        drawCircle(androidx.compose.ui.graphics.lerp(P.land, P.returning, lit).copy(alpha = alpha), radius, at)
        drawCircle(androidx.compose.ui.graphics.lerp(P.earlierEdge, P.returningEdge, lit).copy(alpha = alpha), radius - 1.5f, at, style = Stroke(3f))
        drawPictogram(mode, at, radius * 1.18f, androidx.compose.ui.graphics.lerp(P.quietType, P.type, lit).copy(alpha = (.55f + .45f * lit) * alpha))
    }

    /**
     * The traveller on a recorded way. Plane, car and ship are seen from above and point along [heading] (radians, 0 is east);
     * people, rails and the metro stay upright.
     */
    fun DrawScope.drawOnWay(mode: TimelineMode, at: Offset, heading: Float, alpha: Float) {
        val (kind, size) = FROM_ABOVE[mode] ?: run { drawBadge(mode, at, 40f, alpha); return }
        val shape = GlobeVehicleShape.of(kind)
        // The silhouettes point up, with y growing forward.
        translate(at.x, at.y) { rotate(heading * 180f / kotlin.math.PI.toFloat() + 90f, Offset.Zero) { scale(size, -size, Offset.Zero) {
            val body = outline(shape.body)
            drawPath(body, P.ink.copy(alpha = .6f * alpha), style = Stroke(.11f, join = StrokeJoin.Round))
            drawPath(body, Color.White.copy(alpha = alpha))
            for (pane in shape.dark) drawPath(outline(pane), P.ocean.copy(alpha = alpha))
        } } }
    }

    private val outlines = HashMap<FloatArray, Path>()
    private fun outline(points: FloatArray) = outlines.getOrPut(points) { Path().apply { for (i in points.indices step 2) if (i == 0) moveTo(points[0], points[1]) else lineTo(points[i], points[i + 1]); close() } }

    companion object {
        private val P = YearMapPalette
        private val FROM_ABOVE = mapOf(TimelineMode.FLIGHT to (GlobeTravellerKind.PLANE to 120f), TimelineMode.CAR to (GlobeTravellerKind.CAR to 78f), TimelineMode.FERRY to (GlobeTravellerKind.SHIP to 104f))
        /** Apache 2.0 Material shapes, except the metro, which is a plain M in a ring. */
        private val OWN = mapOf(
            TimelineMode.FLIGHT to "M21 16v-2l-8-5V3.5c0-.83-.67-1.5-1.5-1.5S10 2.67 10 3.5V9l-8 5v2l8-2.5V19l-2 1.500V22l3.500-1 3.500 1v-1.500L13 19v-5.500l8 2.500z",
            TimelineMode.RUN to "M13.490 5.480c1.100 0 2-.900 2-2s-.900-2-2-2-2 .900-2 2 .900 2 2 2zM9.890 19.380l1-4.400 2.100 2v6h2v-7.500l-2.100-2 .600-3c1.300 1.500 3.300 2.500 5.500 2.500v-2c-1.900 0-3.500-1-4.300-2.400l-1-1.600c-.400-.600-1-1-1.700-1-.300 0-.500.100-.800.100l-5.200 2.200v4.700h2v-3.400l1.800-.700-1.600 8.100-4.900-1-.400 2 7 1.400z",
            TimelineMode.TRAM to "M19 16.940V8.500c0-2.790-2.610-3.400-6.010-3.490l.760-1.510H17V2H7v1.500h4.750l-.760 1.520C7.860 5.110 5 5.730 5 8.500v8.440c0 1.450 1.190 2.660 2.590 2.970L6 21.500v.500h2.230l2-2H14l2 2h2v-.500L16.500 20h-.080c1.690 0 2.580-1.370 2.580-3.060zM12 18.500c-.830 0-1.500-.670-1.500-1.500s.670-1.500 1.500-1.500 1.500.670 1.500 1.500-.670 1.500-1.500 1.500zM17 14H7V9h10v5z",
            TimelineMode.SUBWAY to "M12 1.500A10.500 10.500 0 1 0 12 22.500A10.500 10.500 0 1 0 12 1.500zM12 3.700A8.300 8.300 0 1 1 12 20.300A8.300 8.300 0 1 1 12 3.700zM6.800 17V7h2.700l2.500 5.200L14.500 7h2.700v10h-2.400v-5.600L12.700 15.600h-1.400L9.200 11.400V17z",
            TimelineMode.SKI to "M18.500 4.500c0 1.100-.900 2-2 2s-2-.900-2-2 .900-2 2-2 2 .900 2 2zM15.780 20.900l.760.280c.540.200 1.120.310 1.730.310.920 0 1.790-.250 2.530-.690l1.090 1.090c-1.030.690-2.280 1.110-3.620 1.110-.790 0-1.550-.140-2.250-.390L2 17.500l.500-1.410 6.900 2.510 1.720-4.440-3.570-3.760c-.890-.940-.660-2.450.470-3.100l3.480-2.010c1.100-.640 2.520-.100 2.910 1.110l.330 1.080c.440 1.420 1.480 2.570 2.830 3.140l.500-1.620 1.430.460-1.120 3.450c-2.450-.400-4.480-2.070-5.380-4.320l-2.530 1.450 2.700 3.030-1.860 5.300z",
        )
    }
}
