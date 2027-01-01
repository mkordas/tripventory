package io.tripventory.compose.briefing

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Five optically aligned 24x24 custom vector pictograms for TV-1198 Airport Briefing.
 * Order on future flights: Lounge chair, Liquids drop, Baggage sizer, Baggage scale, Wi-Fi.
 */
object BriefingVectorIcons {
    private fun baseIcon(name: String, draw: ImageVector.Builder.() -> Unit): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply(draw).build()

    val LoungeChair: ImageVector by lazy {
        baseIcon("BriefingLoungeChair") {
            path(stroke = SolidColor(Color.Black), strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(6f, 11f); lineTo(6f, 6.5f); curveTo(6f, 5.4f, 6.9f, 4.5f, 8f, 4.5f); lineTo(16f, 4.5f)
                curveTo(17.1f, 4.5f, 18f, 5.4f, 18f, 6.5f); lineTo(18f, 11f)
                moveTo(4f, 11f); lineTo(20f, 11f); lineTo(20f, 16f); lineTo(4f, 16f); close()
                moveTo(6f, 16f); lineTo(6f, 19.5f)
                moveTo(18f, 16f); lineTo(18f, 19.5f)
            }
        }
    }

    val LiquidsDrop: ImageVector by lazy {
        baseIcon("BriefingLiquidsDrop") {
            path(stroke = SolidColor(Color.Black), strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(12f, 3.5f)
                curveTo(12f, 3.5f, 6f, 10.2f, 6f, 14.5f)
                curveTo(6f, 17.8f, 8.7f, 20.5f, 12f, 20.5f)
                curveTo(15.3f, 20.5f, 18f, 17.8f, 18f, 14.5f)
                curveTo(18f, 10.2f, 12f, 3.5f, 12f, 3.5f); close()
            }
        }
    }

    /** Carry-on bag inside a sizer frame with horizontal dimension line (distinct from scale). */
    val BaggageSizer: ImageVector by lazy {
        baseIcon("BriefingBaggageSizer") {
            path(stroke = SolidColor(Color.Black), strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(5f, 5f); lineTo(19f, 5f); lineTo(19f, 19f); lineTo(5f, 19f); close()
                moveTo(8.5f, 9f); lineTo(15.5f, 9f); lineTo(15.5f, 16f); lineTo(8.5f, 16f); close()
                moveTo(10.5f, 9f); lineTo(10.5f, 7f); lineTo(13.5f, 7f); lineTo(13.5f, 9f)
                moveTo(3f, 12f); lineTo(5f, 12f)
                moveTo(19f, 12f); lineTo(21f, 12f)
            }
        }
    }

    /** Carry-on bag resting on a luggage scale dial platform (distinct from sizer). */
    val BaggageScale: ImageVector by lazy {
        baseIcon("BriefingBaggageScale") {
            path(stroke = SolidColor(Color.Black), strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(7.5f, 7f); lineTo(16.5f, 7f); lineTo(16.5f, 14f); lineTo(7.5f, 14f); close()
                moveTo(10f, 7f); lineTo(10f, 5f); lineTo(14f, 5f); lineTo(14f, 7f)
                moveTo(4f, 17f); lineTo(20f, 17f); lineTo(20f, 20f); lineTo(4f, 20f); close()
                moveTo(12f, 17f); lineTo(12f, 14f)
                moveTo(12f, 18.5f); lineTo(14f, 17.5f)
            }
        }
    }

    val WifiSignal: ImageVector by lazy {
        baseIcon("BriefingWifiSignal") {
            path(stroke = SolidColor(Color.Black), strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(3.5f, 9.5f); curveTo(8.2f, 5.2f, 15.8f, 5.2f, 20.5f, 9.5f)
                moveTo(6.8f, 12.8f); curveTo(9.7f, 10.1f, 14.3f, 10.1f, 17.2f, 12.8f)
                moveTo(10f, 16f); curveTo(11.1f, 15f, 12.9f, 15f, 14f, 16f)
                moveTo(12f, 18.8f); lineTo(12f, 19f)
            }
        }
    }
}
