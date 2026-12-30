package io.tripventory.compose.explore

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

internal object ExploreIcons {
    private fun outline(name: String, data: String) =
        ImageVector.Builder("Explore.$name", 24.dp, 24.dp, 24f, 24f)
            .addPath(
                pathData = addPathNodes(data), stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.85f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
            ).build()

    val Visit = outline(
        "Visit",
        "M19.8 11.5C18.6 16 12 22 12 22S4.2 15 4.2 9.8A7.8 7.8 0 0 1 16 3.1 M9 9.6L12 12.6L21 3.6",
    )
    val Visited = outline("Visited", "M4 12.5L9.5 18L20 6")
    val Want = outline("Want", "M5 22V4C10 0 14 8 20 4V15C14 19 10 11 5 15")
    val Return = outline("Return", "M7 8H16A6 6 0 0 1 16 20H10 M10 3L5 8L10 13")
    val Map = outline("Map", "M2 6L9 3L15 6L22 3V18L15 21L9 18L2 21Z M9 3V18 M15 6V21")
}
