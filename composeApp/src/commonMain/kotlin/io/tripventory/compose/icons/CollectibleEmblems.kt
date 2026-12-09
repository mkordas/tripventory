package io.tripventory.compose.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * The category emblem drawn on a collectible pin or card. Each is a plain 24-dp polygon set, so it stays crisp at any size
 * and is tinted by the caller (for example with the rarity accent). Kept as pure Kotlin vectors: no image assets.
 */
internal enum class CollectibleEmblem {
    UNESCO, LANDMARK, CAPITAL, ISLAND, NATIONAL_PARK, MOUNTAIN_PEAK, VOLCANO, WATERFALL, CAVE, DESERT, TRANSPORT_HUB;

    /** The emblem as an [ImageVector], built once on first use. */
    val vector: ImageVector by lazy { build(this) }
}

private fun build(emblem: CollectibleEmblem): ImageVector {
    val builder = ImageVector.Builder(
        name = "Tripventory.Collectible.${emblem.name}",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    )
    builder.path(fill = SolidColor(Color.Black)) { emblemShapes(emblem) }
    return builder.build()
}

/** Adds one closed polygon through [points] given as x0, y0, x1, y1, ... */
private fun PathBuilder.polygon(vararg points: Float) {
    moveTo(points[0], points[1])
    var i = 2
    while (i < points.size) {
        lineTo(points[i], points[i + 1])
        i += 2
    }
    close()
}

private fun PathBuilder.emblemShapes(emblem: CollectibleEmblem) {
    when (emblem) {
        // Lozenge: a diamond, the World Heritage mark.
        CollectibleEmblem.UNESCO -> polygon(12f, 2f, 22f, 12f, 12f, 22f, 2f, 12f)
        // Column with a pediment: a monument.
        CollectibleEmblem.LANDMARK -> {
            polygon(12f, 2f, 21f, 8f, 3f, 8f)
            polygon(5f, 10f, 7f, 10f, 7f, 18f, 5f, 18f)
            polygon(10.5f, 10f, 13.5f, 10f, 13.5f, 18f, 10.5f, 18f)
            polygon(17f, 10f, 19f, 10f, 19f, 18f, 17f, 18f)
            polygon(3f, 19f, 21f, 19f, 21f, 22f, 3f, 22f)
        }
        // Five-point star: a capital city.
        CollectibleEmblem.CAPITAL -> polygon(12f, 2f, 14.35f, 8.76f, 21.51f, 8.91f, 15.8f, 13.24f, 17.88f, 20.09f, 12f, 16f, 6.12f, 20.09f, 8.2f, 13.24f, 2.49f, 8.91f, 9.65f, 8.76f)
        // A mound rising out of the water.
        CollectibleEmblem.ISLAND -> {
            polygon(2f, 18f, 8f, 11f, 12f, 15f, 16f, 9f, 22f, 18f, 12f, 21f)
        }
        // A tree: tiered canopy on a trunk.
        CollectibleEmblem.NATIONAL_PARK -> {
            polygon(12f, 2f, 18f, 10f, 6f, 10f)
            polygon(12f, 7f, 20f, 16f, 4f, 16f)
            polygon(10.5f, 16f, 13.5f, 16f, 13.5f, 22f, 10.5f, 22f)
        }
        // Two peaks, the taller on the left.
        CollectibleEmblem.MOUNTAIN_PEAK -> polygon(2f, 20f, 10f, 6f, 16f, 14f, 19f, 10f, 22f, 20f)
        // A cone with a crater notch.
        CollectibleEmblem.VOLCANO -> polygon(2f, 20f, 8f, 9f, 10f, 9f, 12f, 4f, 14f, 9f, 16f, 9f, 22f, 20f)
        // Three falling streams over a basin.
        CollectibleEmblem.WATERFALL -> {
            polygon(4f, 3f, 8f, 3f, 8f, 16f, 4f, 16f)
            polygon(10f, 3f, 14f, 3f, 14f, 19f, 10f, 19f)
            polygon(16f, 3f, 20f, 3f, 20f, 16f, 16f, 16f)
            polygon(2f, 18f, 22f, 18f, 22f, 22f, 2f, 22f)
        }
        // An arched cave mouth.
        CollectibleEmblem.CAVE -> polygon(2f, 21f, 2f, 12f, 5f, 7f, 12f, 4f, 19f, 7f, 22f, 12f, 22f, 21f, 17f, 21f, 16f, 14f, 8f, 14f, 7f, 21f)
        // A dune under a low sun.
        CollectibleEmblem.DESERT -> {
            polygon(16f, 3f, 20f, 3f, 20f, 7f, 16f, 7f)
            polygon(2f, 18f, 8f, 12f, 13f, 16f, 22f, 10f, 22f, 21f, 2f, 21f)
        }
        // A four-way hub: the junction of the network.
        CollectibleEmblem.TRANSPORT_HUB -> polygon(9f, 2f, 15f, 2f, 15f, 9f, 22f, 9f, 22f, 15f, 15f, 15f, 15f, 22f, 9f, 22f, 9f, 15f, 2f, 15f, 2f, 9f, 9f, 9f)
    }
}
