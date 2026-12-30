package io.tripventory.compose.explore

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.compose.icons.CollectibleEmblems

/** Single-colour line drawings for catalogue entries without an individual illustration. */
internal object AtlasSymbols {
    private fun symbol(name: String, outline: String, detail: String) =
        ImageVector.Builder("Atlas.$name", 24.dp, 24.dp, 24f, 24f)
            .addPath(
                pathData = addPathNodes(outline), stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
            )
            .addPath(pathData = addPathNodes(detail), fill = SolidColor(Color.Black))
            .build()

    private val peak = symbol("Summit",
        "M1 20L11 3L16 12L18 9L23 20Z M7 10L10 12L12 10L14 12",
        "M10 19L13 12L17 19Z M18 12L21 19H19Z")
    private val island = symbol("Palms",
        "M2 19Q11 14 22 19 M5 22H19 M11 17Q14 12 12 7",
        "M12 7Q5 3 2 11Q7 7 11 8Q6 9 7 14L12 8L17 13Q18 9 14 7Q18 6 22 10Q21 3 13 6Q14 2 18 2Q12 0 11 5Q8 1 4 3Z")
    private val volcano = symbol("Crater",
        "M1 20Q7 15 9 9H15Q17 15 23 20Z M11 6Q8 4 9 2 M15 5L17 3",
        "M11 9H13L16 17L12 14L9 16Z")
    private val arch = symbol("Arch",
        "M3 5H21V8H3Z M5 8V20M19 8V20M3 21H9V15A3 3 0 0 1 15 15V21H21 M7 2H17",
        "M6 9H8V19H6Z M16 9H18V19H16Z")
    private val park = symbol("Pines",
        "M12 2L6 10H9L4 17H20L15 10H18Z M12 17V21 M6 21H18",
        "M12 6V16H17L13 10H15Z")
    private val falls = symbol("Cascade",
        "M2 4H12Q19 4 19 11V15 M7 4Q13 5 13 11V14 M2 20Q5 15 10 19Q14 15 18 19H22",
        "M2 7H5Q9 7 9 12V15L6 14L2 16Z")
    private val desert = symbol("Dunes",
        "M1 19Q7 9 15 9L22 19Z M2 13Q6 8 10 10 M15 6A3 3 0 0 1 21 7",
        "M15 10L20 18H9Q14 15 15 10Z")
    private val canyon = symbol("Gorge",
        "M2 4H10L8 9H11L8 15H10L8 21H2Z M22 4H15L17 11H14L17 17H15L17 21H22Z",
        "M3 7H7L5 12H3Z M18 6H21V14Z")
    private val ice = symbol("Ice",
        "M3 16V7L9 4L12 8L16 3L21 5V16Z M2 20Q5 18 9 20T16 20Q19 18 22 20",
        "M4 8L9 5L7 10L9 15H4Z M16 4L14 10L17 15H20V6Z")
    private val cave = symbol("Cave",
        "M2 20L4 9L10 4L17 5L22 20Z M7 20L9 13L13 10L17 20",
        "M6 8L9 6L8 12Z M13 5L16 6L15 10Z")
    private val cape = symbol("Cape",
        "M2 21H22M7 17L9 8H15L17 17 M8 8V5L12 2L16 5V8Z M3 6H1 M21 6H23",
        "M9 10L15 12V15L8 13Z")

    fun of(category: CollectibleCategory): ImageVector = when (category) {
        CollectibleCategory.MOUNTAIN_PEAK -> peak
        CollectibleCategory.ISLAND -> island
        CollectibleCategory.VOLCANO -> volcano
        CollectibleCategory.LANDMARK -> arch
        CollectibleCategory.NATIONAL_PARK -> park
        CollectibleCategory.WATERFALL -> falls
        CollectibleCategory.DESERT -> desert
        CollectibleCategory.CANYON -> canyon
        CollectibleCategory.GLACIER -> ice
        CollectibleCategory.CAVE -> cave
        CollectibleCategory.CAPE -> cape
        else -> CollectibleEmblems.of(category)
    }
}
