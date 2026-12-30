package io.tripventory.compose.explore

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * Staged pure-Kotlin 24 dp monochrome emblems for TV-603 Regional Voices editions.
 * Not wired into Explore until TV-602/TV-604 publication; matches [io.tripventory.compose.icons.CollectibleEmblems] style.
 */
internal object RegionalVoiceEmblems {
    private fun emblem(name: String, pathData: String, fillType: PathFillType = PathFillType.NonZero): ImageVector =
        ImageVector.Builder(
            name = "Tripventory.Regional.$name",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        )
            .addPath(pathData = addPathNodes(pathData), pathFillType = fillType, fill = SolidColor(Color.Black))
            .build()

    /** Four balanced diamond quadrants representing the four territories. */
    val CatalanQuartet: ImageVector = emblem(
        "CatalanQuartet",
        "M12 2L16.5 6.5L12 11L7.5 6.5Z M17.5 7.5L22 12L17.5 16.5L13 12Z M12 13L16.5 17.5L12 22L7.5 17.5Z M6.5 7.5L11 12L6.5 16.5L2 12Z",
    )

    /** Six-point intertwined ring evoking six living Celtic language regions. */
    val CelticSix: ImageVector = emblem(
        "CelticSix",
        "M12 2L15.2 7.5L21 8.5L17 13L18 19L12 16.2L6 19L7 13L3 8.5L8.8 7.5Z M12 7.5A4.5 4.5 0 1 0 12 16.5A4.5 4.5 0 1 0 12 7.5Z",
        PathFillType.EvenOdd,
    )

    /** Rising harbour arc bridging three Pearl River Delta territories. */
    val CantoneseArc: ImageVector = emblem(
        "CantoneseArc",
        "M2 18A10 10 0 0 1 22 18H18.5A6.5 6.5 0 0 0 5.5 18Z M5 19.5H19V21.5H5Z M10.5 7.5H13.5V10.5H10.5Z",
    )

    /** Compass-like fleur-chevron representing six francophone regions. */
    val FrenchFootsteps: ImageVector = emblem(
        "FrenchFootsteps",
        "M12 2L14.5 9.5H19.5L15.2 12.8L16.8 18L12 14.8L7.2 18L8.8 12.8L4.5 9.5H9.5Z M11 19H13V22H11Z",
    )

    /** Clean equilateral triangle with inner aperture for the three Tamil slots. */
    val TamilTriangle: ImageVector = emblem(
        "TamilTriangle",
        "M12 3L22 20H2Z M12 9L16.8 17.2H7.2Z",
        PathFillType.EvenOdd,
    )

    /** Three layered wave-dots representing Aruba, Curaçao and Bonaire. */
    val PapiamentoTrio: ImageVector = emblem(
        "PapiamentoTrio",
        "M6.5 12A3.2 3.2 0 1 0 6.5 18.4A3.2 3.2 0 1 0 6.5 12Z M12 5A3.2 3.2 0 1 0 12 11.4A3.2 3.2 0 1 0 12 5Z M17.5 12A3.2 3.2 0 1 0 17.5 18.4A3.2 3.2 0 1 0 17.5 12Z",
    )

    /** Staged emblem for German Trails (withheld until all 3 criteria have canonical targets). */
    val GermanTrails: ImageVector = emblem(
        "GermanTrails",
        "M3 19L9 8L13 14.5L16.5 10L21 19Z M10.5 5H13.5V8H10.5Z",
    )

    private val byCode: Map<String, ImageVector> = mapOf(
        "catalan-quartet" to CatalanQuartet,
        "celtic-six" to CelticSix,
        "cantonese-arc" to CantoneseArc,
        "french-footsteps" to FrenchFootsteps,
        "tamil-triangle" to TamilTriangle,
        "papiamento-trio" to PapiamentoTrio,
        "german-trails" to GermanTrails,
    )

    val STAGED_EMBLEM_CODES: Set<String> = byCode.keys

    fun forEdition(code: String): ImageVector? = byCode[code]
}
