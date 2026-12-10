package io.tripventory.compose.icons

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** The collectible categories that carry an emblem. Each one has its own vector icon in [CollectibleEmblems]. */
enum class CollectibleCategory {
    UNESCO, LANDMARK, CAPITAL, ISLAND, NATIONAL_PARK, MOUNTAIN_PEAK, VOLCANO, WATERFALL, CAVE, DESERT, TRANSPORT_HUB,
    MONUMENT, GLACIER, CANYON, CAPE;

    companion object {
        /**
         * The emblem for a `place_detail.category_code` (`LANDMARK`, `PARK`, `PEAK`, `GLACIER`, ...) or an emblem name; `null` when the
         * code names none. The place codes differ from the emblem names for parks and peaks, so they are mapped here, once.
         */
        fun fromPlaceCode(code: String?): CollectibleCategory? = when (val normalized = code?.trim()?.uppercase()) {
            null, "" -> null
            "PARK" -> NATIONAL_PARK
            "PEAK" -> MOUNTAIN_PEAK
            else -> entries.firstOrNull { it.name == normalized }
        }
    }
}

/**
 * Small pure-Kotlin vector emblems (24 dp, one solid colour) for the collectible categories. They are written out as path data, like
 * [io.tripventory.compose.StatIcons], so no icon package is pulled in; tint them with the rarity colour at the call site.
 */
internal object CollectibleEmblems {
    private fun emblem(name: String, pathData: String, fillType: PathFillType = PathFillType.NonZero): ImageVector =
        ImageVector.Builder(name = "Tripventory.$name", defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
            .addPath(pathData = addPathNodes(pathData), pathFillType = fillType, fill = SolidColor(Color.Black))
            .build()

    /** A ring with a centre dot: the World Heritage roundel. */
    val Unesco: ImageVector = emblem(
        "Unesco",
        "M12 2A10 10 0 1 0 12 22A10 10 0 1 0 12 2Z M12 5.5A6.5 6.5 0 1 0 12 18.5A6.5 6.5 0 1 0 12 5.5Z M12 9A3 3 0 1 0 12 15A3 3 0 1 0 12 9Z",
        PathFillType.EvenOdd
    )

    /** A map pin. */
    val Landmark: ImageVector = emblem(
        "Landmark",
        "M12 2C8.1 2 5 5.1 5 9C5 14.2 12 22 12 22S19 14.2 19 9C19 5.1 15.9 2 12 2Z M12 6.5A2.5 2.5 0 1 0 12 11.5A2.5 2.5 0 1 0 12 6.5Z",
        PathFillType.EvenOdd
    )

    /** A five-point star. */
    val Capital: ImageVector = emblem("Capital", "M12 2L14.9 8.6L22 9.3L16.6 14L18.2 21L12 17.3L5.8 21L7.4 14L2 9.3L9.1 8.6Z")

    /** Water with a rising island. */
    val Island: ImageVector = emblem("Island", "M2 17H22V19.5H2Z M6 17A6 6 0 0 1 18 17Z")

    /** A conifer tree. */
    val NationalPark: ImageVector = emblem(
        "NationalPark",
        "M12 2L6 11H9L4 18H11V22H13V18H20L15 11H18Z"
    )

    /** A single peak. */
    val MountainPeak: ImageVector = emblem("MountainPeak", "M2 20L9 6L13 13L16 9L22 20Z")

    /** A cone with a plume of smoke above. */
    val Volcano: ImageVector = emblem("Volcano", "M3 21L10 9H14L21 21Z M9 7Q11 3 10 1Q13 3 15 7Z")

    /** Three falls off a ledge. */
    val Waterfall: ImageVector = emblem(
        "Waterfall",
        "M3 3H21V6H3Z M5 7H8V21H5Z M10 7H13V16H10Z M15 7H18V21H15Z"
    )

    /** An arched cave mouth. */
    val Cave: ImageVector = emblem("Cave", "M2 21V12A10 10 0 0 1 22 12V21H17V12A5 5 0 0 0 7 12V21Z")

    /** A dune under a sun. */
    val Desert: ImageVector = emblem(
        "Desert",
        "M2 18Q8 10 14 15Q18 11 22 13V20H2Z M17 2A3 3 0 1 0 17 8A3 3 0 1 0 17 2Z"
    )

    /** A classical temple front: pediment, columns and steps, the mark of a cultural monument. */
    val Monument: ImageVector = emblem(
        "Monument",
        "M12 2L2 8V10H22V8Z M4 11H7V18H4Z M10.5 11H13.5V18H10.5Z M17 11H20V18H17Z M2 19H22V22H2Z"
    )

    /** An ice crystal: a six-armed snowflake. */
    val Glacier: ImageVector = emblem(
        "Glacier",
        "M11 2H13V7.3L16.6 5.2L17.6 6.9L13 9.6V11.4L14.6 10.5L18.1 12.5L17.1 14.2L13 11.8V14.4L16.6 16.5L15.6 18.2L13 16.7V22H11V16.7L8.4 18.2L7.4 16.5L11 14.4V11.8L6.9 14.2L5.9 12.5L9.4 10.5L11 11.4V9.6L6.4 6.9L7.4 5.2L11 7.3Z"
    )

    /** A gorge: two stepped cliff walls with a river between them. */
    val Canyon: ImageVector = emblem(
        "Canyon",
        "M2 4H9V8H7V12H9V16H11V21H2Z M22 4H15V8H17V12H15V16H13V21H22Z"
    )

    /** A headland running out into the sea, with a lighthouse on its tip. */
    val Cape: ImageVector = emblem(
        "Cape",
        "M2 22V19Q9 19 11 14L13 14Q13 18 22 19V22Z M10.5 3H13.5L14.5 12H9.5Z M9 2H15V3H9Z"
    )

    /** A five-point star: the generic mark for a place worth seeing. Used on the map, where a category emblem would mislead. */
    val Attraction: ImageVector = emblem("Attraction", "M12 2L14.9 8.6L22 9.3L16.6 14L18.2 21L12 17.3L5.8 21L7.4 14L2 9.3L9.1 8.6Z")

    /** A train front with two windows, the hub icon. */
    val TransportHub: ImageVector = emblem(
        "TransportHub",
        "M6 3H18Q19 3 19 4V16Q19 18 17 18L19 21H17L15 19H9L7 21H5L7 18Q5 18 5 16V4Q5 3 6 3Z M8 5H11V10H8Z M13 5H16V10H13Z",
        PathFillType.EvenOdd
    )

    /** The emblem for [category]. */
    fun of(category: CollectibleCategory): ImageVector = when (category) {
        CollectibleCategory.UNESCO -> Unesco
        CollectibleCategory.LANDMARK -> Landmark
        CollectibleCategory.CAPITAL -> Capital
        CollectibleCategory.ISLAND -> Island
        CollectibleCategory.NATIONAL_PARK -> NationalPark
        CollectibleCategory.MOUNTAIN_PEAK -> MountainPeak
        CollectibleCategory.VOLCANO -> Volcano
        CollectibleCategory.WATERFALL -> Waterfall
        CollectibleCategory.CAVE -> Cave
        CollectibleCategory.DESERT -> Desert
        CollectibleCategory.TRANSPORT_HUB -> TransportHub
        CollectibleCategory.MONUMENT -> Monument
        CollectibleCategory.GLACIER -> Glacier
        CollectibleCategory.CANYON -> Canyon
        CollectibleCategory.CAPE -> Cape
    }
}

/** An emblem for [category], tinted with [tint] (a rarity accent, for instance). */
@Composable
internal fun CollectibleEmblem(category: CollectibleCategory, tint: Color, modifier: Modifier = Modifier, contentDescription: String? = null) {
    Icon(imageVector = CollectibleEmblems.of(category), contentDescription = contentDescription, tint = tint, modifier = modifier.size(24.dp))
}
